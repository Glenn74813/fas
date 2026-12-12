package ph.gov.pcso.fas.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * An online payment provider (MP 14-01 to 14-04): a bank's or a licensed aggregator's gateway. The customer pays on the
 * provider's hosted page, so card numbers and CVVs never reach the FAS (MP 14-03). An adapter per provider is written
 * when PCSO names it and supplies its API; until then only the simulator exists (fas.integrations.allow-simulators).
 */
public interface PaymentGateway {

    /** CHARGEBACK: a paid payment reversed afterwards (a card holder's dispute or the provider's reversal). */
    enum State { PENDING, PAID, FAILED, EXPIRED, REFUNDED, CHARGEBACK }

    record CheckoutRequest(String reference, BigDecimal amount, String currency, String description) {
    }

    record Checkout(String providerRef, String checkoutUrl, Instant expiresAt) {
    }

    /** The provider's own record of a payment, from a server-to-server query (MP 14-04). */
    record Status(State state, BigDecimal amount, Instant paidAt, String detail) {
    }

    /** A stable code, e.g. {@code SIMULATED}. */
    String code();

    String name();

    Checkout checkout(CheckoutRequest request);

    Status status(String providerRef);

    /**
     * Whether a callback really came from the provider (its signature over the body, with the shared secret that is
     * configured from the environment); the provider reference it names is returned, or null.
     */
    String verifiedReference(Map<String, String> headers, String body);

    /**
     * A callback whose signature checks out, with the time the provider says it sent it and its one-time nonce (event
     * ID), both covered by the signature, for the replay window and the replay check (TOR 1.21).
     */
    record VerifiedCallback(String providerRef, Instant sentAt, String nonce) {
    }

    /**
     * Verifies a callback with its timestamp and nonce. The default (for adapters of providers without them) has no
     * timestamp or nonce, so such callbacks are refused until the adapter reads the provider's own headers.
     */
    default VerifiedCallback verifiedCallback(Map<String, String> headers, String body) {
        var ref = verifiedReference(headers, body);
        return ref == null ? null : new VerifiedCallback(ref, null, null);
    }

    /** Asks the provider to refund a paid payment in full; returns the provider's status afterwards. */
    Status refund(String providerRef, String reason);
}
