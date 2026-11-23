package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.billing.PaymentGateway;

/**
 * A payment gateway SIMULATOR for tests and the demo (never in production: it exists only with
 * {@code fas.integrations.allow-simulators}). Payments live in memory; {@link #pay} stands in for the customer paying on
 * the hosted page, and {@link #callback} for the provider's signed notification. Its signing secret is random per start.
 */
@Component
@ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
class SimulatedGateway implements PaymentGateway {

    static final String CODE = "SIMULATED";
    static final String SIGNATURE_HEADER = "x-simulated-signature";

    private record Entry(BigDecimal amount, State state, Instant paidAt) {
    }

    private final Map<String, Entry> payments = new ConcurrentHashMap<>();
    private final byte[] secret = new SecureRandom().generateSeed(32);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Simulated gateway (test only)";
    }

    @Override
    public Checkout checkout(CheckoutRequest request) {
        var ref = "SIM-" + HexFormat.of().formatHex(new SecureRandom().generateSeed(8));
        payments.put(ref, new Entry(request.amount(), State.PENDING, null));
        return new Checkout(ref, "https://gateway.simulated.invalid/pay/" + ref, Instant.now().plusSeconds(3600));
    }

    @Override
    public Status status(String providerRef) {
        var e = payments.get(providerRef);
        return e == null ? new Status(State.FAILED, null, null, "Unknown reference") : new Status(e.state(), e.amount(), e.paidAt(), null);
    }

    @Override
    public String verifiedReference(Map<String, String> headers, String body) {
        var sig = headers.get(SIGNATURE_HEADER);
        if (sig == null || !java.security.MessageDigest.isEqual(sig.getBytes(StandardCharsets.US_ASCII), sign(body).getBytes(StandardCharsets.US_ASCII))) {
            return null;
        }
        var m = java.util.regex.Pattern.compile("\"reference\"\\s*:\\s*\"([A-Za-z0-9-]{1,100})\"").matcher(body);
        return m.find() ? m.group(1) : null;
    }

    @Override
    public Status refund(String providerRef, String reason) {
        var e = payments.get(providerRef);
        if (e == null || e.state() != State.PAID) {
            return status(providerRef);
        }
        payments.put(providerRef, new Entry(e.amount(), State.REFUNDED, e.paidAt()));
        return status(providerRef);
    }

    // --- the customer and the provider, for tests and the demo ---

    /** The customer pays {@code amount} (normally the full amount) on the hosted page. */
    void pay(String providerRef, BigDecimal amount) {
        payments.computeIfPresent(providerRef, (k, e) -> new Entry(amount, State.PAID, Instant.now()));
    }

    /** The provider's signed notification for a reference: the body and its signature header. */
    Map.Entry<String, Map<String, String>> callback(String providerRef) {
        var body = "{\"reference\":\"" + providerRef + "\",\"event\":\"payment.updated\"}";
        return Map.entry(body, Map.of(SIGNATURE_HEADER, sign(body)));
    }

    private String sign(String body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
