package ph.gov.pcso.fas.identity.internal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * OAuth 2.0 client credentials for system clients (TOR 27.3.3) through HTTP. A key pair made for this test stands in
 * for Entra ID's signing keys; the issuer and audience are synthetic. Only an app-only token, for the FAS API, signed
 * by the issuer, unexpired, whose oid is a registered system client, is accepted.
 */
@AutoConfigureMockMvc
@Import(ClientTokensIT.TestIssuer.class)
@Tag("TOR-27.3.3")
class ClientTokensIT extends SqlServerIntegrationTest {

    static final String ISSUER = "https://issuer.test.invalid/v2.0";
    static final String AUDIENCE = "api://fas-test";
    static final KeyPair KEYS = keys();
    static final KeyPair OTHER = keys();

    static KeyPair keys() {
        try {
            var g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration
    static class TestIssuer {
        @Bean
        ClientTokenService.Decoder testIssuerDecoder() {
            var d = NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
            d.setJwtValidator(ClientTokenService.validator(ISSUER, AUDIENCE));
            return d::decode;
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext ctx;
    @Autowired
    ApiKeyService clients;

    static String token(KeyPair signer, UUID oid, String audience, Instant expires, boolean delegated) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).audience(List.of(audience)).subject(oid.toString()).claim("oid", oid.toString())
                .claim("idtyp", delegated ? "user" : "app").issueTime(Date.from(Instant.now().minusSeconds(60))).expirationTime(Date.from(expires));
        if (delegated) {
            claims.claim("scp", "user_impersonation");
        }
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
        jwt.sign(new RSASSASigner(signer.getPrivate()));
        return jwt.serialize();
    }

    @Test
    void anAppTokenOfARegisteredClientIsAcceptedAndOthersAreNot() throws Exception {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("Security Admin");
        fx.activeGrant(admin, "SECURITY_ADMIN");
        var sp = UUID.randomUUID(); // the client's Entra service principal (synthetic)
        var c = Actors.as(admin, () -> clients.register("Synthetic HRIS link " + System.nanoTime() % 100000, sp));
        var later = Instant.now().plusSeconds(600);

        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token(KEYS, sp, AUDIENCE, later, false))).andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value(c.name()));
        // a person's delegated token, another audience, an expired token, another signer, an unknown client
        for (var bad : List.of(token(KEYS, sp, AUDIENCE, later, true), token(KEYS, sp, "api://other", later, false),
                token(KEYS, sp, AUDIENCE, Instant.now().minusSeconds(600), false), token(OTHER, sp, AUDIENCE, later, false),
                token(KEYS, UUID.randomUUID(), AUDIENCE, later, false), "not-a-token")) {
            mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + bad)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("API_KEY_INVALID"));
        }
    }
}
