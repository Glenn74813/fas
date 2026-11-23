package ph.gov.pcso.fas.shared.error;

import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * Base for business failures that map to an RFC 9457 Problem Details response.
 *
 * <p>{@code code} is a stable, machine-readable identifier (e.g. {@code SOD_SELF_APPROVAL}) that clients and
 * tests rely on; {@code violations} carries per-field or per-line reasons (TOR 4.4: reasons for validation failure).
 */
public abstract class DomainException extends RuntimeException {

    private final String code;
    private final HttpStatus status;
    private final List<Violation> violations;

    protected DomainException(HttpStatus status, String code, String message, List<Violation> violations) {
        super(message);
        this.status = status;
        this.code = code;
        this.violations = violations == null ? List.of() : List.copyOf(violations);
    }

    public String code() {
        return code;
    }

    public HttpStatus status() {
        return status;
    }

    public List<Violation> violations() {
        return violations;
    }

    /** One reason a request was rejected. {@code field} is a property path or line reference; may be null. */
    public record Violation(String field, String code, String message) {
    }
}
