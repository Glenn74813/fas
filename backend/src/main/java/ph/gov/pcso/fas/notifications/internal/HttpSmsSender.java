package ph.gov.pcso.fas.notifications.internal;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * SMS through the contracted gateway's HTTP API (TOR 8.1, 23.6; CL-041). Chosen with
 * {@code fas.notifications.sms.provider=http}; the gateway, its key and the sender ID come from the server's
 * configuration (environment variables), never from the database or the screen:
 * <ul>
 * <li>{@code FAS_SMS_ENDPOINT}: the gateway's send URL (HTTPS only, unless {@code fas.notifications.sms.http.allow-http} is set
 * for a test stub);</li>
 * <li>{@code FAS_SMS_API_KEY}: the key, sent in the header {@code FAS_SMS_AUTH_HEADER} (default {@code Authorization}) with
 * the prefix {@code FAS_SMS_AUTH_PREFIX} (default {@code Bearer });</li>
 * <li>{@code FAS_SMS_SENDER_ID}: the registered sender name or mask;</li>
 * <li>{@code FAS_SMS_BODY_TEMPLATE}: the request body with {@code {to}}, {@code {sender}} and {@code {message}}
 * (JSON-escaped), default {@code {"to":"{to}","from":"{sender}","message":"{message}"}}; and
 * {@code FAS_SMS_MESSAGE_TEMPLATE}: the text with {@code {subject}} and {@code {body}}, default {@code PCSO FAS: {body}}.</li>
 * </ul>
 * Any 2xx answer is acceptance; anything else throws and the dispatcher retries with back-off. The gateway's message ID
 * is read from the answer's JSON field {@code FAS_SMS_ID_FIELD} (default: the first of {@code messageId}, {@code message_id},
 * {@code id}) so its delivery reports ({@code POST /api/v1/notifications/sms/delivery-reports}) can be matched.
 */
@Component
@ConditionalOnProperty(name = "fas.notifications.sms.provider", havingValue = "http")
class HttpSmsSender implements ChannelSender {

    static final String DEFAULT_BODY = "{\"to\":\"{to}\",\"from\":\"{sender}\",\"message\":\"{message}\"}";

    private final URI endpoint;
    private final String apiKey;
    private final String keyHeader;
    private final String keyPrefix;
    private final String senderId;
    private final String bodyTemplate;
    private final String messageTemplate;
    private final String contentType;
    private final HttpClient http;
    private final Duration timeout;
    private final java.util.List<String> idFields;

    HttpSmsSender(String endpoint, String apiKey, String keyHeader, String keyPrefix, String senderId, String bodyTemplate,
            String messageTemplate, String contentType, Duration timeout, boolean allowHttp) {
        this(endpoint, apiKey, keyHeader, keyPrefix, senderId, bodyTemplate, messageTemplate, contentType, timeout, allowHttp, "");
    }

    @org.springframework.beans.factory.annotation.Autowired
    HttpSmsSender(@Value("${fas.notifications.sms.http.endpoint}") String endpoint,
            @Value("${fas.notifications.sms.http.api-key:}") String apiKey,
            @Value("${fas.notifications.sms.http.auth-header:Authorization}") String keyHeader,
            @Value("${fas.notifications.sms.http.auth-prefix:Bearer }") String keyPrefix,
            @Value("${fas.notifications.sms.http.sender-id:PCSO}") String senderId,
            @Value("${fas.notifications.sms.http.body-template:" + "#{null}" + "}") String bodyTemplate,
            @Value("${fas.notifications.sms.http.message-template:PCSO FAS: {body}}") String messageTemplate,
            @Value("${fas.notifications.sms.http.content-type:application/json}") String contentType,
            @Value("${fas.notifications.sms.http.timeout:PT10S}") Duration timeout,
            @Value("${fas.notifications.sms.http.allow-http:false}") boolean allowHttp,
            @Value("${fas.notifications.sms.http.id-field:}") String idField) {
        this.endpoint = URI.create(endpoint.trim());
        if (!"https".equalsIgnoreCase(this.endpoint.getScheme()) && !(allowHttp && "http".equalsIgnoreCase(this.endpoint.getScheme()))) {
            throw new IllegalStateException("The SMS gateway endpoint must use HTTPS: " + this.endpoint.getHost());
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("FAS_SMS_API_KEY is required for the HTTP SMS gateway");
        }
        this.apiKey = apiKey.trim();
        this.keyHeader = keyHeader;
        this.keyPrefix = keyPrefix == null ? "" : keyPrefix;
        this.senderId = senderId;
        this.bodyTemplate = bodyTemplate == null || bodyTemplate.isBlank() ? DEFAULT_BODY : bodyTemplate;
        this.messageTemplate = messageTemplate;
        this.contentType = contentType;
        this.timeout = timeout;
        this.idFields = idField == null || idField.isBlank() ? java.util.List.of("messageId", "message_id", "id") : java.util.List.of(idField.trim());
        this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public Notification.Channel channel() {
        return Notification.Channel.SMS;
    }

    @Override
    public String send(String address, String subject, String body, String link) throws Exception {
        var message = messageTemplate.replace("{subject}", nz(subject)).replace("{body}", nz(body));
        var payload = bodyTemplate.replace("{to}", json(address)).replace("{sender}", json(senderId)).replace("{message}", json(message));
        var request = HttpRequest.newBuilder(endpoint).timeout(timeout).header("Content-Type", contentType)
                .header(keyHeader, keyPrefix + apiKey).POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8)).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            var answer = response.body() == null ? "" : response.body();
            throw new IllegalStateException("SMS gateway answered HTTP " + response.statusCode()
                    + (answer.isBlank() ? "" : ": " + answer.substring(0, Math.min(200, answer.length()))));
        }
        return messageId(response.body(), idFields);
    }

    @Override
    public String provider() {
        return "SMS gateway (" + endpoint.getHost() + ")";
    }

    /** The first of {@code fields} found in a JSON answer, as text; null when none is there. */
    static String messageId(String answer, java.util.List<String> fields) {
        if (answer == null || answer.isBlank()) {
            return null;
        }
        for (var f : fields) {
            var m = java.util.regex.Pattern.compile("\"" + java.util.regex.Pattern.quote(f) + "\"\\s*:\\s*(\"([^\"]{1,100})\"|([0-9A-Za-z_-]{1,100}))")
                    .matcher(answer);
            if (m.find()) {
                return m.group(2) != null ? m.group(2) : m.group(3);
            }
        }
        return null;
    }

    @Override
    public boolean simulated() {
        return false;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** The text as the inside of a JSON string. */
    static String json(String s) {
        var out = new StringBuilder();
        for (char c : nz(s).toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
