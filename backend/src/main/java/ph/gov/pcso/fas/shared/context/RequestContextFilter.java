package ph.gov.pcso.fas.shared.context;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Starts the {@link RequestContext} for each request: correlation ID (accepted from {@code X-Correlation-Id} only
 * if it is a well-formed token, otherwise generated), client IP, user agent and a hashed session reference.
 * Runs before Spring Security so even rejected requests are correlated.
 *
 * <p>The client IP is the socket address. Honouring {@code X-Forwarded-For} is a deployment decision and is
 * configured through {@code server.forward-headers-strategy} behind the approved reverse proxy only.
 */
@Component("fasRequestContextFilter")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestContextFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var incoming = request.getHeader(HEADER);
        var correlationId = incoming != null && SAFE_ID.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();
        var session = request.getSession(false);
        var ctx = RequestContext.forRequest(correlationId, request.getRemoteAddr(),
                truncate(request.getHeader("User-Agent"), 400), session == null ? null : sessionRef(session.getId()));
        RequestContext.set(ctx);
        MDC.put("correlationId", correlationId);
        response.setHeader(HEADER, correlationId);
        try {
            chain.doFilter(request, response);
        } finally {
            RequestContext.clear();
            MDC.remove("correlationId");
        }
    }

    /** Session IDs are bearer secrets; audit stores a one-way reference instead (F §7: no tokens in logs). */
    static String sessionRef(String sessionId) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
