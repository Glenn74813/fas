package ph.gov.pcso.fas.operations.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ProblemDetailsAdvice;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The transaction log (TOR 27.4.5): one row per state-changing API call (POST, PUT, PATCH, DELETE under
 * {@code /api/}), with the correlation ID as transaction ID, the user and address, the route and its identifiers, the
 * handler, the outcome and error code, the duration and the request and response sizes. Bodies are never kept: what
 * changed is in the audit log under the same correlation ID. Runs after Spring Security, so the user is known.
 */
class TransactionLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TransactionLogFilter.class);
    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final JdbcClient jdbc;
    private final BusinessClock clock;

    TransactionLogFilter(JdbcClient jdbc, BusinessClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !MUTATING.contains(request.getMethod()) || !request.getRequestURI().startsWith(request.getContextPath() + "/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var started = clock.now();
        var nanos = System.nanoTime();
        var counting = new CountingResponse(response);
        try {
            chain.doFilter(request, counting);
        } finally {
            var status = counting.getStatus();
            try {
                write(request, status, counting.bytes(), LocalDateTime.ofInstant(started, ZoneOffset.UTC), (System.nanoTime() - nanos) / 1_000_000);
            } catch (RuntimeException e) {
                log.error("Transaction log write failed for {} {}", request.getMethod(), request.getRequestURI(), e);
            }
        }
    }

    private void write(HttpServletRequest request, int status, long responseBytes, LocalDateTime started, long millis) {
        var ctx = RequestContext.current();
        String operation = null;
        if (request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod h) {
            operation = h.getBeanType().getSimpleName() + "." + h.getMethod().getName();
        }
        var pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String affected = null;
        if (pattern != null) {
            affected = pattern.toString();
            if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> vars && !vars.isEmpty()) {
                affected += " " + new TreeMap<>(vars);
            }
        }
        var code = request.getAttribute(ProblemDetailsAdvice.ERROR_CODE_ATTRIBUTE);
        jdbc.sql("""
                INSERT INTO ops.transaction_log (transaction_id, started_at, user_id, user_name, client_ip, user_agent, session_ref, method, path,
                    operation, affected_data, http_status, status, error_code, duration_ms, request_bytes, response_bytes)
                VALUES (:tx, :at, :uid, :uname, :ip, :ua, :sess, :method, :path, :op, :affected, :http, :status, :code, :ms, :reqb, :resb)
                """).param("tx", ctx.correlationId() == null ? "none" : ctx.correlationId()).param("at", started).param("uid", ctx.actorUserId())
                .param("uname", ErrorLog.cut(ctx.actorName(), 200)).param("ip", ctx.clientIp()).param("ua", ctx.userAgent()).param("sess", ctx.sessionRef())
                .param("method", request.getMethod()).param("path", ErrorLog.cut(request.getRequestURI(), 500)).param("op", ErrorLog.cut(operation, 200))
                .param("affected", ErrorLog.cut(affected, 500)).param("http", status)
                .param("status", status >= 500 ? "FAILED" : status >= 400 ? "REJECTED" : "SUCCESS")
                .param("code", code == null ? (status >= 400 ? "HTTP_" + status : null) : ErrorLog.cut(code.toString(), 60))
                .param("ms", (int) Math.min(Integer.MAX_VALUE, millis)).param("reqb", Math.max(0, request.getContentLengthLong()))
                .param("resb", responseBytes).update();
    }

    /** Counts the bytes written to the response, through the stream or the writer, without buffering them. */
    static final class CountingResponse extends HttpServletResponseWrapper {
        private long count;
        private ServletOutputStream stream;
        private PrintWriter writer;

        CountingResponse(HttpServletResponse response) {
            super(response);
        }

        long bytes() {
            if (writer != null) {
                writer.flush();
            }
            return count;
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (stream == null) {
                var delegate = super.getOutputStream();
                stream = new ServletOutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        delegate.write(b);
                        count++;
                    }

                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        delegate.write(b, off, len);
                        count += len;
                    }

                    @Override
                    public void flush() throws IOException {
                        delegate.flush();
                    }

                    @Override
                    public void close() throws IOException {
                        delegate.close();
                    }

                    @Override
                    public boolean isReady() {
                        return delegate.isReady();
                    }

                    @Override
                    public void setWriteListener(WriteListener listener) {
                        delegate.setWriteListener(listener);
                    }
                };
            }
            return stream;
        }

        @Override
        public PrintWriter getWriter() throws IOException {
            if (writer == null) {
                writer = new PrintWriter(new OutputStreamWriter(getOutputStream(), getCharacterEncoding()));
            }
            return writer;
        }

        @Override
        public void flushBuffer() throws IOException {
            if (writer != null) {
                writer.flush();
            }
            super.flushBuffer();
        }
    }
}
