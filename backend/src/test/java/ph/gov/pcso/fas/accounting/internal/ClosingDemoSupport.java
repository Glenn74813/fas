package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Closing steps for the demo portal (TOR 5.1-5.3), done through the services as the users would. */
public final class ClosingDemoSupport {

    private final ApplicationContext ctx;

    public ClosingDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    private PeriodService periods() {
        return ctx.getBean(PeriodService.class);
    }

    public boolean yearExists(int yearNo) {
        return periods().year(yearNo).isPresent();
    }

    /** The ID of period {@code periodNo} of a year (1-12 months, 13 on adjustment periods). */
    public UUID period(long reader, int yearNo, int periodNo) {
        return Actors.as(reader, () -> periods().list()).stream().filter(y -> y.yearNo() == yearNo).findFirst().orElseThrow()
                .periods().stream().filter(p -> p.periodNo() == periodNo).findFirst().orElseThrow().id();
    }

    public String status(long reader, UUID period) {
        return Actors.as(reader, () -> periods().periodView(periods().byPublicId(period).orElseThrow()).status());
    }

    /** Moves a period one step (OPEN, SOFT_CLOSED or HARD_CLOSED), overriding with the reason any checklist item not met. */
    public void move(long manager, UUID period, String status, String reason) {
        var target = AccountingPeriod.Status.valueOf(status);
        var overrides = target == AccountingPeriod.Status.OPEN ? java.util.Map.<String, String>of()
                : Actors.as(manager, () -> new AccountingDemoSupport(ctx).overrides(period, target, reason));
        Actors.as(manager, () -> periods().transition(period, target, reason, overrides));
    }

    public void purpose(long manager, UUID period, String purpose, String reason) {
        Actors.as(manager, () -> ctx.getBean(PeriodCloseService.class).changePurpose(period, purpose, reason));
    }

    public void closeModule(long manager, UUID period, String module, String reason) {
        Actors.as(manager, () -> ctx.getBean(PeriodCloseService.class).closeModule(period, module, reason));
    }

    /** A manual adjusting journal (adjustment period) prepared by {@code accountant}, approved and posted by {@code approver}. */
    public UUID adjustment(long accountant, long approver, LocalDate date, String text, UUID unit, String debit, String credit, String amount) {
        var journals = ctx.getBean(JournalService.class);
        var a = new BigDecimal(amount);
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, true, text, null, List.of(
                new JournalService.LineInput(debit, "OPERATING", unit, text, a, null, null, null),
                new JournalService.LineInput(credit, "OPERATING", unit, text, null, a, null, null)))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), approver);
        return d.id();
    }

    /** Requests the year-end closing as the period manager and approves it as the controller. */
    public void closeYear(long manager, long controller, int yearNo, String reason) {
        var request = Actors.as(manager, () -> ctx.getBean(YearEndService.class).request(yearNo, reason));
        new WorkflowFixtures(ctx).approve(YearEndService.WORKFLOW, request, controller);
    }
}
