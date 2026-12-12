package ph.gov.pcso.fas.integration.internal;

import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** How a message leaves the FAS. One transport per channel. */
interface ChannelTransport {

    enum Outcome { DELIVERED, RETRY, REJECTED }

    record Result(Outcome outcome, Integer httpStatus, String detail) {
    }

    /** Sends one message; never throws for delivery problems, which come back as {@link Outcome#RETRY}. */
    Result send(OutboxMessage message);
}

/**
 * Webhook channels, configured per deployment (never in source control): {@code fas.integrations.webhooks.channels.
 * <name>.url} and {@code .secret}, normally from the environment as {@code FAS_INTEGRATIONS_WEBHOOKS_CHANNELS_<NAME>_URL}
 * and {@code _SECRET}. A channel is usable only with both; plain HTTP is accepted only where simulators are allowed
 * (local and test).
 */
@ConfigurationProperties("fas.integrations.webhooks")
record WebhookProperties(Map<String, Channel> channels, Duration connectTimeout, Duration requestTimeout) {

    record Channel(String url, String secret) {
    }

    WebhookProperties {
        channels = channels == null ? Map.of() : channels;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(5) : connectTimeout;
        requestTimeout = requestTimeout == null ? Duration.ofSeconds(15) : requestTimeout;
    }
}

/**
 * The configured channels and a simple per-channel circuit breaker (H: a failing partner is not hammered while it is
 * down). After {@code breaker-threshold} consecutive failed attempts the channel rests for {@code breaker-cooldown};
 * messages wait in the queue without using up attempts. The breaker is per node.
 */
@Component
class Channels {

    record ChannelView(String name, String host, boolean configured, String problem, boolean circuitOpen, Instant openUntil, int consecutiveFailures) {
    }

    private record Breaker(int failures, Instant openUntil) {
    }

    private final Map<String, WebhookProperties.Channel> configured = new TreeMap<>();
    private final Map<String, Breaker> breakers = new ConcurrentHashMap<>();
    private final WebhookProperties props;
    private final boolean allowPlainHttp;
    private final int threshold;
    private final Duration cooldown;
    private final HttpClient http;

