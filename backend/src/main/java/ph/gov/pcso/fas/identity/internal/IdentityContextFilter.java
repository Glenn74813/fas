package ph.gov.pcso.fas.identity.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.filter.OncePerRequestFilter;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.security.SecurityEvents;

/**
 * After authentication, binds the FAS user to the request context so authorization and audit know the actor.
 * A user disabled in FAS is refused even if their Entra session is still valid.
 *
 * <p>Registered inside the Spring Security chain by {@link SecurityConfig}, not as a standalone servlet filter.
 */
class IdentityContextFilter extends OncePerRequestFilter {

    private final UserService users;
    private final SecurityEvents monitor;

    IdentityContextFilter(UserService users, SecurityEvents monitor) {
        this.users = users;
        this.monitor = monitor;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof OidcUser oidc) {
            var oid = parseOid(oidc.getClaimAsString(SecurityConfig.OID_CLAIM));
            var user = oid == null ? null : users.byOid(oid).orElse(null);
            // a service account only ever calls with its API keys (ApiKeyFilter), never through a sign-in
            if (user == null || !user.isActive() || user.isService()) {
                SecurityContextHolder.clearContext();
                var session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                monitor.signal(SecurityEvents.Kind.INACTIVE_USER, user == null ? "Unknown user" : "Disabled user #" + user.getId());
                response.sendError(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            RequestContext.set(RequestContext.current().withActor(user.getId(), oid, user.getDisplayName()));
        }
        chain.doFilter(request, response);
    }

    private static UUID parseOid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
