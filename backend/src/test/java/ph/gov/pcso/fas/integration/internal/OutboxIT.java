package ph.gov.pcso.fas.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.integration.OutboxApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The transactional outbox and its relay on SQL Server (C AD-02; H "Adapter pattern"), delivering to a local webhook
 * receiver that checks the HMAC signature: messages are stored with the change that causes them or not at all, sent
 * once per idempotency key, retried with backoff, dead-lettered with an alert, held while their channel is missing,
 * released by an administrator, and paused while a failing channel's circuit is open. The signing secret is made up
 * for each run; no partner system is contacted.
 */
@Tag("MP-17-06")
@Tag("TOR-27.3.1")
class OutboxIT extends SqlServerIntegrationTest {

    static final String SECRET = HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
    static final HttpServer RECEIVER = receiver();
    static final int CLOSED_PORT = closedPort();
    /** Statuses the receiver answers per idempotency key, in order; 200 once they run out. */
    static final Map<String, Deque<Integer>> SCRIPT = new ConcurrentHashMap<>();
    static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();

    record Received(String idempotencyKey, String messageId, String type, boolean signatureValid, String body) {
    }

    @DynamicPropertySource
    static void channels(DynamicPropertyRegistry r) {
        r.add("fas.integrations.webhooks.channels.HOOKIT.url", () -> "http://127.0.0.1:" + RECEIVER.getAddress().getPort() + "/hook");
        r.add("fas.integrations.webhooks.channels.HOOKIT.secret", () -> SECRET);
        r.add("fas.integrations.webhooks.channels.DOWNIT.url", () -> "http://127.0.0.1:" + CLOSED_PORT + "/hook");
        r.add("fas.integrations.webhooks.channels.DOWNIT.secret", () -> SECRET);
        r.add("fas.integrations.webhooks.channels.NOSECRETIT.url", () -> "https://receiver.example.test/hook");
        r.add("fas.integrations.outbox.max-attempts", () -> "3");
        r.add("fas.integrations.outbox.backoff-base", () -> "PT0S");
        r.add("fas.integrations.outbox.breaker-threshold", () -> "3");
    }

    @AfterAll
    static void stop() {
        RECEIVER.stop(0);
    }

    private static HttpServer receiver() {
        try {
            var s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/hook", x -> {
                var body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var h = x.getRequestHeaders();
                var key = h.getFirst("Idempotency-Key");
                var expected = WebhookTransport.sign(SECRET, h.getFirst("X-FAS-Timestamp"), body);
                RECEIVED.add(new Received(key, h.getFirst("X-FAS-Message-Id"), h.getFirst("X-FAS-Message-Type"),
                        expected.equals(h.getFirst("X-FAS-Signature")), body));
                var queue = SCRIPT.get(key);
                Integer next = queue == null ? null : queue.poll();
                var status = next == null ? 200 : next;
                var answer = (status == 200 ? "{\"received\":true}" : "{\"error\":\"scripted " + status + "\"}").getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(status, answer.length);
                try (var out = x.getResponseBody()) {
                    out.write(answer);
                }
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int closedPort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired
    ApplicationContext ctx;
    @Autowired
    OutboxApi outbox;
    @Autowired
    OutboxService service;
    @Autowired
    OutboxRelay relay;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    ConfigLookup config;
    @Autowired
    BusinessClock clock;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ObjectMapper json;

    long admin;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        admin = fx.user("Integration Admin");
        fx.activeGrant(admin, "INTEGRATION_ADMIN");
        synchronized (OutboxIT.class) {
            if (config.effective(Subscription.KEY, clock.today()).isEmpty()) {
                var maker = fx.user("Config Maker");
                fx.activeGrant(maker, "CONFIG_MAKER");
                var checker = fx.user("Config Approver");
                fx.activeGrant(checker, "CONFIG_APPROVER");
                // only this test's own document types, so other tests' approvals send nothing
                new ConfigTestSupport(ctx).approved(maker, checker, Subscription.KEY, """
                        [{"event":"WORKFLOW_COMPLETED","channel":"HOOKIT","documentTypes":["OUTBOX_IT"],"outcomes":["APPROVED"]},
                         {"event":"WORKFLOW_COMPLETED","channel":"NOWHEREIT","documentTypes":["OUTBOX_IT_HELD"]}]""", clock.today());
            }
        }
    }

    private String status(UUID id) {
        return jdbc.sql("SELECT status FROM intg.outbox_message WHERE public_id = :id").param("id", id).query(String.class).single();
    }

    private UUID enqueue(String channel, String key) {
        return tx.execute(s -> outbox.enqueue(new OutboxApi.Message(channel, "TEST_EVENT", "integration-test", "REF-" + key, key, Map.of("n", 1))));
    }

    private void completed(UUID instance, String docType, WorkflowEvents.Outcome outcome) {
        tx.executeWithoutResult(s -> events.publishEvent(new WorkflowEvents.InstanceCompleted(instance, docType, "DOC:" + instance, outcome, 1L, 2L, "a comment")));
    }

    private List<OutboxService.MessageView> forSource(String ref) {
        return Actors.as(admin, () -> service.list(null, null)).stream().filter(m -> m.sourceRef().equals(ref)).toList();
    }

    @Test
    void aSubscribedApprovalIsDeliveredOnceSignedAndTheRollbackOfItsTransactionSendsNothing() throws Exception {
        var instance = UUID.randomUUID();
        completed(instance, "OUTBOX_IT", WorkflowEvents.Outcome.APPROVED);
        completed(UUID.randomUUID(), "OUTBOX_IT", WorkflowEvents.Outcome.REJECTED); // outcome not subscribed
        completed(UUID.randomUUID(), "SOMETHING_ELSE", WorkflowEvents.Outcome.APPROVED); // document type not subscribed
        var queued = forSource("OUTBOX_IT:DOC:" + instance);
        assertThat(queued).singleElement().satisfies(m -> {
            assertThat(m.channel()).isEqualTo("HOOKIT");
            assertThat(m.status()).isEqualTo("PENDING");
        });
        // the same event again (e.g. a redelivered listener) does not make a second message
        completed(instance, "OUTBOX_IT", WorkflowEvents.Outcome.APPROVED);
        assertThat(forSource("OUTBOX_IT:DOC:" + instance)).hasSize(1);

        // a message whose transaction rolls back never existed
        var rolledBack = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            events.publishEvent(new WorkflowEvents.InstanceCompleted(rolledBack, "OUTBOX_IT", "DOC:" + rolledBack, WorkflowEvents.Outcome.APPROVED, 1L, 2L, null));
            s.setRollbackOnly();
        });
        assertThat(forSource("OUTBOX_IT:DOC:" + rolledBack)).isEmpty();

