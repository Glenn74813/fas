package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The PFRS valuations, disclosures and statement notes are approved through the workflow engine (TOR 1.17, 1.18): saving
 * one starts its approval (levels, SLA, reminders, escalation, notifications and the approval trail as for any document),
 * and the "Approve" button on their screens acts on the open level as the task list does. When the last level approves,
 * the engine's {@link WorkflowEvents.InstanceCompleted} event completes the approval through the same service method the
 * button calls (posting the journal where there is one), with the final approver as the actor.
 */
@Component
class FrApprovals {

    static final String GRANT = "RPT_GRANT";
    static final String GRANT_INCOME = "RPT_GRANT_INCOME";
    static final String LEAVE = "RPT_LEAVE_ACCRUAL";
    static final String TAX = "RPT_INCOME_TAX";
    static final String DISCLOSURE = "RPT_DISCLOSURE";
    static final String NOTE = "RPT_NOTE";

    /** The document whose last level was just approved, while its service completes the approval. */
    private static final ThreadLocal<String> COMPLETING = new ThreadLocal<>();

    private final WorkflowApi workflow;

    FrApprovals(WorkflowApi workflow) {
        this.workflow = workflow;
    }

    /** Starts the document's approval; a running one (an earlier draft of it) is withdrawn first. */
    void submit(String type, UUID id, String summary, BigDecimal amount, String fundCode, Long orgUnitId) {
        workflow.withdraw(type, id.toString(), "Changed and submitted again");
        workflow.start(new WorkflowApi.StartRequest(type, id.toString(), summary, amount, amount == null ? null : "PHP", fundCode, orgUnitId, Set.of()));
    }

    /** The document was deleted: its approval ends. */
    void withdraw(String type, UUID id, String reason) {
        workflow.withdraw(type, id.toString(), reason);
    }

    /**
     * Called by the approve method after its own checks. Returns true when the method should complete the approval now
     * (the workflow's last level has just approved it); otherwise acts on the open level for the current user and
     * returns false (the method then returns the document as it stands: still pending, or approved by the event).
     */
    boolean proceed(String type, UUID id) {
        if ((type + ":" + id).equals(COMPLETING.get())) {
            return true;
        }
        workflow.decide(type, id.toString(), true, null);
        return false;
    }

    /** Runs {@code completion} as the completion of {@code type}/{@code id}. */
    static void completing(String type, String id, Runnable completion) {
        var before = COMPLETING.get();
        COMPLETING.set(type + ":" + id);
        try {
            completion.run();
        } finally {
            if (before == null) {
                COMPLETING.remove();
            } else {
                COMPLETING.set(before);
            }
        }
    }
}

/** Completes the financial reporting documents' approvals when the engine decides them. */
@Component
class FrApprovalListener {

    private final GovernmentGrantService grants;
    private final LeaveAccrualService leave;
    private final IncomeTaxService tax;
    private final Disclosures disclosures;
    private final StatementNotes notes;
    private final JdbcClient jdbc;
    private final AuditTrail audit;

    FrApprovalListener(@Lazy GovernmentGrantService grants, @Lazy LeaveAccrualService leave, @Lazy IncomeTaxService tax, @Lazy Disclosures disclosures,
            @Lazy StatementNotes notes, JdbcClient jdbc, AuditTrail audit) {
        this.grants = grants;
        this.leave = leave;
        this.tax = tax;
        this.disclosures = disclosures;
        this.notes = notes;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        var table = switch (e.documentType()) {
            case FrApprovals.GRANT -> "grant_award";
            case FrApprovals.GRANT_INCOME -> "grant_recognition";
            case FrApprovals.LEAVE -> "leave_accrual";
            case FrApprovals.TAX -> "income_tax";
            case FrApprovals.DISCLOSURE -> "disclosure";
            case FrApprovals.NOTE -> "statement_note";
            default -> null;
        };
        if (table == null) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        switch (e.outcome()) {
            case APPROVED -> FrApprovals.completing(e.documentType(), e.documentRef(), () -> {
                switch (e.documentType()) {
                    case FrApprovals.GRANT -> grants.approve(id);
                    case FrApprovals.GRANT_INCOME -> grants.approveRecognition(id);
                    case FrApprovals.LEAVE -> leave.approve(id);
                    case FrApprovals.TAX -> tax.approve(id);
                    case FrApprovals.DISCLOSURE -> disclosures.approve(id);
                    default -> notes.approve(id);
                }
            });
            case REJECTED, RETURNED -> {
                // valuations are refused (the preparer prepares a new one); a disclosure or note stays a draft to correct
                if (!table.equals("disclosure") && !table.equals("statement_note")) {
                    jdbc.sql("UPDATE rpt." + table + " SET status = 'REJECTED' WHERE public_id = :id AND status = 'PENDING'").param("id", id).update();
                }
                audit.record(AuditEntry.of("financialreporting", "approval", e.documentType() + "_" + e.outcome().name()).object(e.documentType(), id)
                        .reason(e.reason()).build());
            }
            default -> {
                // cancelled: withdrawn by the module itself (changed or deleted)
            }
        }
    }
}
