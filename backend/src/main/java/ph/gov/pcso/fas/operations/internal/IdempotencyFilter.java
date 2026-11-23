package ph.gov.pcso.fas.operations.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ProblemDetailsAdvice;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Retry-safe state-changing calls (MP 17-04). When a POST, PUT or PATCH under {@code /api/} carries an
 * {@value #HEADER} header, the first call for that user and key is run and, if it succeeds, its response is kept; a
 * retry with the same method, path and body gets that response again (marked {@code Idempotency-Replayed: true})
 * without running anything. Reusing the key for a different request is refused (422), and a retry while the first is
 * still running waits for nothing (409). Failed calls keep nothing, so they can be retried. Keys last a day
 * ({@link IdempotencyPurgeJob}). Calls without the header behave as before; the documents themselves stay idempotent on
 * their own keys (postings, budget movements, outbox).
 */
class IdempotencyFilter extends OncePerRequestFilter {

    static final String HEADER = "Idempotency-Key";
    private static final Set<String> METHODS = Set.of("POST", "PUT", "PATCH");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{1,100}");
    private static final int MAX_STORED = 1_048_576;

    private final JdbcClient jdbc;
    private final BusinessClock clock;
    private final ObjectMapper json;

    IdempotencyFilter(JdbcClient jdbc, BusinessClock clock, ObjectMapper json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        var type = request.getContentType();
        return !METHODS.contains(request.getMethod()) || request.getHeader(HEADER) == null
                || !request.getRequestURI().startsWith(request.getContextPath() + "/api/")
                || (type != null && type.toLowerCase().startsWith("multipart/")); // uploads: the import pipeline refuses duplicate files itself
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        var key = request.getHeader(HEADER).trim();
        var user = RequestContext.current().actorUserId();
        if (user == null) { // not signed in: security answers
            chain.doFilter(request, response);
            return;
        }
        if (!KEY.matcher(key).matches()) {
            problem(request, response, 400, "IDEMPOTENCY_KEY_INVALID", "An Idempotency-Key has 1 to 100 letters, digits or . _ : -");
            return;
        }
        var body = request.getInputStream().readAllBytes();
        var path = request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
        var hash = sha256(request.getMethod() + " " + path + "\n", body);
        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        try {
            jdbc.sql("""
                    INSERT INTO ops.idempotency_key (user_id, idem_key, request_hash, method, path, status, created_at)
                    VALUES (:u, :k, :h, :m, :p, 'IN_PROGRESS', :at)""")
                    .param("u", user).param("k", key).param("h", hash).param("m", request.getMethod())
                    .param("p", path.length() > 400 ? path.substring(0, 400) : path).param("at", now).update();
        } catch (DuplicateKeyException e) {
            replay(request, response, user, key, hash);
            return;
        }
        var wrapped = new ContentCachingResponseWrapper(response);
        var ok = false;
        try {
            chain.doFilter(new CachedBodyRequest(request, body), wrapped);
            var status = wrapped.getStatus();
            var out = wrapped.getContentAsByteArray();
            if (status >= 200 && status < 300 && out.length <= MAX_STORED) {
                jdbc.sql("""
                        UPDATE ops.idempotency_key SET status = 'DONE', response_code = :c, content_type = :t, response_body = :b, completed_at = :at
                        WHERE user_id = :u AND idem_key = :k""")
                        .param("c", status).param("t", wrapped.getContentType()).param("b", out)
                        .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("u", user).param("k", key).update();
                ok = true;
            }
        } finally {
            if (!ok) {
                jdbc.sql("DELETE FROM ops.idempotency_key WHERE user_id = :u AND idem_key = :k").param("u", user).param("k", key).update();
            }
            wrapped.copyBodyToResponse();
        }
    }

    private void replay(HttpServletRequest request, HttpServletResponse response, long user, String key, byte[] hash) throws IOException {
        var row = jdbc.sql("SELECT request_hash, status, response_code, content_type, response_body FROM ops.idempotency_key WHERE user_id = :u AND idem_key = :k")
                .param("u", user).param("k", key).query((rs, n) -> new Object[] {rs.getBytes(1), rs.getString(2), rs.getObject(3), rs.getString(4), rs.getBytes(5)})
                .optional();
        if (row.isEmpty()) { // the first call failed and was cleared meanwhile: ask for a retry
            problem(request, response, 409, "REQUEST_IN_PROGRESS", "The first request with this Idempotency-Key did not finish; send it again");
            return;
        }
        var r = row.get();
        if (!Arrays.equals((byte[]) r[0], hash)) {
            problem(request, response, 422, "IDEMPOTENCY_KEY_REUSED", "This Idempotency-Key was used for a different request; use a new key");
            return;
        }
        if (!"DONE".equals(r[1])) {
            problem(request, response, 409, "REQUEST_IN_PROGRESS", "The first request with this Idempotency-Key is still being processed");
            return;
        }
        response.setStatus(((Number) r[2]).intValue());
        if (r[3] != null) {
            response.setContentType((String) r[3]);
        }
        response.setHeader("Idempotency-Replayed", "true");
        if (r[4] != null) {
            response.getOutputStream().write((byte[]) r[4]);
        }
    }

    private void problem(HttpServletRequest request, HttpServletResponse response, int status, String code, String detail) throws IOException {
        var body = new LinkedHashMap<String, Object>();
        body.put("type", "urn:pcso:fas:problem:" + code.toLowerCase().replace('_', '-'));
        body.put("title", code);
        body.put("status", status);
        body.put("detail", detail);
        body.put("code", code);
        body.put("correlationId", RequestContext.current().correlationId());
        request.setAttribute(ProblemDetailsAdvice.ERROR_CODE_ATTRIBUTE, code);
        response.setStatus(status);
        response.setContentType("application/problem+json");
        json.writeValue(response.getOutputStream(), body);
    }

    private static byte[] sha256(String head, byte[] body) {
        try {
            var d = MessageDigest.getInstance("SHA-256");
            d.update(head.getBytes(StandardCharsets.UTF_8));
            d.update(body);
            return d.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The request with its body already read, so it can be read again downstream. */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            var in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
