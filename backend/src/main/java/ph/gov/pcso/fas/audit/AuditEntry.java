package ph.gov.pcso.fas.audit;

import java.util.Objects;

/**
 * One business audit event (MP §16.3, TOR 27.4.3). Actor, IP, session and correlation ID are taken from the
 * request context by {@link AuditTrail}; callers describe only what happened.
 *
 * <p>{@code before}/{@code after} are snapshots (records or maps) serialized to JSON. Never pass entities with
 * secrets or unneeded personal data; keys that look like secrets are masked regardless.
 */
public record AuditEntry(
        String module,
        String submodule,
        String action,
        String objectType,
        String objectId,
        Outcome outcome,
        Severity severity,
        String reason,
        String transactionRef,
        Object before,
        Object after,
        boolean alert) {

    public enum Outcome { SUCCESS, DENIED, FAILED }

    public enum Severity { INFO, LOW, MEDIUM, HIGH, CRITICAL }

    public AuditEntry {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(severity, "severity");
    }

    public static Builder of(String module, String submodule, String action) {
        return new Builder(module, submodule, action);
    }

    public static final class Builder {
        private final String module;
        private final String submodule;
        private final String action;
        private String objectType;
        private String objectId;
        private Outcome outcome = Outcome.SUCCESS;
        private Severity severity = Severity.INFO;
        private String reason;
        private String transactionRef;
        private Object before;
        private Object after;
        private boolean alert;

        private Builder(String module, String submodule, String action) {
            this.module = module;
            this.submodule = submodule;
            this.action = action;
        }

        public Builder object(String type, Object id) {
            this.objectType = type;
            this.objectId = id == null ? null : id.toString();
            return this;
        }

        public Builder outcome(Outcome outcome) {
            this.outcome = outcome;
            return this;
        }

        public Builder severity(Severity severity) {
            this.severity = severity;
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        public Builder transactionRef(String ref) {
            this.transactionRef = ref;
            return this;
        }

        public Builder before(Object before) {
            this.before = before;
            return this;
        }

        public Builder after(Object after) {
            this.after = after;
            return this;
        }

        public Builder alert() {
            this.alert = true;
            return this;
        }

        public AuditEntry build() {
            return new AuditEntry(module, submodule, action, objectType, objectId, outcome, severity, reason,
                    transactionRef, before, after, alert);
        }
    }
}
