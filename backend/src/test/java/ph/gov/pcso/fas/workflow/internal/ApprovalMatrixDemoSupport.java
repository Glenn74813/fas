package ph.gov.pcso.fas.workflow.internal;

import java.time.LocalDate;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.support.Actors;

/** The business calendar, the baseline approval matrix and SLA escalations for the demo portal (increment 72). */
public final class ApprovalMatrixDemoSupport {

    private final ApplicationContext ctx;

    public ApprovalMatrixDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** A holiday proposed by {@code manager} and approved by {@code approver}. */
    public void holiday(long manager, long approver, LocalDate date, String name, String kind, String authority) {
        var calendar = ctx.getBean(BusinessCalendar.class);
        var h = Actors.as(manager, () -> calendar.proposeHoliday(new BusinessCalendar.HolidayInput(date, name, kind, authority,
                "Holidays of the year as proclaimed (demo)")));
        Actors.as(approver, () -> calendar.decideHoliday(h.id(), true, null));
    }

    /** A holiday proposed and left waiting for approval. */
    public void pendingHoliday(long manager, LocalDate date, String name, String kind, String authority, String reason) {
        Actors.as(manager, () -> ctx.getBean(BusinessCalendar.class).proposeHoliday(new BusinessCalendar.HolidayInput(date, name, kind, authority, reason)));
    }

    /**
     * Puts the baseline matrix seeded by V9_2 (proposed for PCSO's approval, effective 1 January 2027) in force from
     * {@code from} as a copy proposed by {@code admin} and approved by {@code approver}; the seeded proposals stay
     * pending. Returns the number of document types routed.
     */
    public int activateBaseline(long admin, long approver, LocalDate from) {
        var definitions = ctx.getBean(DefinitionService.class);
        int n = 0;
        for (var d : Actors.as(admin, definitions::list)) {
            var seeded = d.versions().stream().filter(v -> v.status().equals("PENDING_APPROVAL") && v.proposedBy() == null
                    && v.effectiveFrom().equals(LocalDate.of(2027, 1, 1))).findFirst();
            if (seeded.isEmpty()) {
                continue;
            }
            var steps = seeded.get().steps().stream().map(s -> new DefinitionService.StepSpec(s.stepNo(), s.name(), s.approverPermission(), s.minAmount(),
                    s.fundCode(), s.slaHours(), s.escalationPermission(), s.reminderPercent(), s.tierList())).toList();
            var v = Actors.as(admin, () -> definitions.propose(d.documentType(), from,
                    "Baseline approval matrix (docs/phase1/approval-matrix.md) in force for the demo (demo)", steps));
            Actors.as(approver, () -> definitions.decide(v.id(), true, "Approved for the demo portal (demo)"));
            n++;
        }
        return n;
    }

    /** Moves the open level of a document's approval {@code days} calendar days back, as if it had waited that long. */
    public void backdate(String documentType, Object documentRef, int days) {
        new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)).executeWithoutResult(s -> ctx.getBean(JdbcClient.class).sql("""
                UPDATE t SET opened_at = DATEADD(DAY, -:d, t.opened_at), due_at = DATEADD(DAY, -:d, t.due_at),
                       reminder_at = DATEADD(DAY, -:d, t.reminder_at)
                FROM wf.approval_task t JOIN wf.workflow_instance i ON i.id = t.instance_id
                WHERE i.document_type = :t AND i.document_ref = :r AND t.status = 'OPEN'""").param("d", days).param("t", documentType)
                .param("r", documentRef.toString()).update());
    }

    /** Runs the SLA job once (reminders, escalation at the due time, escalation tiers); the number fired. */
    public int runEscalations() {
        RequestContext.set(RequestContext.system("workflow-escalation"));
        try {
            return ctx.getBean(EscalationJob.class).runAll();
        } finally {
            RequestContext.clear();
        }
    }
}
