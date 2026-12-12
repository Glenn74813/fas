package ph.gov.pcso.fas.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The SMS gateway sender (CL-041) against a stub HTTP gateway: request shape, key header, template, failures. */
class HttpSmsSenderTest {

    HttpServer server;
    final AtomicReference<String> body = new AtomicReference<>();
    final AtomicReference<String> auth = new AtomicReference<>();
    final AtomicReference<String> contentType = new AtomicReference<>();
    final AtomicInteger status = new AtomicInteger(200);

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/send", ex -> {
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            contentType.set(ex.getRequestHeaders().getFirst("Content-Type"));
            var answer = status.get() == 200 ? "{\"id\":\"m-1\"}" : "{\"error\":\"quota\"}";
            ex.sendResponseHeaders(status.get(), answer.length());
            ex.getResponseBody().write(answer.getBytes(StandardCharsets.UTF_8));
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private HttpSmsSender sender(String bodyTemplate, boolean allowHttp) {
        return new HttpSmsSender("http://127.0.0.1:" + server.getAddress().getPort() + "/send", "test-key-123", "Authorization", "Bearer ",
                "PCSO", bodyTemplate, "PCSO FAS: {body}", "application/json", Duration.ofSeconds(5), allowHttp);
    }

    @Test
    void postsTheMessageWithTheKeyAndSenderId() throws Exception {
        var s = sender(null, true);
        assertThat(s.channel()).isEqualTo(Notification.Channel.SMS);
        assertThat(s.simulated()).isFalse();
        s.send("+639171234567", "Approval waiting", "DV \"2026-001\" waits for you\nby Friday", null);
        assertThat(auth.get()).isEqualTo("Bearer test-key-123");
        assertThat(contentType.get()).startsWith("application/json");
        assertThat(body.get()).isEqualTo("{\"to\":\"+639171234567\",\"from\":\"PCSO\",\"message\":\"PCSO FAS: DV \\\"2026-001\\\" waits for you\\nby Friday\"}");
    }

    @Test
    void theBodyFollowsTheConfiguredTemplate() throws Exception {
        sender("{\"msisdn\":\"{to}\",\"mask\":\"{sender}\",\"text\":\"{message}\"}", true).send("09171234567", "s", "Hello", null);
        assertThat(body.get()).isEqualTo("{\"msisdn\":\"09171234567\",\"mask\":\"PCSO\",\"text\":\"PCSO FAS: Hello\"}");
    }

    @Test
    void theGatewaysMessageIdIsKeptForItsDeliveryReports() throws Exception {
        assertThat(sender(null, true).send("09171234567", "s", "Hello", null)).isEqualTo("m-1");
        assertThat(HttpSmsSender.messageId("{\"data\":{\"message_id\":12345}}", java.util.List.of("messageId", "message_id", "id"))).isEqualTo("12345");
        assertThat(HttpSmsSender.messageId("accepted", java.util.List.of("id"))).isNull();
    }

    @Test
    void aRefusalThrowsSoTheDispatcherRetries() {
        status.set(429);
        assertThatThrownBy(() -> sender(null, true).send("09171234567", "s", "Hello", null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HTTP 429").hasMessageContaining("quota");
    }

    @Test
    void plainHttpAndAMissingKeyAreRefusedAtStartup() {
        assertThatThrownBy(() -> sender(null, false)).isInstanceOf(IllegalStateException.class).hasMessageContaining("HTTPS");
        assertThatThrownBy(() -> new HttpSmsSender("https://sms.example.invalid/send", " ", "Authorization", "Bearer ", "PCSO", null, "{body}",
                "application/json", Duration.ofSeconds(5), false)).isInstanceOf(IllegalStateException.class).hasMessageContaining("FAS_SMS_API_KEY");
    }
}
