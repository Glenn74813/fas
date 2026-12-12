package ph.gov.pcso.fas.shared.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import ph.gov.pcso.fas.shared.context.RequestContext;

/**
 * Maps every failure to RFC 9457 Problem Details (TOR 27.3.14 cites RFC 7807, which RFC 9457 obsoletes with a
 * compatible format). Responses carry a stable {@code code}, optional {@code violations} and the
 * {@code correlationId}; stack traces go to the error log only (TOR 27.4.4), never to clients. The code is also left on
 * the request as {@link #ERROR_CODE_ATTRIBUTE} for the transaction log.
 */
@RestControllerAdvice
public class ProblemDetailsAdvice extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAdvice.class);
    static final String TYPE_BASE = "urn:pcso:fas:problem:";
    public static final String ERROR_CODE_ATTRIBUTE = "fas.errorCode";

    private final ObjectProvider<ErrorRecorder> errors;
    private final ObjectProvider<MessageWording> wordings;

    public ProblemDetailsAdvice(ObjectProvider<ErrorRecorder> errors, ObjectProvider<MessageWording> wordings) {
        this.errors = errors;
        this.wordings = wordings;
    }

    @ExceptionHandler(DomainException.class)
    ProblemDetail domain(DomainException ex) {
        var violations = ex.violations().stream()
                .map(v -> new DomainException.Violation(v.field(), v.code(), reword(v.message()))).toList();
        return problem(ex.status(), ex.code(), reword(ex.getMessage()), violations);
    }

    private static final java.util.regex.Pattern CLARIFICATION = java.util.regex.Pattern.compile("\\s*\\(CL-\\d+\\)|\\bCL-\\d+\\b");
    private static final java.util.regex.Pattern STATUS = java.util.regex.Pattern.compile("(?<!“)\\b[A-Z]{2,}(?:_[A-Z]+)+\\b(?!”)"); // quoted codes are meant to be read as codes

    /**
     * The message in the reader's words: each module's wording (settings, permissions), then internal clarification
     * numbers dropped and status codes such as HARD_CLOSED written as "hard closed". A wording that fails is skipped.
     */
    String reword(String message) {
        if (message == null) {
            return null;
        }
        var out = message;
        for (var w : wordings.orderedStream().toList()) {
            try {
                out = w.reword(out);
            } catch (RuntimeException e) {
                log.debug("Message wording failed", e);
            }
        }
        out = CLARIFICATION.matcher(out).replaceAll("");
        return STATUS.matcher(out).replaceAll(m -> m.group().toLowerCase(java.util.Locale.ROOT).replace('_', ' '));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail constraint(ConstraintViolationException ex) {
        var violations = ex.getConstraintViolations().stream()
                .map(v -> new DomainException.Violation(v.getPropertyPath().toString(), "INVALID", v.getMessage()))
                .toList();
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed", violations);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail stale(OptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, "STALE_VERSION",
                "The record was changed by someone else. Reload and try again.", List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail denied(AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied", List.of());
    }

    /** An upload that is not one (no multipart body, a missing part): the caller's mistake, not a server error. */
    @ExceptionHandler(org.springframework.web.multipart.MultipartException.class)
    ProblemDetail notAnUpload(org.springframework.web.multipart.MultipartException ex) {
        return problem(HttpStatus.BAD_REQUEST, "REQUEST_REJECTED", "Send the file as a multipart upload", List.of());
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception ex, HandlerMethod handler, HttpServletRequest request) {
        log.error("Unhandled error correlationId={}", RequestContext.current().correlationId(), ex);
        var source = handler == null ? "web" : handler.getBeanType().getSimpleName() + "." + handler.getMethod().getName();
        errors.getIfAvailable(() -> ErrorRecorder.NONE).record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "INTERNAL_ERROR",
                String.valueOf(ex.getMessage()), source, request.getMethod() + " " + request.getRequestURI(),
                "Request answered 500; its transaction was rolled back", ex));
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "An unexpected error occurred. Quote the correlation ID when reporting it.", List.of());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var violations = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> new DomainException.Violation(f.getField(), "INVALID", f.getDefaultMessage()))
                .toList();
        return ResponseEntity.badRequest()
                .body(problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed", violations));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        // Framework errors (bad JSON, unsupported media type, ...) keep Spring's status but use our envelope.
        var pd = problem(statusCode, "REQUEST_REJECTED",
                body instanceof ProblemDetail p && p.getDetail() != null ? p.getDetail() : "Request rejected", List.of());
        return ResponseEntity.status(statusCode).headers(headers).body(pd);
    }

    static ProblemDetail problem(HttpStatusCode status, String code, String detail,
            List<DomainException.Violation> violations) {
        var pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create(TYPE_BASE + code.toLowerCase().replace('_', '-')));
        pd.setTitle(code);
        pd.setProperty("code", code);
        pd.setProperty("correlationId", RequestContext.current().correlationId());
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            attributes.setAttribute(ERROR_CODE_ATTRIBUTE, code, RequestAttributes.SCOPE_REQUEST);
        }
        if (!violations.isEmpty()) {
            pd.setProperty("violations", violations);
        }
        return pd;
    }
}
