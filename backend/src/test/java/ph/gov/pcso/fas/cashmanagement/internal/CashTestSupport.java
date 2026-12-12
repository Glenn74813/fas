package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.support.Actors;

/** Collections, deposits and petty cash for other modules' tests. */
public final class CashTestSupport {

    private final CollectionService collections;
    private final PettyCashService pettyCash;
    private final UserDirectory users;
    private final CashReports reports;
    private final CashPaymentService cashPayments;
    private final ApplicationContext ctx;

    public CashTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.cashPayments = ctx.getBean(CashPaymentService.class);
        this.reports = ctx.getBean(CashReports.class);
        this.collections = ctx.getBean(CollectionService.class);
        this.pettyCash = ctx.getBean(PettyCashService.class);
        this.users = ctx.getBean(UserDirectory.class);
    }

    /** Issues an Operating-fund order of payment, collects it in cash and deposits it. */
    public void collectAndDeposit(long collector, long cashier, UUID unit, String nature, String amount, UUID bankAccountId, LocalDate date) {
        var a = new BigDecimal(amount);
        var op = Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Test payor", null, null,
                null, List.of(new CollectionService.OpLineInput(nature, null, a)))));
        var r = Actors.as(cashier, () -> collections.issueReceipt(op.opNo(), List.of(new CollectionService.PaymentInput("CASH", a, null, null, null))));
        Actors.as(cashier, () -> collections.deposit(bankAccountId, date, List.of(r.id())));
    }

    /**
     * A petty cash fund set up by {@code manager} and approved (increment 72) by someone else who holds the approval
     * permission (a controller of the test, or of the demo); its ID.
     */
    public UUID pettyCashFund(long manager, String code, UUID unit, long custodian, UUID payeeSupplier, String glAccount, String imprest) {
        var approver = users.holders("cash:pcf:approve", ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY).stream()
                .filter(u -> u.id() != manager && u.id() != custodian).map(UserDirectory.UserRef::id).findFirst()
                .orElseThrow(() -> new IllegalStateException("No one may approve petty cash funds"));
        return pettyCashFund(manager, approver, code, unit, custodian, payeeSupplier, glAccount, imprest);
    }

    public UUID pettyCashFund(long manager, long approver, String code, UUID unit, long custodian, UUID payeeSupplier, String glAccount, String imprest) {
        var custodianId = users.find(custodian).orElseThrow().publicId();
        var id = Actors.as(manager, () -> pettyCash.createFund(new PettyCashService.FundInput(code, code, "OPERATING", unit, custodianId,
                payeeSupplier, glAccount, new BigDecimal(imprest)))).id();
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(PettyCashService.FUND_WORKFLOW, id, approver);
        return id;
    }

    public UUID pcv(long custodian, UUID fund, String payee, String purpose, String account, String amount) {
        return Actors.as(custodian, () -> pettyCash.issue(fund, null, payee, purpose, account, new BigDecimal(amount))).id();
    }

    public BigDecimal balance(long user, UUID fund) {
        return Actors.as(user, () -> pettyCash.balance(fund, null)).balance();
    }

    public UUID replenish(long custodian, UUID fund) {
        return Actors.as(custodian, () -> pettyCash.replenish(fund, null));
    }

    public List<String> statuses(long user, UUID fund) {
        return Actors.as(user, () -> pettyCash.vouchers(fund)).stream().map(PettyCashService.VoucherView::status).toList();
    }

    /** The Cash Disbursement Record lines of one petty cash fund as "PCV no.|amount|running total". */
    public List<String> disbursementRecord(long user, String pettyCashFund, LocalDate from, LocalDate to) {
        return Actors.as(user, () -> reports.disbursementRecord(from, to, null)).rows().stream().filter(r -> r.book().equals(pettyCashFund))
                .map(r -> r.reference() + "|" + r.amount().stripTrailingZeros().toPlainString() + "|" + r.runningTotal().stripTrailingZeros().toPlainString())
                .toList();
    }

    /** The Report of Cash Disbursed lines of one petty cash fund as "account|vouchers|amount". */
    public List<String> cashDisbursed(long user, String pettyCashFund, LocalDate from, LocalDate to) {
        return Actors.as(user, () -> reports.cashDisbursed(from, to, null)).rows().stream().filter(r -> r.book().equals(pettyCashFund))
                .map(r -> r.accountCode() + "|" + r.vouchers() + "|" + r.amount().stripTrailingZeros().toPlainString()).toList();
    }

    /** Pays the voucher in cash; returns the journal ID. */
    public UUID payInCash(long disbursingOfficer, UUID dv, LocalDate date, String receivedBy) {
        return Actors.as(disbursingOfficer, () -> cashPayments.pay(dv, date, receivedBy)).journalId();
    }

    /** The Cash Disbursement Record lines of vouchers paid in cash as "DV no.|amount|running total", for one cash account. */
    public List<String> cashPaidVouchers(long user, String cashAccount, LocalDate from, LocalDate to) {
        return Actors.as(user, () -> reports.disbursementRecord(from, to, null)).rows().stream()
                .filter(r -> r.source().equals("VOUCHER") && r.book().equals(cashAccount))
                .map(r -> r.reference() + "|" + r.amount().stripTrailingZeros().toPlainString() + "|" + r.runningTotal().stripTrailingZeros().toPlainString())
                .toList();
    }
}
