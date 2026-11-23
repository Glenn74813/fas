package ph.gov.pcso.fas.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Sign-in through Entra ID, end to end against a local stand-in for the identity provider (TOR 27.2; MP §3.4): the
 * browser is sent to the authorization endpoint with PKCE, state and nonce; the callback's code is exchanged at the
 * token endpoint; the RS256-signed ID token is checked against the provider's keys, audience and nonce; the user is
 * provisioned by their object ID and gets a session. Forged tokens and tokens without an object ID are refused.
 * Nothing here contacts Microsoft.
 */
@AutoConfigureMockMvc
@Tag("MP-16.1-01")
@Tag("TOR-27.2")
class EntraSignInIT extends SqlServerIntegrationTest {

    static final RSAKey KEY = key();
    static final RSAKey OTHER_KEY = key();
    static final HttpServer IDP = idp();
    /** What the token endpoint answers for each code: the claims to sign and whether to sign with the wrong key. */
    static final Map<String, Grant> GRANTS = new ConcurrentHashMap<>();
    static final Map<String, String> VERIFIERS = new ConcurrentHashMap<>();

    record Grant(String nonce, String codeChallenge, Map<String, Object> claims, boolean forged) {
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry r) {
        var base = "http://127.0.0.1:" + IDP.getAddress().getPort();
        r.add("spring.security.oauth2.client.provider.entra.authorization-uri", () -> base + "/authorize");
        r.add("spring.security.oauth2.client.provider.entra.token-uri", () -> base + "/token");
        r.add("spring.security.oauth2.client.provider.entra.jwk-set-uri", () -> base + "/keys");
    }

