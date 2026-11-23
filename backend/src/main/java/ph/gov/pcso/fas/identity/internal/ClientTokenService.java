package ph.gov.pcso.fas.identity.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * OAuth 2.0 for system clients (TOR 27.3.3): a registered system client may call the API with an access token Entra ID
 * issues to it by the client credentials grant, instead of an API key. The token must be signed by the tenant, issued
 * for the FAS API ({@code fas.security.api.audience}, its Application ID URI), unexpired, and app-only (no user in it,
 * so no {@code scp} claim); its {@code oid} is the client's service principal, registered as a system client. People
 * keep signing in through the browser; their tokens are not accepted here. Off until the audience is configured.
 */
@Service
class ClientTokenService {

    /** Decodes and validates a token; null when client tokens are not configured. */
    interface Decoder {
        Jwt decode(String token);
    }

    private final FasUserRepository users;
    private final Decoder decoder;

    ClientTokenService(FasUserRepository users, org.springframework.beans.factory.ObjectProvider<Decoder> decoder,
            @Value("${fas.security.api.audience:}") String audience, @Value("${fas.security.api.issuer:}") String issuer) {
        this.users = users;
        this.decoder = decoder.getIfAvailable(() -> audience.isBlank() || issuer.isBlank() ? null : entra(issuer, audience));
    }

    boolean enabled() {
        return decoder != null;
    }

    /** The system client a valid app-only token stands for. */
    @Transactional(readOnly = true)
    public Optional<ApiKeyService.Caller> authenticate(String token) {
        if (decoder == null || token == null || token.length() > 8192) {
            return Optional.empty();
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(token);
        } catch (JwtException e) {
            return Optional.empty();
        }
        if (jwt.hasClaim("scp")) {
            return Optional.empty(); // a delegated (user) token: people use their browser session
        }
        UUID oid;
        try {
            oid = UUID.fromString(jwt.getClaimAsString(SecurityConfig.OID_CLAIM));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        return users.findByEntraOid(oid).filter(u -> u.isService() && u.isActive()).map(u -> new ApiKeyService.Caller(u.getId(), u.getDisplayName(), null));
    }

    /** Entra's signing keys from the tenant's metadata; issuer, expiry and audience are checked. */
    private static Decoder entra(String issuer, String audience) {
        var holder = new java.util.concurrent.atomic.AtomicReference<JwtDecoder>();
        return token -> {
            var d = holder.updateAndGet(existing -> existing != null ? existing : build(issuer, audience));
            return d.decode(token);
        };
    }

    static JwtDecoder build(String issuer, String audience) {
        var d = NimbusJwtDecoder.withIssuerLocation(issuer).build();
        d.setJwtValidator(validator(issuer, audience));
        return d;
    }

    static OAuth2TokenValidator<Jwt> validator(String issuer, String audience) {
        OAuth2TokenValidator<Jwt> aud = jwt -> jwt.getAudience() != null && jwt.getAudience().contains(audience) ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "The token is not for the FAS API", null));
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), aud);
    }
}
