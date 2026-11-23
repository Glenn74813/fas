package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Test access to disbursement vouchers for other modules' integration tests. */
public final class ApTestSupport {

    public record Voucher(String dvNo, String status, BigDecimal taxAmount, BigDecimal netAmount) {
    }

    private final VoucherService vouchers;
    private final Bir2307Service bir2307;
    private final ApplicationContext ctx;

    public ApTestSupport(ApplicationContext ctx) {
        this.vouchers = ctx.getBean(VoucherService.class);
        this.bir2307 = ctx.getBean(Bir2307Service.class);
        this.ctx = ctx;
    }

    /** A BIR 2307 certificate in plain terms: its parties and its Part II rows as "section|ATC|m1|m2|m3|total|tax". */
    public record Certificate(String payeeTin, String payeeName, String payorTin, String payorName, String period, List<String> rows, List<String> notes) {
    }

    public Certificate bir2307(long user, UUID supplier, int year, int quarter) {
        var c = Actors.as(user, () -> bir2307.certificate(supplier, year, quarter));
        var rows = new java.util.ArrayList<String>();
        c.expanded().forEach(r -> rows.add("EXPANDED|" + row(r)));
        c.business().forEach(r -> rows.add("BUSINESS|" + row(r)));
        rows.add("TOTAL|" + row(c.expandedTotal()));
        return new Certificate(c.payee().tin(), c.payee().name(), c.payor().tin(), c.payor().name(), c.periodFrom() + ".." + c.periodTo(), rows, c.notes());
    }

    private static String row(Bir2307Service.Row r) {
        return r.atc() + "|" + r.month1().toPlainString() + "|" + r.month2().toPlainString() + "|" + r.month3().toPlainString() + "|"
                + r.total().toPlainString() + "|" + r.taxWithheld().toPlainString();
    }

    /** The payees listed for 2307 certificates in a quarter, as "name|tax withheld". */
    public List<String> bir2307Payees(long user, int year, int quarter) {
        return Actors.as(user, () -> bir2307.payees(year, quarter)).stream().map(p -> p.name() + "|" + p.taxWithheld().stripTrailingZeros().toPlainString())
                .toList();
    }

    /** A one-billing, one-line draft. */
    public UUID draft(long clerk, String fund, UUID unit, UUID supplier, LocalDate date, String particulars, String invoiceNo,
            String account, String gross) {
        var amount = new BigDecimal(gross);
        return Actors.as(clerk, () -> vouchers.create(new VoucherService.VoucherInput(fund, unit, supplier, date, particulars,
                List.of(new VoucherService.BillingInput(invoiceNo, date, amount, null)),
                List.of(new VoucherService.LineInput(account, null, amount))))).id();
    }

    public void submit(long clerk, UUID id, String budgetAcknowledgement) {
        Actors.as(clerk, () -> vouchers.submit(id, budgetAcknowledgement));
    }

    public void requestCancel(long clerk, UUID id, String reason) {
        Actors.as(clerk, () -> vouchers.requestCancel(id, reason));
    }

    public Voucher get(long user, UUID id) {
        var v = Actors.as(user, () -> vouchers.get(id));
        return new Voucher(v.dvNo(), v.status(), v.taxAmount(), v.netAmount());
    }

    /** An approved prepaid-expense schedule with its ended months posted up to {@code asOf} (demo / test). */
    public UUID approvedPrepaid(long accountant, long chief, String fund, UUID unit, String description, String prepaidAccount, String expenseAccount,
            String total, java.time.LocalDate startMonth, int months, java.time.LocalDate asOf) {
        var schedules = ctx.getBean(ExpenseScheduleService.class);
        var s = ph.gov.pcso.fas.support.Actors.as(accountant, () -> schedules.create(new ExpenseScheduleService.ScheduleInput("PREPAID", fund, unit, null,
                description, null, prepaidAccount, expenseAccount, new java.math.BigDecimal(total), startMonth, months)));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(ExpenseScheduleService.WORKFLOW, s.id(), chief);
        ph.gov.pcso.fas.support.Actors.as(accountant, () -> schedules.postDue(asOf));
        return s.id();
    }
}
