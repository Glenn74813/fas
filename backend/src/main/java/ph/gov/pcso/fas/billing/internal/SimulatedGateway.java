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
    static final String TIMESTAMP_HEADER = "x-simulated-timestamp";
    static final String NONCE_HEADER = "x-simulated-nonce";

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
        var v = verifiedCallback(headers, body);
        return v == null ? null : v.providerRef();
    }

    /** The signature covers the timestamp, the nonce and the body ({@code t.nonce.body}), as real providers' webhooks do. */
    @Override
    public VerifiedCallback verifiedCallback(Map<String, String> headers, String body) {
        var sig = headers.get(SIGNATURE_HEADER);
        var t = headers.get(TIMESTAMP_HEADER);
        var nonce = headers.get(NONCE_HEADER);
        if (sig == null || t == null || nonce == null || !t.matches("\\d{1,12}") || !nonce.matches("[A-Za-z0-9-]{8,100}")) {
            return null;
        }
        if (!java.security.MessageDigest.isEqual(sig.getBytes(StandardCharsets.US_ASCII), sign(t + "." + nonce + "." + body).getBytes(StandardCharsets.US_ASCII))) {
            return null;
        }
        var m = java.util.regex.Pattern.compile("\"reference\"\\s*:\\s*\"([A-Za-z0-9-]{1,100})\"").matcher(body);
        return m.find() ? new VerifiedCallback(m.group(1), Instant.ofEpochSecond(Long.parseLong(t)), nonce) : null;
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

    /** The provider reverses a paid payment (a chargeback). */
    void chargeback(String providerRef) {
        payments.computeIfPresent(providerRef, (k, e) -> new Entry(e.amount(), State.CHARGEBACK, e.paidAt()));
    }

    /** The provider's signed notification for a reference, sent now with a fresh nonce: the body and its headers. */
    Map.Entry<String, Map<String, String>> callback(String providerRef) {
        return callback(providerRef, Instant.now(), "evt-" + HexFormat.of().formatHex(new SecureRandom().generateSeed(8)));
    }

    /** A signed notification sent at a given time with a given nonce (for replay and stale-callback tests). */
    Map.Entry<String, Map<String, String>> callback(String providerRef, Instant sentAt, String nonce) {
        var body = "{\"reference\":\"" + providerRef + "\",\"event\":\"payment.updated\"}";
        var t = Long.toString(sentAt.getEpochSecond());
        return Map.entry(body, Map.of(SIGNATURE_HEADER, sign(t + "." + nonce + "." + body), TIMESTAMP_HEADER, t, NONCE_HEADER, nonce));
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
