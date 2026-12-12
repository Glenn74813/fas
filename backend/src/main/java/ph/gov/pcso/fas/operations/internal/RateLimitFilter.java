package ph.gov.pcso.fas.operations.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.web.filter.OncePerRequestFilter;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.security.SecurityEvents;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Request rate limiting (MP-16.1-05, MP-17-05): per signed-in user, or per address before sign-in, at most
 * {@code fas.security.rate-limit.per-minute} API requests and {@code mutating-per-minute} state-changing ones in each
 * minute. Over the limit the request is refused with 429 Problem Details and {@code Retry-After}, and the first refusal
 * of the minute is signalled to security monitoring. Counters are per application node; the reverse proxy may add its
 * own limits.
 */
class RateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final BusinessClock clock;
    private final SecurityEvents security;
    private final ObjectMapper json;
    private final int perMinute;
    private final int mutatingPerMinute;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    RateLimitFilter(BusinessClock clock, SecurityEvents security, ObjectMapper json, int perMinute, int mutatingPerMinute) {
        this.clock = clock;
        this.security = security;
        this.json = json;
        this.perMinute = perMinute;
        this.mutatingPerMinute = mutatingPerMinute;
    }

    /** Requests of one client in one minute. */
    static final class Window {
        final long minute;
        int all;
        int mutating;
        boolean signalled;

        Window(long minute) {
            this.minute = minute;
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // the API, and the buyers' e-invoice links: public pages that each cost a database lookup
        var path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/") && !path.startsWith("/e-invoice/") && !path.startsWith("/supplier-confirmation/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var ctx = RequestContext.current();
        var key = ctx.actorUserId() != null ? "u:" + ctx.actorUserId() : "ip:" + ctx.clientIp();
        var epochSecond = clock.now().getEpochSecond();
        var minute = epochSecond / 60;
        var mutating = MUTATING.contains(request.getMethod());
        var refused = new boolean[2];
        windows.compute(key, (k, w) -> {
            var win = w == null || w.minute != minute ? new Window(minute) : w;
            if (win.all >= perMinute || mutating && win.mutating >= mutatingPerMinute) {
                refused[0] = true;
                refused[1] = !win.signalled;
                win.signalled = true;
            } else {
                win.all++;
                if (mutating) {
                    win.mutating++;
                }
            }
            return win;
        });
        if (windows.size() > 50_000) {
            windows.values().removeIf(w -> w.minute < minute);
        }
        if (!refused[0]) {
            chain.doFilter(request, response);
            return;
        }
        if (refused[1]) {
            security.signal(SecurityEvents.Kind.RATE_LIMITED, request.getMethod() + " " + request.getRequestURI());
        }
        var body = new LinkedHashMap<String, Object>();
        body.put("type", "urn:pcso:fas:problem:rate-limited");
        body.put("title", "RATE_LIMITED");
        body.put("status", 429);
        body.put("detail", "Too many requests. Wait a minute and try again.");
        body.put("code", "RATE_LIMITED");
        body.put("correlationId", ctx.correlationId());
        request.setAttribute(ph.gov.pcso.fas.shared.error.ProblemDetailsAdvice.ERROR_CODE_ATTRIBUTE, "RATE_LIMITED");
        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(60 - epochSecond % 60));
        response.setContentType("application/problem+json");
        json.writeValue(response.getOutputStream(), body);
    }

    void reset() {
        windows.clear();
    }
}