    @AfterAll
    static void stop() {
        IDP.stop(0);
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer idp() {
        try {
            var s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/keys", x -> respond(x, 200, new JWKSet(KEY.toPublicJWK()).toString()));
            s.createContext("/token", x -> {
                var form = parse(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                var grant = GRANTS.get(form.get("code"));
                if (grant == null) {
                    respond(x, 400, "{\"error\":\"invalid_grant\"}");
                    return;
                }
                // PKCE: the verifier sent now must hash to the challenge sent with the authorization request
                VERIFIERS.put(form.get("code"), form.getOrDefault("code_verifier", ""));
                if (!grant.codeChallenge().equals(s256(form.getOrDefault("code_verifier", "")))) {
                    respond(x, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"PKCE\"}");
                    return;
                }
                var claims = new JWTClaimsSet.Builder().issuer("https://login.example.test/mock").audience("test-client")
                        .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(600))).claim("nonce", grant.nonce());
                grant.claims().forEach(claims::claim);
                var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), claims.build());
                try {
                    jwt.sign(new RSASSASigner(grant.forged() ? OTHER_KEY : KEY));
                } catch (Exception e) {
                    throw new IOException(e);
                }
                respond(x, 200, "{\"access_token\":\"at-" + UUID.randomUUID() + "\",\"token_type\":\"Bearer\",\"expires_in\":600,\"scope\":\"openid profile email\","
                        + "\"id_token\":\"" + jwt.serialize() + "\"}");
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange x, int status, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.sendResponseHeaders(status, bytes.length);
        try (var out = x.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Map<String, String> parse(String query) {
        var out = new HashMap<String, String>();
        for (var p : query.split("&")) {
            var kv = p.split("=", 2);
            if (kv.length == 2) {
                out.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    private static String s256(String verifier) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The browser's session cookie (Spring Session keeps the session in the database, behind this cookie). */
    static final class Browser {
        jakarta.servlet.http.Cookie session;

        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder with(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b) {
            return session == null ? b : b.cookie(session);
        }

        void keep(org.springframework.test.web.servlet.MvcResult res) {
            var c = res.getResponse().getCookie("SESSION");
            if (c != null) {
                session = c;
            }
        }
    }

    /** Starts sign-in and returns the authorization request's parameters. */
    private Map<String, String> start(Browser session) throws Exception {
        var res = mvc.perform(session.with(get("/oauth2/authorization/entra"))).andExpect(status().is3xxRedirection()).andReturn();
        session.keep(res);
        var location = URI.create(res.getResponse().getRedirectedUrl());
        assertThat(location.getPath()).isEqualTo("/authorize");
        return parse(location.getRawQuery());
    }

    private String callback(Browser session, Map<String, String> auth, Map<String, Object> claims, boolean forged) throws Exception {
        var code = "code-" + UUID.randomUUID();
        GRANTS.put(code, new Grant(auth.get("nonce"), auth.get("code_challenge"), claims, forged));
        var res = mvc.perform(session.with(get("/login/oauth2/code/entra")).param("code", code).param("state", auth.get("state"))).andReturn();
        session.keep(res);
        return res.getResponse().getRedirectedUrl();
    }

    @Test
    void aUserSignsInWithPkceAndIsProvisionedByObjectId() throws Exception {
        var oid = UUID.randomUUID();
        var session = new Browser();
        var auth = start(session);
        assertThat(auth).containsEntry("response_type", "code").containsEntry("client_id", "test-client").containsEntry("code_challenge_method", "S256");
        assertThat(auth.get("scope")).contains("openid");
        assertThat(auth).containsKeys("state", "nonce", "code_challenge");

        var target = callback(session, auth, Map.of("sub", oid.toString(), "oid", oid.toString(), "name", "Signed In Tester", "preferred_username",
                "tester@example.test", "email", "tester@example.test"), false);
        assertThat(target).isEqualTo("/");
        assertThat(jdbc.sql("SELECT display_name FROM iam.fas_user WHERE entra_oid = :o").param("o", oid.toString()).query(String.class).single())
                .isEqualTo("Signed In Tester");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'SIGN_IN' AND object_id = (SELECT LOWER(CAST(public_id AS NVARCHAR(36))) FROM iam.fas_user WHERE entra_oid = :o)")
                .param("o", oid.toString()).query(Long.class).single()).isPositive();
        mvc.perform(session.with(get("/api/v1/me"))).andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Signed In Tester"));
        // the browser never sees tokens: an HttpOnly session cookie is all it holds
        assertThat(session.session.isHttpOnly()).isTrue();
    }

    @Test
    void aForgedIdTokenIsRefused() throws Exception {
        var oid = UUID.randomUUID();
        var session = new Browser();
        var target = callback(session, start(session), Map.of("sub", oid.toString(), "oid", oid.toString(), "name", "Forger"), true);
        assertThat(target).contains("error");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM iam.fas_user WHERE entra_oid = :o").param("o", oid.toString()).query(Long.class).single()).isZero();
        mvc.perform(session.with(get("/api/v1/me"))).andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenWithoutAnObjectIdIsRefused() throws Exception {
        var session = new Browser();
        var auth = start(session);
        var code = "code-" + UUID.randomUUID();
        GRANTS.put(code, new Grant(auth.get("nonce"), auth.get("code_challenge"), Map.of("sub", "no-oid-subject", "name", "No Oid"), false));
        var res = mvc.perform(session.with(get("/login/oauth2/code/entra")).param("code", code).param("state", auth.get("state"))).andReturn();
        session.keep(res);
        var target = res.getResponse().getRedirectedUrl();
        assertThat(target).contains("error"); // the object ID is the principal name: without it there is no sign-in
        mvc.perform(session.with(get("/api/v1/me"))).andExpect(status().isUnauthorized());
    }

    @Test
    void theStateMustMatch() throws Exception {
        var session = new Browser();
        var auth = start(session);
        auth.put("state", "not-the-state");
        var oid = UUID.randomUUID();
        var target = callback(session, auth, Map.of("sub", oid.toString(), "oid", oid.toString()), false);
        assertThat(target).contains("error");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM iam.fas_user WHERE entra_oid = :o").param("o", oid.toString()).query(Long.class).single()).isZero();
    }
}
