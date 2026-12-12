package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Chart of accounts control for the demo portal (TOR 3.1-3.7), through the services as the users would do it: segments,
 * values and rules proposed by one user and approved by another, journals carrying segment values, a scheduled change
 * and the deletion of an account created in error.
 */
public final class ChartControlDemoSupport {

    private final ApplicationContext ctx;
    private final WorkflowFixtures workflow;

    public ChartControlDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.workflow = new WorkflowFixtures(ctx);
    }

    private CoaSegmentService segments() {
        return ctx.getBean(CoaSegmentService.class);
    }

    /** Proposes a segment and, unless {@code approver} is null, approves it. */
    public void segment(long maker, Long approver, String code, String name, String description, int seq, int min, int max, LocalDate from,
            String reason) {
        var c = Actors.as(maker, () -> segments().proposeSegment(new CoaSegmentService.SegmentInput(code, name, description, seq, min, max, false,
                from, null, reason)));
        if (approver != null) {
            workflow.approve(CoaSegmentService.WORKFLOW, c.id(), approver);
        }
    }

    /** Proposes a segment value and, unless {@code approver} is null, approves it. */
    public void value(long maker, Long approver, String segment, String code, String name, LocalDate from, String reason) {
        var c = Actors.as(maker, () -> segments().proposeValue(new CoaSegmentService.ValueInput(segment, code, name, null, null, from, null, reason)));
        if (approver != null) {
            workflow.approve(CoaSegmentService.WORKFLOW, c.id(), approver);
        }
    }

    /** Proposes an account-segment rule and approves it. */
    public void rule(long maker, long approver, String account, String segment, String type, String appliesTo, List<String> values, LocalDate from,
            String reason) {
        var c = Actors.as(maker, () -> segments().proposeRule(new CoaSegmentService.RuleInput(account, segment, type, appliesTo, values, from, reason)));
        workflow.approve(CoaSegmentService.WORKFLOW, c.id(), approver);
    }

    /** A posted two-line manual journal in the OPERATING fund whose lines carry segment values. */
    public UUID journal(long accountant, long approver, LocalDate date, UUID unit, String text, String debit, Map<String, String> debitSegments,
            String credit, Map<String, String> creditSegments, String amount) {
        var a = new BigDecimal(amount);
        var journals = ctx.getBean(JournalService.class);
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, text, null, List.of(
                new JournalService.LineInput(debit, "OPERATING", unit, text, a, null, null, null, null, null, null, debitSegments),
                new JournalService.LineInput(credit, "OPERATING", unit, text, null, a, null, null, null, null, null, creditSegments)))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        workflow.approve(JournalService.WORKFLOW, d.id(), approver);
        return d.id();
    }

    /** A new account requested by {@code maker} and approved by {@code approver}. */
    public void newAccount(long maker, long approver, String code, String type, String name, String parent, LocalDate from, String reason) {
        var c = Actors.as(maker, () -> ctx.getBean(ChartService.class).requestCreate(new ChartService.AccountSpec(code, type, name, parent, false, true,
                false, null, true, from, reason)));
        workflow.approve(ChartService.WORKFLOW, c.id(), approver);
    }

    /** A retitling from {@code from}, requested and approved. */
    public void retitle(long maker, long approver, String code, String name, LocalDate from, String reason) {
        var c = Actors.as(maker, () -> ctx.getBean(ChartService.class).requestChange(code, new ChartService.AccountSpec(code, null, name, null, false,
                null, null, null, null, from, reason)));
        workflow.approve(ChartService.WORKFLOW, c.id(), approver);
    }

    /** Deletion of an unused account, requested and (unless {@code approver} is null) approved. */
    public void delete(long requester, Long approver, String code, String reason) {
        var c = Actors.as(requester, () -> ctx.getBean(ChartService.class).requestDelete(code, reason));
        if (approver != null) {
            workflow.approve(ChartService.DELETE_WORKFLOW, c.id(), approver);
        }
    }
}
