package ph.gov.pcso.fas.identity.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.servletapi.SecurityContextHolderAwareRequestFilter;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import ph.gov.pcso.fas.shared.security.SecurityEvents;

/**
 * Authentication by Microsoft Entra ID (OIDC authorization code + PKCE, tested end to end in EntraSignInIT), with this backend acting as the
 * browser's BFF: tokens stay server-side and the browser holds only an HttpOnly session cookie (C §4).
 * There is deliberately no password login or development bypass (MP §3.4).
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class SecurityConfig {

    /** Entra ID object ID claim: the immutable user key. Also configured as the principal name. */
    static final String OID_CLAIM = "oid";

    static final String CSP = String.join("; ",
            "default-src 'self'",
            "script-src 'self'",
            // MUI injects component styles at runtime; scripts remain strictly same-origin.
            "style-src 'self' 'unsafe-inline'",
            "img-src 'self' data:",
            "font-src 'self'",
            "connect-src 'self'",
            "object-src 'none'",
            "base-uri 'self'",
            "frame-ancestors 'none'",
            "form-action 'self' https://login.microsoftonline.com");

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, UserService users, ApiKeyService apiKeys, ClientTokenService clientTokens,
            ClientRegistrationRepository registrations, ObjectProvider<SecurityEvents> securityEvents, SessionLimiter sessionLimiter) throws Exception {
        SecurityEvents monitor = (kind, subject) -> securityEvents.getIfAvailable(() -> SecurityEvents.NONE).signal(kind, subject);
        var logoutSuccess = new JsonLogoutSuccessHandler(registrations);
        logoutSuccess.setPostLogoutRedirectUri("{baseUrl}/");

        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/", "/index.html", "/assets/**", "/favicon.svg").permitAll()
                .requestMatchers("/login/**", "/oauth2/**", "/error").permitAll()
                // payment gateways notify without a session; the gateway's signature is checked by billing (MP 14-02)
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/payments/callbacks/*").permitAll()
                // the SMS gateway reports delivery without a session; its shared token is checked by notifications (TOR 8.1)
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/notifications/sms/delivery-reports").permitAll()
                // a buyer opens an e-invoice by its private link, without an account (RMC 98-2026: online viewing); the link is the key
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/e-invoice/*", "/e-invoice/*/data.json").permitAll()
                // a supplier opens its confirmation letter by its private link and replies, without an account (TOR 14.3); the link is the key
                .requestMatchers("/supplier-confirmation/*").permitAll()
                .anyRequest().authenticated())
            .oauth2Login(login -> login
                .loginPage("/oauth2/authorization/entra")
                // PKCE even though the client is confidential (OAuth 2.0 Security BCP): Spring adds it only for public clients
                .authorizationEndpoint(a -> a.authorizationRequestResolver(pkce(registrations)))
                .userInfoEndpoint(u -> u.oidcUserService(requireObjectId()))
                .successHandler(new SignInRecorder(users, sessionLimiter))
                .failureHandler(new SignInFailureRecorder(monitor)))
            .logout(logout -> logout
                .logoutUrl("/api/v1/auth/logout")
                .logoutSuccessHandler(logoutSuccess))
            .exceptionHandling(ex -> ex
                // API clients get 401 instead of a redirect to the identity provider.
                .defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        new AntPathRequestMatcher("/api/**")))
            .csrf(csrf -> csrf
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                // calls authenticated by an API key carry no session to forge (ApiKeyFilter)
                .ignoringRequestMatchers(r -> r.getAttribute(ApiKeyFilter.AUTHENTICATED) != null)
                .ignoringRequestMatchers(new AntPathRequestMatcher("/api/v1/payments/callbacks/*", "POST"))
                .ignoringRequestMatchers(new AntPathRequestMatcher("/api/v1/notifications/sms/delivery-reports", "POST"))
                .ignoringRequestMatchers(new AntPathRequestMatcher("/supplier-confirmation/*", "POST")))
            .addFilterBefore(new ApiKeyFilter(apiKeys, clientTokens, monitor), org.springframework.security.web.csrf.CsrfFilter.class)
            .addFilterAfter(new CsrfCookieFilter(), SecurityContextHolderAwareRequestFilter.class)
            .addFilterAfter(new IdentityContextFilter(users, monitor), SecurityContextHolderAwareRequestFilter.class)
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(CSP))
                .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .frameOptions(f -> f.deny()));
        return http.build();
    }

    /** An ID token without the object ID (our principal name) is a failed sign-in, not a server error. */
    static org.springframework.security.oauth2.client.userinfo.OAuth2UserService<org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest, OidcUser>
            requireObjectId() {
        var delegate = new org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService();
        return request -> {
            if (!StringUtils.hasText(request.getIdToken().getClaimAsString(OID_CLAIM))) {
                throw new org.springframework.security.oauth2.core.OAuth2AuthenticationException(new org.springframework.security.oauth2.core.OAuth2Error(
                        "invalid_id_token", "The identity provider did not supply an object ID", null));
            }
            return delegate.loadUser(request);
        };
    }

    static org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver pkce(ClientRegistrationRepository registrations) {
        var resolver = new org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver(registrations,
                org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
        resolver.setAuthorizationRequestCustomizer(org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers.withPkce());
        return resolver;
    }

    /**
     * Ends the FAS session, then tells the SPA where to send the browser to end the Entra ID session too. A JSON
     * answer (instead of a redirect) lets the SPA call logout with fetch and the CSRF header.
     */
    static final class JsonLogoutSuccessHandler extends OidcClientInitiatedLogoutSuccessHandler {
        private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

        JsonLogoutSuccessHandler(ClientRegistrationRepository registrations) {
            super(registrations);
        }

        @Override
        public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response,
                Authentication authentication) throws IOException {
            var target = determineTargetUrl(request, response, authentication);
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType("application/json");
            JSON.writeValue(response.getWriter(), java.util.Map.of("redirectUrl", target));
        }
    }

    /** Provisions/refreshes the FAS user record and audits the sign-in, then continues to the saved request. */
    static final class SignInRecorder extends SavedRequestAwareAuthenticationSuccessHandler {
        private final UserService users;
        private final SessionLimiter limiter;

        SignInRecorder(UserService users, SessionLimiter limiter) {
            this.users = users;
            this.limiter = limiter;
            setDefaultTargetUrl("/");
        }

        @Override
        public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                Authentication authentication) throws ServletException, IOException {
            if (authentication.getPrincipal() instanceof OidcUser oidc) {
                var oid = oidc.getClaimAsString(OID_CLAIM);
                if (oid == null) {
                    response.sendError(HttpServletResponse.SC_FORBIDDEN, "Identity provider did not supply an object ID");
                    return;
                }
                users.recordSignIn(UUID.fromString(oid), oidc.getPreferredUsername(), oidc.getFullName(), oidc.getEmail());
                limiter.endOtherSessions(authentication.getName(), request.getSession().getId());
            }
            super.onAuthenticationSuccess(request, response, authentication);
        }
    }

    /**
     * A refused sign-in (forged or expired token, state mismatch, no object ID, ...) is signalled to security monitoring
     * with the OAuth error code only, then handled as before: back to the sign-in page with {@code ?error}.
     */
    static final class SignInFailureRecorder extends SimpleUrlAuthenticationFailureHandler {
        private final SecurityEvents monitor;

        SignInFailureRecorder(SecurityEvents monitor) {
            super("/oauth2/authorization/entra?error");
            this.monitor = monitor;
        }

        @Override
        public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
                throws IOException, ServletException {
            var code = exception instanceof org.springframework.security.oauth2.core.OAuth2AuthenticationException o ? o.getError().getErrorCode()
                    : exception.getClass().getSimpleName();
            monitor.signal(SecurityEvents.Kind.SIGN_IN_FAILED, "Sign-in refused: " + code);
            super.onAuthenticationFailure(request, response, exception);
        }
    }

    /**
     * CSRF for a same-origin SPA (Spring Security reference, "Single-Page Applications"): the token is readable from
     * the XSRF-TOKEN cookie and sent back in the X-XSRF-TOKEN header; rendered tokens use BREACH protection.
     */
    static final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {
        private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
        private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
            xor.handle(request, response, csrfToken);
            csrfToken.get();
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
            var header = request.getHeader(csrfToken.getHeaderName());
            return (StringUtils.hasText(header) ? plain : xor).resolveCsrfTokenValue(request, csrfToken);
        }
    }

    /** Forces the deferred CSRF token to load so the cookie is set on the first response. */
    static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (token != null) {
                token.getToken();
            }
            chain.doFilter(request, response);
        }
    }
}
