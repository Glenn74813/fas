package ph.gov.pcso.fas.operations.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.SecurityEvents;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The error and transaction logs (TOR 27.4.2, 27.4.4, 27.4.5, 27.5.4-27.5.6), rate limiting and security monitoring
 * (MP-16.1-05, MP-17-05; TOR 27.6.6), and the audited reveal of masked values (MP-16.2-03, MP-16.2-05; TOR 27.6.16),
 * through HTTP like a browser. A probe controller stands in for a failing handler. The mutating-call limit is lowered
 * to 5 a minute for this context.
 */
@AutoConfigureMockMvc
@Import(OperationsIT.Probe.class)
@TestPropertySource(properties = "fas.security.rate-limit.mutating-per-minute=5")
@Tag("TOR-27.4")
@Tag("TOR-27.5")
@Tag("MP-16.1-05")
class OperationsIT extends SqlServerIntegrationTest {

    @RestController
    static class Probe {
        record Body(String note) {
        }

        @PostMapping("/api/v1/probe/boom")
        String boom(@RequestBody Body body) {
            throw new IllegalStateException("synthetic failure for the error log");
        }

        @PostMapping("/api/v1/probe/items/{id}")
        String item(@PathVariable long id) {
            return "ok " + id;
        }

        static final java.util.concurrent.atomic.AtomicInteger CALLS = new java.util.concurrent.atomic.AtomicInteger();

        @PostMapping("/api/v1/probe/counter")
        java.util.Map<String, Object> counter(@RequestBody Body body) {
            return java.util.Map.of("note", body.note(), "call", CALLS.incrementAndGet());
        }
    }

    @Autowired
    ApplicationContext ctx;
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    OperationsLogs logs;
    @Autowired
    SecurityMonitor monitor;
    @Autowired
    Alerts alerts;
    @Autowired
    RateLimitFilter rateLimit;
    @Autowired
    ObjectMapper json;
    @Autowired
    IdempotencyPurgeJob idempotencyPurge;

    IdentityFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new IdentityFixtures(ctx);
        alerts.reset();
        monitor.reset();
        rateLimit.reset();
    }

    private OidcLoginRequestPostProcessor as(long userId) {
        var oid = jdbc.sql("SELECT entra_oid FROM iam.fas_user WHERE id = :id").param("id", userId).query(String.class).single();
        return oidcLogin().idToken(t -> t.claim("oid", oid.toLowerCase()).subject("sub-" + userId));
    }

    private long notices(long userId, String category) {
        return jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = :c AND channel = 'IN_APP'")
                .param("u", userId).param("c", category).query(Long.class).single();
    }

    @Test
    void anUnexpectedErrorIsLoggedWithItsTransactionAndTheAdministratorsAreAlerted() throws Exception {
        var admin = fx.user("System Admin");
        fx.activeGrant(admin, "SYSTEM_ADMIN");
        var clerk = fx.user("Plain Clerk");

        var res = mvc.perform(post("/api/v1/probe/boom").with(as(clerk)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"x\"}"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                // the client never sees the internals
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("synthetic")))).andReturn();
        var correlation = json.readTree(res.getResponse().getContentAsString()).get("correlationId").asText();

        // the error log: TOR 27.4.4's fields and the action taken (27.5.5)
        var row = jdbc.sql("""
                SELECT severity, error_code, error_type, message, source, stack_trace, affected_resource, environment, user_id, client_ip, action_taken, status,
                    public_id
                FROM ops.error_log WHERE correlation_id = :c""").param("c", correlation).query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getLong(9), rs.getString(10),
                rs.getString(11), rs.getString(12), UUID.fromString(rs.getString(13))}).single();
        assertThat(row[0]).isEqualTo("ERROR");
        assertThat(row[1]).isEqualTo("INTERNAL_ERROR");
        assertThat(row[2]).isEqualTo(IllegalStateException.class.getName());
        assertThat(row[3]).isEqualTo("synthetic failure for the error log");
        assertThat(row[4]).isEqualTo("Probe.boom");
        assertThat((String) row[5]).contains("IllegalStateException").contains("OperationsIT");
        assertThat(row[6]).isEqualTo("POST /api/v1/probe/boom");
        assertThat((String) row[7]).startsWith("FAS ").contains("Java");
        assertThat(row[8]).isEqualTo(clerk);
        assertThat(row[9]).isNotNull();
        assertThat((String) row[10]).contains("rolled back");
        assertThat(row[11]).isEqualTo("OPEN");
        // TOR 27.5.6: the administrators are alerted, once for a burst
        assertThat(notices(admin, "SYSTEM")).isEqualTo(1);
        mvc.perform(post("/api/v1/probe/boom").with(as(clerk)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isInternalServerError());
        assertThat(notices(admin, "SYSTEM")).isEqualTo(1);

        // the transaction log: TOR 27.4.5's fields, with the same ID
        var tx = jdbc.sql("""
                SELECT user_id, method, path, operation, http_status, status, error_code, duration_ms, request_bytes, response_bytes, client_ip
                FROM ops.transaction_log WHERE transaction_id = :c""").param("c", correlation).query((rs, n) -> new Object[] {rs.getLong(1),
                rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getString(6), rs.getString(7), rs.getInt(8), rs.getLong(9),
                rs.getLong(10), rs.getString(11)}).single();
        assertThat(tx[0]).isEqualTo(clerk);
        assertThat(tx[1]).isEqualTo("POST");
        assertThat(tx[2]).isEqualTo("/api/v1/probe/boom");
        assertThat(tx[3]).isEqualTo("Probe.boom");
        assertThat(tx[4]).isEqualTo(500);
        assertThat(tx[5]).isEqualTo("FAILED");
        assertThat(tx[6]).isEqualTo("INTERNAL_ERROR");
        assertThat((int) tx[7]).isNotNegative();
        assertThat((long) tx[8]).isEqualTo(12L);
        assertThat((long) tx[9]).isPositive();
        assertThat(tx[10]).isNotNull();
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM ops.transaction_log WHERE transaction_id = :c").param("c", correlation).update())
                .hasMessageContaining("append-only");

        // the administrator finds, acknowledges and resolves it (TOR 27.5.4); others cannot see the logs
        var id = (UUID) row[12];
        assertThat(Actors.as(admin, () -> logs.errors(null, null, "ERROR", "OPEN", 0, 200))).extracting(OperationsLogs.ErrorRow::id).contains(id);
        assertThat(Actors.as(admin, () -> logs.error(id)).stackTrace()).contains("IllegalStateException");
        assertThat(Actors.as(admin, () -> logs.handle(id, "acknowledge", null)).error().status()).isEqualTo("ACKNOWLEDGED");
        assertThatThrownBy(() -> Actors.as(admin, () -> logs.handle(id, "resolve", " "))).isInstanceOf(Errors.RuleViolation.class);
        var resolved = Actors.as(admin, () -> logs.handle(id, "resolve", "Probe fixed"));
        assertThat(resolved.error().status()).isEqualTo("RESOLVED");
        assertThat(resolved.error().handledByName()).isEqualTo("System Admin");
        assertThatThrownBy(() -> Actors.as(admin, () -> logs.handle(id, "acknowledge", null))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(admin, () -> logs.transactions(null, null, clerk, "FAILED", null, "probe/boom", 0, 50))).hasSize(2);
        assertThat(Actors.as(admin, () -> logs.counts()).transactionsToday()).isPositive();
        assertThatThrownBy(() -> Actors.as(clerk, () -> logs.errors(null, null, null, null, 0, 50))).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void aSuccessfulChangeIsLoggedWithTheDataItAffected() throws Exception {
        var clerk = fx.user("Item Clerk");
        var res = mvc.perform(post("/api/v1/probe/items/42").with(as(clerk)).with(csrf())).andExpect(status().isOk()).andReturn();
        var correlation = res.getResponse().getHeader("X-Correlation-Id");
        var row = jdbc.sql("SELECT affected_data, status, error_code, response_bytes FROM ops.transaction_log WHERE transaction_id = :c").param("c", correlation)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)}).single();
        assertThat(row[0]).isEqualTo("/api/v1/probe/items/{id} {id=42}");
        assertThat(row[1]).isEqualTo("SUCCESS");
        assertThat(row[2]).isNull();
        assertThat(row[3]).isEqualTo(5L);
        // reads are not transactions
        var read = mvc.perform(get("/api/v1/me").with(as(clerk))).andExpect(status().isOk()).andReturn().getResponse().getHeader("X-Correlation-Id");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ops.transaction_log WHERE transaction_id = :c").param("c", read).query(Long.class).single()).isZero();
    }

    @Test
    void tooManyChangesInAMinuteAreRefusedAndTheSecurityAdministratorsAlerted() throws Exception {
        var security = fx.user("Security Admin");
        fx.activeGrant(security, "SECURITY_ADMIN");
        var busy = fx.user("Busy Clerk");
        int status = 0;
        String retryAfter = null;
        String correlation = null;
        // 5 a minute; at most 11 calls even if a minute ends in between
        for (int i = 0; i < 11 && status != 429; i++) {
            var r = mvc.perform(post("/api/v1/probe/items/" + i).with(as(busy)).with(csrf())).andReturn().getResponse();
            status = r.getStatus();
            retryAfter = r.getHeader("Retry-After");
            correlation = r.getHeader("X-Correlation-Id");
        }
        assertThat(status).isEqualTo(429);
        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 60);
        assertThat(jdbc.sql("SELECT status + ':' + error_code FROM ops.transaction_log WHERE transaction_id = :c").param("c", correlation)
                .query(String.class).single()).isEqualTo("REJECTED:RATE_LIMITED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'RATE_LIMITED' AND actor_user_id = :u").param("u", busy)
                .query(Long.class).single()).isEqualTo(1);
        assertThat(notices(security, "SECURITY")).isEqualTo(1);
        // reads still have their own, higher limit
        mvc.perform(get("/api/v1/me").with(as(busy))).andExpect(status().isOk());
    }

    @Test
    void repeatedFailedSignInsAndDenialsRaiseSecurityAlerts() throws Exception {
        var security = fx.user("Security Admin 2");
        fx.activeGrant(security, "SECURITY_ADMIN");
        // a callback that matches no sign-in this server started: refused, back to the sign-in page
        for (int i = 0; i < 5; i++) {
            var target = mvc.perform(get("/login/oauth2/code/entra").param("code", "c" + i).param("state", "forged" + i).remoteAddress("10.20.30.40"))
                    .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
            assertThat(target).contains("error");
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'SIGN_IN_FAILED' AND client_ip = '10.20.30.40' AND reason LIKE '%authorization_request_not_found%'")
                .query(Long.class).single()).isEqualTo(5);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'SECURITY_ALERT' AND alert = 1 AND reason LIKE 'SIGN_IN_FAILED: 5 failed sign-ins%10.20.30.40'")
                .query(Long.class).single()).isEqualTo(1);
        assertThat(notices(security, "SECURITY")).isEqualTo(1);

        // ten denied actions by one user
        var nosy = fx.user("Nosy Clerk");
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> Actors.as(nosy, () -> logs.errors(null, null, null, null, 0, 10))).isInstanceOf(Errors.Forbidden.class);
        }
        assertThat(notices(security, "SECURITY")).isEqualTo(2);
        var events = Actors.as(security, () -> logs.securityEvents(1, true));
        assertThat(events).anySatisfy(e -> {
            assertThat(e.action()).isEqualTo("SECURITY_ALERT");
            assertThat(e.reason()).startsWith("ACCESS_DENIED: 10 denied actions").endsWith("(#" + nosy + ")");
        });
        // more of the same within the window: still one alert
        assertThatThrownBy(() -> Actors.as(nosy, () -> logs.errors(null, null, null, null, 0, 10))).isInstanceOf(Errors.Forbidden.class);
        assertThat(notices(security, "SECURITY")).isEqualTo(2);
        assertThatThrownBy(() -> Actors.as(nosy, () -> logs.securityEvents(1, false))).isInstanceOf(Errors.Forbidden.class);

        // the monitor counts per address: other addresses are not affected
        RequestContext.set(RequestContext.forRequest("corr-test-0001", "10.99.0.1", null, null));
        try {
            monitor.signal(SecurityEvents.Kind.SIGN_IN_FAILED, "Sign-in refused: test");
        } finally {
            RequestContext.clear();
        }
        assertThat(notices(security, "SECURITY")).isEqualTo(2);
    }

    @Test
    void maskedBankNumbersAreRevealedOnlyWithTheRightAndAttemptsWithoutItAlert() throws Exception {
        var security = fx.user("Security Admin 3");
        fx.activeGrant(security, "SECURITY_ADMIN");
        var supplierAdmin = fx.user("Supplier Admin");
        fx.activeGrant(supplierAdmin, "SUPPLIER_ADMIN");
        var supplierApprover = fx.user("Supplier Approver");
        fx.activeGrant(supplierApprover, "SUPPLIER_APPROVER");
        var treasurer = fx.user("Treasurer");
        fx.activeGrant(treasurer, "TREASURER");
        var sfx = String.format("%06d", System.nanoTime() % 1_000_000);
        var code = "UM" + sfx;
        var sup = new SupplierFixtures(ctx);
        sup.supplier(supplierAdmin, supplierApprover, code, "Unmask Supplier " + sfx, "7" + sfx + "11-00000", null, null);
        var bank = sup.bankAccount(supplierAdmin, supplierApprover, code, "5500-" + sfx + "-99");

        // the supplier admin sees it masked and may not reveal it
        mvc.perform(get("/api/v1/suppliers/" + code).with(as(supplierAdmin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.bankAccounts[0].accountNumberMasked").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(sfx))));
        mvc.perform(post("/api/v1/suppliers/" + code + "/bank-accounts/" + bank + "/reveal").with(as(supplierAdmin)).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'UNMASK_DENIED' AND alert = 1 AND actor_user_id = :u")
                .param("u", supplierAdmin).query(Long.class).single()).isEqualTo(1);
        assertThat(notices(security, "SECURITY")).isEqualTo(1);

        // the treasurer may, and it is audited
        mvc.perform(post("/api/v1/suppliers/" + code + "/bank-accounts/" + bank + "/reveal").with(as(treasurer)).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountNumber").value("5500" + sfx + "99"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'BANK_ACCOUNT_REVEALED' AND actor_user_id = :u AND object_id = :b")
                .param("u", treasurer).param("b", bank.toString()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    @Tag("MP-17-04")
    void aRetryWithTheSameIdempotencyKeyGetsTheFirstResponseWithoutRunningAgain() throws Exception {
        var clerk = fx.user("Retry Clerk");
        var key = "pay-" + System.nanoTime();
        var first = mvc.perform(post("/api/v1/probe/counter").with(as(clerk)).with(csrf()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"pay supplier\"}")).andExpect(status().isOk()).andReturn().getResponse();
        var calls = Probe.CALLS.get();
        var retry = mvc.perform(post("/api/v1/probe/counter").with(as(clerk)).with(csrf()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"pay supplier\"}")).andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true")).andReturn().getResponse();
        assertThat(retry.getContentAsString()).isEqualTo(first.getContentAsString());
        assertThat(Probe.CALLS.get()).isEqualTo(calls);   // nothing ran again
        // the same key for another request is refused; a malformed key too
        mvc.perform(post("/api/v1/probe/counter").with(as(clerk)).with(csrf()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"pay someone else\"}")).andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        mvc.perform(post("/api/v1/probe/counter").with(as(clerk)).with(csrf()).header("Idempotency-Key", "not a key!")
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"x\"}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
        assertThat(Probe.CALLS.get()).isEqualTo(calls);

        // a failed call keeps nothing, so its retry runs again
        var other = fx.user("Retry Clerk 2");
        var failing = "boom-" + System.nanoTime();
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/probe/boom").with(as(other)).with(csrf()).header("Idempotency-Key", failing)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"x\"}")).andExpect(status().is5xxServerError())
                    .andExpect(header().doesNotExist("Idempotency-Replayed"));
        }
        // keys are per user: another user's same key is a different request
        var third = fx.user("Retry Clerk 3");
        mvc.perform(post("/api/v1/probe/counter").with(as(third)).with(csrf()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"pay supplier\"}")).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotency-Replayed"));
        assertThat(Probe.CALLS.get()).isEqualTo(calls + 1);
        // after a day the key is forgotten
        jdbc.sql("UPDATE ops.idempotency_key SET created_at = DATEADD(day, -2, created_at) WHERE idem_key = :k").param("k", key).update();
        assertThat(idempotencyPurge.purge()).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ops.idempotency_key WHERE idem_key = :k").param("k", key).query(Long.class).single()).isZero();
    }
}
