package ph.gov.pcso.fas.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.HexFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * API keys for system clients (TOR 27.3.3) through HTTP: a key authenticates its service account with that account's
 * granted roles only, without a session or CSRF token; wrong, revoked or expired keys, and keys of disabled clients,
 * get 401; keys are stored only as hashes. All clients and keys are synthetic.
 */
@AutoConfigureMockMvc
@Tag("TOR-27.3.3")
class ApiKeysIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    MockMvc mvc;
    @Autowired
    ApiKeyService keys;
    @Autowired
    UserService users;
    @Autowired
    JdbcClient jdbc;

    long admin;
    IdentityFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new IdentityFixtures(ctx);
        admin = fx.user("Security Admin");
        fx.activeGrant(admin, "SECURITY_ADMIN");
    }

    private long idOf(java.util.UUID publicId) {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE public_id = :p").param("p", publicId).query(Long.class).single();
    }

    private record Client(java.util.UUID id, long userId, String key) {
    }

    private Client client(String name, String role) {
        var c = Actors.as(admin, () -> keys.register(name + " " + System.nanoTime() % 100000, null));
        var userId = idOf(c.id());
        if (role != null) {
            fx.activeGrant(userId, role);
        }
        var issued = Actors.as(admin, () -> keys.issue(c.id(), "test server", null));
        return new Client(c.id(), userId, issued.key());
    }

    @Test
    void aKeyActsAsItsClientWithTheClientsRolesOnlyAndWithoutASession() throws Exception {
        var c = client("Synthetic CSIS link", "SECURITY_ADMIN");
        var me = mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, c.key())).andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value(org.hamcrest.Matchers.startsWith("Synthetic CSIS link")))
                .andExpect(jsonPath("$.permissions").value(org.hamcrest.Matchers.hasItem("iam:user:read"))).andReturn();
        assertThat(me.getRequest().getSession(false)).isNull();
        assertThat(me.getResponse().getHeaders("Set-Cookie")).noneMatch(h -> h.startsWith("SESSION"));
        // a state-changing call needs no CSRF token with a key
        mvc.perform(post("/api/v1/iam/clients").header(ApiKeyService.HEADER, c.key()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Created by a client\"}")).andExpect(status().isCreated());
        // but only what its roles allow
        mvc.perform(get("/api/v1/accounting/journals").header(ApiKeyService.HEADER, c.key())).andExpect(status().isForbidden());
        // the call is the client's even if a person's session comes with it
        var person = jdbc.sql("SELECT entra_oid FROM iam.fas_user WHERE id = :id").param("id", admin).query(String.class).single();
        mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, c.key()).with(oidcLogin().idToken(t -> t.claim("oid", person.toLowerCase()))))
                .andExpect(jsonPath("$.displayName").value(org.hamcrest.Matchers.startsWith("Synthetic CSIS link")));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM iam.api_key WHERE user_id = :u AND last_used_at IS NOT NULL").param("u", c.userId())
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void wrongRevokedAndExpiredKeysAndDisabledClientsAreRefused() throws Exception {
        var c = client("Synthetic bank feed", "AUDITOR");
        mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, c.key())).andExpect(status().isOk());
        var tampered = c.key().substring(0, c.key().length() - 1) + (c.key().endsWith("A") ? "B" : "A");
        mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, tampered)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("API_KEY_INVALID"));
        mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, "not-a-key")).andExpect(status().isUnauthorized());
        mvc.perform(get("/index.html").header(ApiKeyService.HEADER, c.key())).andExpect(status().isUnauthorized());

        // expired
        jdbc.sql("UPDATE iam.api_key SET expires_at = DATEADD(MINUTE, -1, SYSUTCDATETIME()), created_at = DATEADD(DAY, -2, SYSUTCDATETIME()) WHERE user_id = :u")
                .param("u", c.userId()).update();
        mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, c.key())).andExpect(status().isUnauthorized());

        // revoked
        var d = client("Synthetic HRIS link", "AUDITOR");
        var keyId = Actors.as(admin, () -> keys.clients()).stream().filter(x -> x.id().equals(d.id())).findFirst().orElseThrow().keys().get(0).id();
        Actors.as(admin, () -> keys.revoke(keyId, "Rotated (test)"));
        mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, d.key())).andExpect(status().isUnauthorized());
        assertThatThrownBy(() -> Actors.as(admin, () -> keys.revoke(keyId, "again"))).isInstanceOf(Errors.Conflict.class);

        // disabled client
        var e = client("Synthetic lottery feed", "AUDITOR");
        Actors.as(admin, () -> users.setEnabled(e.id(), false, "Decommissioned (test)"));
        mvc.perform(get("/api/v1/me").header(ApiKeyService.HEADER, e.key())).andExpect(status().isUnauthorized());
    }

    @Test
    void keysAreStoredAsHashesAndIssuedWithinTheLimits() throws Exception {
        var c = client("Synthetic gateway", null);
        var stored = jdbc.sql("SELECT key_prefix, key_hash FROM iam.api_key WHERE user_id = :u").param("u", c.userId())
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getBytes(2)}).single();
        assertThat(c.key()).startsWith((String) stored[0] + "_");
        assertThat(HexFormat.of().formatHex((byte[]) stored[1])).isEqualTo(HexFormat.of().formatHex(ApiKeyService.hash(c.key())));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE after_json LIKE :k").param("k", "%" + c.key().substring(15) + "%")
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'API_KEY_ISSUED' AND after_json LIKE :p")
                .param("p", "%" + stored[0] + "%").query(Long.class).single()).isEqualTo(1);

        var today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));
        assertThatThrownBy(() -> Actors.as(admin, () -> keys.issue(c.id(), "too long", today.plusDays(400)))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(admin, () -> keys.issue(c.id(), "past", today))).isInstanceOf(Errors.RuleViolation.class);
        // a person cannot be given keys, and a client cannot sign in as a person
        var personId = fx.publicId(admin);
        assertThatThrownBy(() -> Actors.as(admin, () -> keys.issue(personId, "nope", null))).isInstanceOf(Errors.NotFound.class);
        var clientOid = jdbc.sql("SELECT entra_oid FROM iam.fas_user WHERE id = :id").param("id", c.userId()).query(String.class).single();
        mvc.perform(get("/api/v1/me").with(oidcLogin().idToken(t -> t.claim("oid", clientOid.toLowerCase())))).andExpect(status().isForbidden());
        // only security administrators manage clients
        var clerk = fx.user("Clerk");
        assertThatThrownBy(() -> Actors.as(clerk, () -> keys.clients())).isInstanceOf(Errors.Forbidden.class);
    }
}