        var id = queued.getFirst().id();
        relay.relay();
        assertThat(status(id)).isEqualTo("DELIVERED");
        var got = RECEIVED.stream().filter(r -> r.messageId().equals(id.toString())).toList();
        assertThat(got).singleElement().satisfies(r -> {
            assertThat(r.signatureValid()).isTrue();
            assertThat(r.type()).isEqualTo("WORKFLOW_COMPLETED");
            assertThat(r.idempotencyKey()).isEqualTo("WORKFLOW_COMPLETED:" + instance + ":HOOKIT");
        });
        var body = json.readTree(got.getFirst().body());
        assertThat(body.path("id").asText()).isEqualTo(id.toString());
        assertThat(body.path("data").path("outcome").asText()).isEqualTo("APPROVED");
        assertThat(body.path("data").path("documentType").asText()).isEqualTo("OUTBOX_IT");
        assertThat(body.path("data").has("reason")).isFalse(); // comments and people stay in the FAS
        var detail = Actors.as(admin, () -> service.detail(id));
        assertThat(detail.attempts()).extracting(OutboxService.AttemptView::outcome).containsExactly("DELIVERED");
        assertThat(detail.payloadSha256()).isEqualTo(OutboxService.sha256(detail.payload()));

        relay.relay();
        assertThat(RECEIVED.stream().filter(r -> r.messageId().equals(id.toString()))).hasSize(1); // delivered once
    }

    @Test
    void transientFailuresAreRetriedAndEveryAttemptIsKept() {
        var key = "retry-" + UUID.randomUUID();
        SCRIPT.put(key, new ArrayDeque<>(List.of(503, 429)));
        var id = enqueue("HOOKIT", key);
        relay.relay();
        assertThat(status(id)).isEqualTo("PENDING");
        relay.relay();
        relay.relay();
        assertThat(status(id)).isEqualTo("DELIVERED");
        var detail = Actors.as(admin, () -> service.detail(id));
        assertThat(detail.attempts()).extracting(OutboxService.AttemptView::outcome).containsExactly("RETRY", "RETRY", "DELIVERED");
        assertThat(detail.attempts()).extracting(OutboxService.AttemptView::httpStatus).containsExactly(503, 429, 200);
        assertThat(detail.message().attempts()).isEqualTo(3);
    }

    @Test
    void aRejectedMessageIsDeadLetteredWithAnAlertAndCanBeReleased() {
        var key = "reject-" + UUID.randomUUID();
        SCRIPT.put(key, new ArrayDeque<>(List.of(400)));
        var id = enqueue("HOOKIT", key);
        relay.relay();
        assertThat(status(id)).isEqualTo("DEAD");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'INTEGRATION' AND link LIKE :l")
                .param("u", admin).param("l", "%" + id + "%").query(Long.class).single()).isPositive();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'OUTBOX_DEAD' AND alert = 1 AND object_id = :o")
                .param("o", id.toString()).query(Long.class).single()).isEqualTo(1);

        assertThatThrownBy(() -> Actors.as(admin, () -> service.release(id, " "))).isInstanceOf(Errors.RuleViolation.class);
        var auditor = new IdentityFixtures(ctx).user("Auditor");
        new IdentityFixtures(ctx).activeGrant(auditor, "AUDITOR");
        assertThatThrownBy(() -> Actors.as(auditor, () -> service.release(id, "retry"))).isInstanceOf(Errors.Forbidden.class);
        assertThat(Actors.as(admin, () -> service.release(id, "Receiver fixed its validation")).status()).isEqualTo("PENDING");
        relay.relay();
        assertThat(status(id)).isEqualTo("DELIVERED");
        assertThat(Actors.as(admin, () -> service.detail(id)).attempts()).extracting(OutboxService.AttemptView::outcome)
                .containsExactly("REJECTED", "DELIVERED");
    }

    @Test
    void aMessageForAMissingChannelIsHeldUntilTheChannelExists() {
        var instance = UUID.randomUUID();
        completed(instance, "OUTBOX_IT_HELD", WorkflowEvents.Outcome.CANCELLED);
        var m = forSource("OUTBOX_IT_HELD:DOC:" + instance).getFirst();
        assertThat(m.status()).isEqualTo("HELD");
        assertThat(m.lastError()).contains("No connection is configured for channel NOWHEREIT");
        assertThatThrownBy(() -> Actors.as(admin, () -> service.release(m.id(), "try again")))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("NOWHEREIT");

        var noSecret = enqueue("NOSECRETIT", "nosecret-" + UUID.randomUUID());
        assertThat(status(noSecret)).isEqualTo("HELD");
        assertThat(Actors.as(admin, () -> service.channels())).anySatisfy(c -> {
            assertThat(c.name()).isEqualTo("NOSECRETIT");
            assertThat(c.configured()).isFalse();
            assertThat(c.problem()).contains("signing secret");
        }).anySatisfy(c -> {
            assertThat(c.name()).isEqualTo("HOOKIT");
            assertThat(c.configured()).isTrue();
            assertThat(c.host()).isEqualTo("127.0.0.1");
        });
        assertThat(json.valueToTree(Actors.as(admin, () -> service.channels())).toString()).doesNotContain(SECRET);
    }

    @Test
    void anUnreachableChannelGivesUpAfterTheLimitAndThenRestsWithoutUsingAttempts() {
        var first = enqueue("DOWNIT", "down-" + UUID.randomUUID());
        relay.relay();
        relay.relay();
        relay.relay();
        assertThat(status(first)).isEqualTo("DEAD");
        assertThat(Actors.as(admin, () -> service.detail(first)).attempts()).hasSize(3)
                .allSatisfy(a -> assertThat(a.outcome()).isEqualTo("RETRY"));

        var second = enqueue("DOWNIT", "down-" + UUID.randomUUID());
        relay.relay();
        var m = Actors.as(admin, () -> service.detail(second)).message();
        assertThat(m.status()).isEqualTo("PENDING");
        assertThat(m.attempts()).isZero();
        assertThat(m.lastError()).contains("resting");
        assertThat(m.nextAttemptAt()).isAfter(clock.now());
        assertThat(Actors.as(admin, () -> service.channels())).anySatisfy(c -> {
            assertThat(c.name()).isEqualTo("DOWNIT");
            assertThat(c.circuitOpen()).isTrue();
        });
    }

    @Test
    void enqueueingNeedsTheProducersTransactionAndTheSameKeyGivesTheSameMessage() {
        assertThatThrownBy(() -> outbox.enqueue(new OutboxApi.Message("HOOKIT", "TEST_EVENT", "integration-test", "R", "no-tx-" + UUID.randomUUID(), Map.of())))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        var key = "same-" + UUID.randomUUID();
        assertThat(enqueue("HOOKIT", key)).isEqualTo(enqueue("HOOKIT", key));
    }

    @Test
    void subscriptionsAreCheckedBeforeApproval() {
        var v = new SubscriptionValidator(json);
        assertThat(v.validate(Subscription.KEY, "[{\"event\":\"WORKFLOW_COMPLETED\",\"channel\":\"PCSOAPPS\"}]")).isEmpty();
        assertThat(v.validate(Subscription.KEY, "[{\"event\":\"JOURNAL_POSTED\",\"channel\":\"PCSOAPPS\"}]")).singleElement().asString().contains("Unknown event");
        assertThat(v.validate(Subscription.KEY, "[{\"event\":\"WORKFLOW_COMPLETED\",\"channel\":\"bad channel\"}]")).hasSize(1);
        assertThat(v.validate(Subscription.KEY, "[{\"event\":\"WORKFLOW_COMPLETED\",\"channel\":\"A\",\"outcomes\":[\"MAYBE\"]}]")).hasSize(1);
        assertThat(v.validate(Subscription.KEY, "[{\"event\":\"WORKFLOW_COMPLETED\",\"channel\":\"A\"},{\"event\":\"WORKFLOW_COMPLETED\",\"channel\":\"a\"}]")).hasSize(1);
        assertThat(v.validate(Subscription.KEY, "not json")).hasSize(1);
    }
}
