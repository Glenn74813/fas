package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Accounting records for the demo portal, through the services as the users would enter them: manual journals in each
 * status, reversals, recurring templates, allocation runs and the closing of early periods. All values are synthetic.
 */
public final class AccountingDemoSupport {

    public static final String JOURNAL_WORKFLOW = JournalService.WORKFLOW;
    public static final String REVERSAL_WORKFLOW = JournalService.REVERSAL_WORKFLOW;
    public static final String RUN_WORKFLOW = CostAllocationService.RUN_WORKFLOW;
    public static final String RULE_WORKFLOW = CostAllocationService.RULE_WORKFLOW;
    public static final String RATE_WORKFLOW = ExchangeRateService.WORKFLOW;

    private final ApplicationContext ctx;
    private final WorkflowFixtures workflow;

    public AccountingDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.workflow = new WorkflowFixtures(ctx);
    }

    /** A draft manual journal of two lines in the OPERATING fund (debit one account, credit another); its ID. */
    public UUID draft(long accountant, LocalDate date, String text, UUID unit, String debit, String credit, String amount, LocalDate autoReverseOn) {
        var a = new BigDecimal(amount);
        var journals = ctx.getBean(JournalService.class);
        return Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, text, autoReverseOn, List.of(
                new JournalService.LineInput(debit, "OPERATING", unit, text, a, null, null, null),
                new JournalService.LineInput(credit, "OPERATING", unit, text, null, a, null, null))))).id();
    }

    /**
     * An accrual draft whose reversal on {@code autoReverseOn} is posted under its approval (AUTO_POST) or sent for
     * approval on the date (FOR_APPROVAL), TOR 4.7; its ID.
     */
    public UUID accrual(long accountant, LocalDate date, String text, UUID unit, String debit, String credit, String amount, LocalDate autoReverseOn,
            String mode) {
        var a = new BigDecimal(amount);
        var journals = ctx.getBean(JournalService.class);
        return Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, text, autoReverseOn, List.of(
                new JournalService.LineInput(debit, "OPERATING", unit, text, a, null, null, null),
                new JournalService.LineInput(credit, "OPERATING", unit, text, null, a, null, null)), mode))).id();
    }

    /** Copies line items ({journal, line no}) of earlier journals into a new draft (TOR 4.5a); its ID. */
    public UUID copyLines(long accountant, LocalDate date, String description, List<Object[]> lines) {
        var refs = lines.stream().map(l -> new JournalService.LineRef((UUID) l[0], (Integer) l[1])).toList();
        return Actors.as(accountant, () -> ctx.getBean(JournalService.class).copyLines(new JournalService.CopyLinesInput(null, refs, date, description))).id();
    }

    /** Runs the accrual auto-reversal job for {@code today} (TOR 4.7); the number handled. */
    public int runAutoReversals(LocalDate today) {
        return ctx.getBean(AutoReversalJob.class).run(today);
    }

    public void submit(long accountant, UUID journal) {
        Actors.as(accountant, () -> ctx.getBean(JournalService.class).submit(journal));
    }

    public void cancel(long accountant, UUID journal, String reason) {
        Actors.as(accountant, () -> ctx.getBean(JournalService.class).cancel(journal, reason));
    }

    /** Requests the reversal of a posted journal on {@code date}; the reversal's ID (waiting for approval). */
    public UUID requestReversal(long accountant, UUID journal, LocalDate date, String reason) {
        return Actors.as(accountant, () -> ctx.getBean(JournalService.class).requestReversal(journal, date, reason)).id();
    }

    public String journalNo(long reader, UUID journal) {
        return Actors.as(reader, () -> ctx.getBean(JournalService.class).get(journal)).journalNo();
    }

    /** A recurring journal template (two lines, OPERATING fund) owned by {@code owner}; its ID. */
    public UUID recurring(long owner, String name, String text, String frequency, LocalDate firstRun, LocalDate end, UUID unit, String debit,
            String credit, String amount) {
        var a = new BigDecimal(amount);
        var service = ctx.getBean(RecurringJournalService.class);
        return Actors.as(owner, () -> service.create(new RecurringJournalService.TemplateInput(name, text, frequency, firstRun, end, List.of(
                new JournalService.LineInput(debit, "OPERATING", unit, text, a, null, null, null),
                new JournalService.LineInput(credit, "OPERATING", unit, text, null, a, null, null))))).id();
    }

    public void deactivateRecurring(long owner, UUID template, String reason) {
        Actors.as(owner, () -> ctx.getBean(RecurringJournalService.class).deactivate(template, reason));
    }

    /** Submits an allocation run of an approved rule for a period; {@code figures} only for a VARIABLE rule. Its ID. */
    public UUID allocationRun(long accountant, UUID rule, LocalDate from, LocalDate to, List<String> figures) {
        var service = ctx.getBean(CostAllocationService.class);
        return Actors.as(accountant, () -> service.submit(new CostAllocationService.RunInput(rule, from, to,
                figures == null ? null : figures.stream().map(BigDecimal::new).toList()))).id();
    }

    /** Moves the regular period that contains {@code date} to {@code status} (SOFT_CLOSED or HARD_CLOSED, one step at a time). */
    public UUID closePeriod(long periodManager, LocalDate date, String status, String reason) {
        var periods = ctx.getBean(PeriodService.class);
        return Actors.as(periodManager, () -> {
            var p = periods.list().stream().filter(y -> y.yearNo() == date.getYear()).findFirst().orElseThrow().periods().stream()
                    .filter(v -> v.kind().equals("REGULAR") && !date.isBefore(v.startDate()) && !date.isAfter(v.endDate())).findFirst().orElseThrow();
            if (p.status().equals("OPEN")) {
                periods.transition(p.id(), AccountingPeriod.Status.SOFT_CLOSED, reason, overrides(p.id(), AccountingPeriod.Status.SOFT_CLOSED, reason));
            }
            if (status.equals("HARD_CLOSED")) {
                periods.transition(p.id(), AccountingPeriod.Status.HARD_CLOSED, reason, overrides(p.id(), AccountingPeriod.Status.HARD_CLOSED, reason));
            }
            return p.id();
        });
    }

    /** An override reason for each closing-checklist item not met (TOR 5.2), as the period manager would state it. */
    public java.util.Map<String, String> overrides(UUID period, AccountingPeriod.Status target, String reason) {
        var out = new java.util.HashMap<String, String>();
        ctx.getBean(PeriodCloseService.class).checklist(period, target).items().stream()
                .filter(i -> i.required() && i.status().equals("FAIL") && i.overridable())
                .forEach(i -> out.put(i.code(), "Closed with the item open: " + reason));
        return out;
    }

    /** Asks for a hard-closed period to be reopened (waits for the controller's approval). */
    public void requestReopen(long periodManager, UUID period, String reason) {
        Actors.as(periodManager, () -> ctx.getBean(PeriodService.class).requestReopen(period, reason));
    }

    public void approve(String documentType, UUID document, long approver) {
        workflow.approve(documentType, document, approver);
    }

    public void reject(String documentType, UUID document, long approver, String reason) {
        workflow.reject(documentType, document, approver, reason);
    }
}
