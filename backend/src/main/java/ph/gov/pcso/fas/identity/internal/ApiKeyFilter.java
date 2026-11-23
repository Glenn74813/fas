package ph.gov.pcso.fas.identity.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.security.SecurityEvents;

/**
 * Authenticates API calls of system clients (TOR 27.3.3): an {@value ApiKeyService#HEADER} header, or an OAuth 2.0
 * {@code Authorization: Bearer} access token issued to the client by Entra ID (client credentials). Such a request is judged by
 * its key alone: any browser session it also carries is ignored, nothing is stored in a session, and a key that is not
 * accepted ends the request with 401. CSRF does not apply to these requests (a browser cannot add the header to a
 * cross-site request without a CORS preflight, which this server never grants).
 */
class ApiKeyFilter extends OncePerRequestFilter {

    static final String AUTHENTICATED = ApiKeyFilter.class.getName() + ".caller";

    private final ApiKeyService keys;
    private final ClientTokenService tokens;
    private final SecurityEvents monitor;

    ApiKeyFilter(ApiKeyService keys, ClientTokenService tokens, SecurityEvents monitor) {
        this.keys = keys;
        this.tokens = tokens;
        this.monitor = monitor;
    }

    /** An API key, or an OAuth 2.0 bearer token of a system client (TOR 27.3.3). */
    static boolean hasKey(HttpServletRequest request) {
        return request.getHeader(ApiKeyService.HEADER) != null || bearer(request) != null;
    }

    private static String bearer(HttpServletRequest request) {
        var h = request.getHeader("Authorization");
        return h != null && h.regionMatches(true, 0, "Bearer ", 0, 7) ? h.substring(7).trim() : null;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !hasKey(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!request.getRequestURI().startsWith(request.getContextPath() + "/api/")) {
            reject(response, "API keys are accepted on the API only");
            return;
        }
        var key = request.getHeader(ApiKeyService.HEADER);
        var caller = (key != null ? keys.authenticate(key.trim()) : tokens.authenticate(bearer(request))).orElse(null);
        if (caller == null) {
            monitor.signal(SecurityEvents.Kind.SIGN_IN_FAILED, key != null ? "API key refused" : "Client token refused");
            reject(response, key != null ? "The API key is not valid" : tokens.enabled() ? "The access token is not valid for a FAS system client"
                    : "Access tokens are not accepted: no API audience is configured");
            return;
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(caller, null, List.of()));
        SecurityContextHolder.setContext(context);
        request.setAttribute(AUTHENTICATED, caller);
        RequestContext.set(RequestContext.current().withActor(caller.userId(), null, caller.name()));
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static void reject(HttpServletResponse response, String detail) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"title\":\"Unauthorized\",\"status\":401,\"code\":\"API_KEY_INVALID\",\"detail\":\"" + detail + "\"}");
    }
}
