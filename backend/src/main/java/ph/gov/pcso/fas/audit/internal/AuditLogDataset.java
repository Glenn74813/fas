package ph.gov.pcso.fas.audit.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/** One event of the audit trail: who did what, when, from where, and its outcome, for the ad hoc report builder and COA's computer-assisted audit (data extraction). */
@Component
class AuditLogDataset implements AdHocDataset {

    @Override
    public String code() {
        return "AUDIT_LOG";
    }

    @Override
    public String name() {
        return "Audit log";
    }

    @Override
    public String description() {
        return "One event of the audit trail: who did what, when, from where, and its outcome.";
    }

    @Override
    public String readPermission() {
        return "aud:audit:read";
    }

    @Override
    public String from() {
        return """
                aud.audit_event e""";
    }

    @Override
    public String where() {
        return "1 = 1";
    }

    @Override
    public String periodField() {
        return "occurredOn";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.date("occurredOn", "Date", "CAST(e.occurred_at AS DATE)"),
                Field.text("occurredAt", "When (UTC)", "CONVERT(NVARCHAR(23), e.occurred_at, 121)"),
                Field.text("actor", "User", "e.actor_name"),
                Field.text("clientIp", "IP address", "e.client_ip"),
                Field.text("module", "Module", "e.module"),
                Field.text("action", "Action", "e.action"),
                Field.text("objectType", "Object", "e.object_type"),
                Field.text("objectId", "Object ID", "e.object_id"),
                Field.text("transactionRef", "Transaction", "e.transaction_ref"),
                Field.text("outcome", "Outcome", "e.outcome"),
                Field.text("severity", "Severity", "e.severity"),
                Field.text("reason", "Reason", "e.reason"));
    }

    @Override
    public List<String> defaultFields() {
        return List.of("occurredAt", "actor", "module", "action", "objectId", "outcome");
    }
}
