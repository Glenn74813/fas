package ph.gov.pcso.fas.shared.error;

import java.util.List;
import org.springframework.http.HttpStatus;

/** Concrete domain exceptions. Kept together so the full set of failure kinds is visible in one place. */
public final class Errors {

    private Errors() {
    }

    /** 404: the referenced resource does not exist or is outside the caller's scope (never reveal which). */
    public static final class NotFound extends DomainException {
        public NotFound(String what) {
            super(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " not found", List.of());
        }
    }

    /**
     * 403: authenticated but not permitted. The message says in words what is missing, never a permission code or the
     * missing permission's data scope: "You are not allowed to approve journal entries.", or, for a party rather than a
     * permission ("preparer of this budget proposal"), "Only the preparer of this budget proposal may do this."
     */
    public static final class Forbidden extends DomainException {
        public Forbidden(String permissionOrParty) {
            this(permissionOrParty, null);
        }

        /** {@code description}: the permission's description from the catalogue, when the caller has it. */
        public Forbidden(String permissionOrParty, String description) {
            super(HttpStatus.FORBIDDEN, "FORBIDDEN", message(permissionOrParty, description), List.of());
        }

        static String message(String what, String description) {
            if (what == null || what.isBlank()) {
                return "You are not allowed to do this.";
            }
            if (what.matches("[a-z_]+(:[a-z_]+)+")) {
                return description == null || description.isBlank() ? "Your roles do not allow this action."
                        : "Your roles do not allow this: " + Character.toLowerCase(description.charAt(0)) + description.substring(1)
                                + (description.endsWith(".") ? "" : ".");
            }
            if (what.equals("authenticated FAS user")) {
                return "Sign in with an active FAS account to do this.";
            }
            return "Only the " + what + " may do this.";
        }
    }

    /** 422: request is well-formed but breaks a business rule. */
    public static final class RuleViolation extends DomainException {
        public RuleViolation(String code, String message) {
            super(HttpStatus.UNPROCESSABLE_ENTITY, code, message, List.of());
        }

        public RuleViolation(String code, String message, List<Violation> violations) {
            super(HttpStatus.UNPROCESSABLE_ENTITY, code, message, violations);
        }
    }
    
    /** 422 for separation-of-duties breaches (docs/phase0/F-security-model.md §4). */
    public static final class SodViolation extends DomainException {
        public SodViolation(String rule, String message) {
            super(HttpStatus.UNPROCESSABLE_ENTITY, rule, message, List.of());
        }
    }

    /** 409: state conflict, e.g. acting on a document no longer in the expected status, or a stale row version. */
    public static final class Conflict extends DomainException {
        public Conflict(String code, String message) {
            super(HttpStatus.CONFLICT, code, message, List.of());
        }
    }
}