    Channels(WebhookProperties props, @Value("${fas.integrations.allow-simulators:false}") boolean allowPlainHttp,
            @Value("${fas.integrations.outbox.breaker-threshold:5}") int threshold,
            @Value("${fas.integrations.outbox.breaker-cooldown:PT5M}") Duration cooldown) {
        this.props = props;
        this.allowPlainHttp = allowPlainHttp;
        this.threshold = threshold;
        this.cooldown = cooldown;
        props.channels().forEach((name, c) -> configured.put(name.toUpperCase(Locale.ROOT), c));
        this.http = HttpClient.newBuilder().connectTimeout(props.connectTimeout()).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** Simulated partners answered inside the FAS (only with {@code fas.integrations.allow-simulators}). */
    private org.springframework.beans.factory.ObjectProvider<ph.gov.pcso.fas.integration.LocalChannel> localProvider;
    private volatile Map<String, ph.gov.pcso.fas.integration.LocalChannel> localMap;

    /** Looked up on first use: a simulator depends on services that depend on the outbox, and so on these channels. */
    @org.springframework.beans.factory.annotation.Autowired
    void localChannels(org.springframework.beans.factory.ObjectProvider<ph.gov.pcso.fas.integration.LocalChannel> provider) {
        this.localProvider = provider;
    }

    private Map<String, ph.gov.pcso.fas.integration.LocalChannel> locals() {
        var m = localMap;
        if (m == null) {
            m = new TreeMap<>();
            if (allowPlainHttp && localProvider != null) { // the same switch that allows simulators
                for (var c : localProvider.orderedStream().toList()) {
                    m.put(normalise(c.channel()), c);
                }
            }
            localMap = m;
        }
        return m;
    }

    static String normalise(String channel) {
        return channel == null ? "" : channel.trim().toUpperCase(Locale.ROOT);
    }

    /** Why the channel cannot be used, or empty when it can. */
    Optional<String> problem(String channel) {
        if (locals().containsKey(normalise(channel))) {
            return Optional.empty();
        }
        var c = configured.get(normalise(channel));
        if (c == null) {
            return Optional.of("No connection is configured for channel " + normalise(channel));
        }
        if (c.url() == null || c.url().isBlank() || c.secret() == null || c.secret().isBlank()) {
            return Optional.of("Channel " + normalise(channel) + " needs both a URL and a signing secret");
        }
        URI uri;
        try {
            uri = URI.create(c.url().trim());
        } catch (IllegalArgumentException e) {
            return Optional.of("Channel " + normalise(channel) + " has an invalid URL");
        }
        if (uri.getHost() == null || !("https".equals(uri.getScheme()) || allowPlainHttp && "http".equals(uri.getScheme()))) {
            return Optional.of("Channel " + normalise(channel) + " must use an https URL");
        }
        return Optional.empty();
    }

    Optional<ChannelTransport> transport(String channel) {
        var local = locals().get(normalise(channel));
        if (local != null) {
            return Optional.of(m -> {
                var a = local.receive(m.getMessageType(), m.getIdempotencyKey(), m.getPayload());
                return new ChannelTransport.Result(a.accepted() ? ChannelTransport.Outcome.DELIVERED : ChannelTransport.Outcome.REJECTED, null, a.detail());
            });
        }
        if (problem(channel).isPresent()) {
            return Optional.empty();
        }
        var c = configured.get(normalise(channel));
        return Optional.of(new WebhookTransport(http, URI.create(c.url().trim()), c.secret(), props.requestTimeout()));
    }

    /** When the channel's circuit is open, the time it closes again. */
    Optional<Instant> openUntil(String channel, Instant now) {
        var b = breakers.get(normalise(channel));
        return b != null && b.openUntil() != null && b.openUntil().isAfter(now) ? Optional.of(b.openUntil()) : Optional.empty();
    }

    void succeeded(String channel) {
        breakers.remove(normalise(channel));
    }

    void failed(String channel, Instant now) {
        breakers.compute(normalise(channel), (k, b) -> {
            var failures = (b == null ? 0 : b.failures()) + 1;
            return new Breaker(failures, failures >= threshold ? now.plus(cooldown) : null);
        });
    }

    Map<String, ChannelView> views(Instant now) {
        var out = new LinkedHashMap<String, ChannelView>();
        locals().keySet().forEach(name -> out.put(name, new ChannelView(name, "simulator (in the FAS)", true, null, openUntil(name, now).isPresent(),
                openUntil(name, now).orElse(null), 0)));
        configured.forEach((name, c) -> {
            var problem = problem(name).orElse(null);
            String host = null;
            try {
                host = c.url() == null ? null : URI.create(c.url().trim()).getHost();
            } catch (IllegalArgumentException e) {
                // reported as the problem
            }
            var b = breakers.get(name);
            out.put(name, new ChannelView(name, host, problem == null, problem, openUntil(name, now).isPresent(),
                    openUntil(name, now).orElse(null), b == null ? 0 : b.failures()));
        });
        return out;
    }
}

/**
 * Delivers a message as an HTTP POST of its JSON payload. The receiver checks {@code X-FAS-Signature}: the hex
 * HMAC-SHA256, keyed with the channel's secret, of {@code <X-FAS-Timestamp>.<body>}; it discards repeats by
 * {@code Idempotency-Key}. Any 2xx is delivery; 408, 425, 429 and 5xx are retried; other answers are rejections.
 */
final class WebhookTransport implements ChannelTransport {

    static final String SIGNATURE = "X-FAS-Signature";
    static final String TIMESTAMP = "X-FAS-Timestamp";

    private final HttpClient http;
    private final URI url;
    private final String secret;
    private final Duration timeout;

    WebhookTransport(HttpClient http, URI url, String secret, Duration timeout) {
        this.http = http;
        this.url = url;
        this.secret = secret;
        this.timeout = timeout;
    }

    static String sign(String secret, String timestamp, String body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public Result send(OutboxMessage m) {
        var timestamp = String.valueOf(Instant.now().getEpochSecond());
        var request = HttpRequest.newBuilder(url).timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", m.getIdempotencyKey())
                .header("X-FAS-Message-Id", m.getPublicId().toString())
                .header("X-FAS-Message-Type", m.getMessageType())
                .header(TIMESTAMP, timestamp)
                .header(SIGNATURE, sign(secret, timestamp, m.getPayload()))
                .POST(HttpRequest.BodyPublishers.ofString(m.getPayload(), StandardCharsets.UTF_8))
                .build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            var status = response.statusCode();
            var body = response.body() == null ? "" : response.body();
            var detail = "HTTP " + status + (body.isBlank() ? "" : ": " + (body.length() > 500 ? body.substring(0, 500) : body));
            if (status >= 200 && status < 300) {
                return new Result(Outcome.DELIVERED, status, detail);
            }
            if (status == 408 || status == 425 || status == 429 || status >= 500) {
                return new Result(Outcome.RETRY, status, detail);
            }
            return new Result(Outcome.REJECTED, status, detail);
        } catch (HttpTimeoutException e) {
            return new Result(Outcome.RETRY, null, "Timed out after " + timeout.toSeconds() + " s");
        } catch (ConnectException e) {
            return new Result(Outcome.RETRY, null, "Connection refused");
        } catch (java.io.IOException e) {
            return new Result(Outcome.RETRY, null, "Connection failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(Outcome.RETRY, null, "Interrupted");
        }
    }
}
