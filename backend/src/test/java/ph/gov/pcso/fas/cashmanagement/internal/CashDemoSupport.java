package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Demo portal records for cash management (bank accounts, collections, transfers, petty cash), made as the given users. */
public final class CashDemoSupport {

    /** How the payor paid: cash, or a check drawn on a bank. */
    public record Payment(String method, String amount, String checkNo, String checkBank) {
    }

    private final ApplicationContext ctx;
    private final BankAccountService banks;
    private final CollectionService collections;
    private final FundTransferService transfers;
    private final PettyCashService pettyCash;

    public CashDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.banks = ctx.getBean(BankAccountService.class);
        this.collections = ctx.getBean(CollectionService.class);
        this.transfers = ctx.getBean(FundTransferService.class);
        this.pettyCash = ctx.getBean(PettyCashService.class);
    }

    /** Requests a bank account; when {@code approver} is given, the treasurer approves it. Returns the account's ID (null while pending). */
    public UUID bankAccount(long requester, Long approver, String code, String bank, String branch, String name, String number, String type, String fund,
            UUID unit, String glAccount, String reason) {
        var r = Actors.as(requester, () -> banks.requestOpen(new BankAccountService.Spec(code, bank, branch, name, number, type, fund, unit, glAccount),
                reason));
        if (approver == null) {
            return null;
        }
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, r.id(), approver);
        return banks.findByCode(code).orElseThrow().publicId();
    }

    /** Issues an order of payment with one charge; returns its number. */
    public String order(long collector, String fund, UUID unit, String payor, String address, String tin, String reference, String nature,
            String description, String amount) {
        return Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput(fund, unit, payor, address, tin, reference,
                List.of(new CollectionService.OpLineInput(nature, description, new BigDecimal(amount)))))).opNo();
    }

    public void cancelOrder(long collector, String opNo, String reason) {
        Actors.as(collector, () -> collections.cancelOrder(collections.order(opNo).id(), reason));
    }

    /** Collects an order of payment; returns the receipt's ID. */
    public UUID receipt(long cashier, String opNo, LocalDate checkDate, List<Payment> payments) {
        var in = payments.stream().map(p -> new CollectionService.PaymentInput(p.method(), new BigDecimal(p.amount()), p.checkNo(), p.checkBank(),
                p.checkNo() == null ? null : checkDate)).toList();
        return Actors.as(cashier, () -> collections.issueReceipt(opNo, in)).id();
    }

    public void requestReceiptCancel(long cashier, UUID receipt, String reason) {
        Actors.as(cashier, () -> collections.requestCancel(receipt, reason));
    }

    public String deposit(long cashier, UUID bankAccount, LocalDate date, List<UUID> receipts) {
        return Actors.as(cashier, () -> collections.deposit(bankAccount, date, receipts)).depositNo();
    }

    /** Requests a transfer between two bank accounts; returns its ID (the treasurer approves or rejects it through the workflow). */
    public UUID transfer(long officer, UUID from, UUID to, String amount, LocalDate date, String reference, String reason) {
        return Actors.as(officer, () -> transfers.request(new FundTransferService.TransferInput(from, to, new BigDecimal(amount), date, reference,
                reason))).id();
    }

    /** Records a deposited check the bank returned; returns the notice's ID. */
    public UUID dishonor(long treasurer, UUID receipt, String checkNo, LocalDate returnedOn, String reason) {
        return Actors.as(treasurer, () -> ctx.getBean(CashExceptionService.class).dishonor(new CashExceptionService.DishonorInput(receipt, checkNo, returnedOn,
                reason))).id();
    }

    public String redeem(long treasurer, UUID dishonored, UUID receipt) {
        return Actors.as(treasurer, () -> ctx.getBean(CashExceptionService.class).redeem(dishonored, new CashExceptionService.RedeemInput(receipt))).status();
    }

    /** Records a collecting officer's overage or shortage; returns its ID. */
    public UUID variance(long recorder, String kind, UUID officer, String fund, UUID unit, LocalDate date, String amount, String explanation) {
        return Actors.as(recorder, () -> ctx.getBean(CashExceptionService.class).recordVariance(new CashExceptionService.VarianceInput(kind, officer, fund, unit,
                date, new BigDecimal(amount), explanation))).id();
    }

    public String restitute(long recorder, UUID variance, UUID receipt) {
        return Actors.as(recorder, () -> ctx.getBean(CashExceptionService.class).restitute(variance, new CashExceptionService.RedeemInput(receipt))).status();
    }

    public static String transferWorkflow() {
        return FundTransferService.WORKFLOW;
    }

    public static String receiptCancelWorkflow() {
        return CollectionService.CANCEL_WORKFLOW;
    }

    /** A petty cash voucher dated {@code date}; returns its ID. */
    public UUID pcv(long custodian, UUID fund, LocalDate date, String payee, String purpose, String account, String amount) {
        return Actors.as(custodian, () -> pettyCash.issue(fund, date, payee, purpose, account, new BigDecimal(amount))).id();
    }

    public void cancelPcv(long custodian, UUID pcv, String reason) {
        Actors.as(custodian, () -> pettyCash.cancel(pcv, reason));
    }

    public UUID fund(long user, String code) {
        return Actors.as(user, () -> pettyCash.funds()).stream().filter(f -> f.code().equals(code)).findFirst().orElseThrow().id();
    }

    /** An investment placed from a bank account and, with {@code approver}, approved; returns its ID. */
    public UUID investment(long officer, Long approver, String kind, String issuer, String reference, String bankAccount, String cost, String rate, LocalDate placed,
            LocalDate matures) {
        var i = Actors.as(officer, () -> ctx.getBean(Investments.class).place(new Investments.PlaceInput(kind, issuer, reference, bankAccount, new BigDecimal(cost),
                new BigDecimal(cost), new BigDecimal(rate), placed, matures)));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(Investments.WORKFLOW, i.id(), approver);
        }
        return i.id();
    }

    /** Accrues the interest of active investments to the month-ends up to {@code today}, as the daily job does; returns how many. */
    public int accrueInvestments(LocalDate today) {
        ph.gov.pcso.fas.shared.context.RequestContext.set(ph.gov.pcso.fas.shared.context.RequestContext.system("cash-investments"));
        try {
            return ctx.getBean(Investments.class).accrue(today);
        } finally {
            ph.gov.pcso.fas.shared.context.RequestContext.clear();
        }
    }

    /** Records an investment's maturity with the proceeds received. */
    public void matured(long officer, UUID investment, LocalDate on, String proceeds) {
        Actors.as(officer, () -> ctx.getBean(Investments.class).mature(investment, new Investments.MatureInput(on, new BigDecimal(proceeds))));
    }
}
