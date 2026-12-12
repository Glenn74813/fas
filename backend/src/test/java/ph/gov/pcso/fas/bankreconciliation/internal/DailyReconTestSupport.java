package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.cashmanagement.InvestmentHoldings;
import ph.gov.pcso.fas.support.Actors;

/** Test and demo helpers for the daily reconciliation, statement schedules and investment statements (TOR 18.1–18.4). */
public final class DailyReconTestSupport {

    public static final String HEADER = "bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n";
    public static final String INVESTMENT_HEADER =
            "bank_account_code,statement_date,bank_ref,holding_reference,instrument,principal,accrued_interest,interest_paid,annual_rate,matures_on\n";

    private final ApplicationContext ctx;

    public DailyReconTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    private BankAccountDirectory.BankAccountRef bank(String code) {
        return ctx.getBean(BankAccountDirectory.class).findByCode(code).orElseThrow(() -> new IllegalStateException("No bank account " + code));
    }

    /** Proposes a schedule; approved by {@code approver} when given. Returns its ID. */
    public UUID schedule(long proposer, Long approver, String bankCode, String kind, String frequency, List<String> weekdays, Integer dayOfMonth,
            int grace, LocalDate from, String reason) {
        var s = ctx.getBean(StatementSchedules.class);
        var v = Actors.as(proposer, () -> s.propose(new StatementSchedules.ScheduleInput(bank(bankCode).publicId(), kind, frequency, weekdays, dayOfMonth,
                grace, from, true, reason)));
        if (approver != null) {
            Actors.as(approver, () -> s.decide(v.id(), true, "Agrees with the bank's undertaking (demo)"));
        }
        return v.id();
    }

    /**
     * A statement of {@code bankCode} dated {@code date}, built so the account reconciles to the centavo: one check
     * line clearing the oldest outstanding check, or (none outstanding) a bank charge of {@code charge} that the caller
     * has already booked. The opening balance is what the bank held before the line. The account must have no statement yet.
     */
    public String reconcilingStatement(String bankCode, LocalDate date, String refPrefix, String charge) {
        var bank = bank(bankCode);
        if (ctx.getBean(StatementImport.class).previous(bank.id()).isPresent()) {
            throw new IllegalStateException(bankCode + " already has a statement");
        }
        var r = ctx.getBean(ReconService.class).compute(bank, date);
        var expected = r.bookBalance().add(r.outstandingChecksTotal()).subtract(r.depositsInTransitTotal()); // what the bank holds now
        String line;
        BigDecimal opening;
        if (!r.outstandingChecks().isEmpty()) {
            var c = r.outstandingChecks().get(0);
            opening = expected;
            line = bankCode + "," + date + "," + refPrefix + "-1,Check paid (demo)," + c.checkNo() + "," + c.amount().toPlainString() + ",,"
                    + opening.subtract(c.amount()).toPlainString() + "," + opening.toPlainString() + "," + opening.subtract(c.amount()).toPlainString() + "\n";
        } else {
            var amount = new BigDecimal(charge);
            opening = expected.add(amount);
            line = bankCode + "," + date + "," + refPrefix + "-1,Service charge (demo),," + amount.toPlainString() + ",," + expected.toPlainString() + ","
                    + opening.toPlainString() + "," + expected.toPlainString() + "\n";
        }
        return HEADER + line;
    }

    /** Whether the account has checks outstanding on the date. */
    public boolean hasOutstandingChecks(String bankCode, LocalDate date) {
        return !ctx.getBean(ph.gov.pcso.fas.checkmanagement.CheckClearing.class).outstanding(bank(bankCode).id(), date).isEmpty();
    }

    /** Matches a statement line as booked, with a note of where. */
    public void booked(long reconciler, String bankCode, String bankRef, String note) {
        new ReconDemoSupport(ctx).booked(reconciler, bank(bankCode).publicId(), bankRef, note);
    }

    /**
     * An investment statement of the account's placements held on {@code date}: the first as on file, the second (if
     * any) with a rate a quarter point higher, the last not reported; and one placement FAS does not have.
     */
    public String investmentStatement(String bankCode, LocalDate date, String refPrefix) {
        var bank = bank(bankCode);
        var held = ctx.getBean(InvestmentHoldings.class).heldOn(bank.id(), date);
        var sb = new StringBuilder(INVESTMENT_HEADER);
        int n = 0;
        for (int i = 0; i < held.size(); i++) {
            if (held.size() > 1 && i == held.size() - 1) {
                break; // the bank leaves the last one out
            }
            var h = held.get(i);
            var rate = i == 1 ? h.annualRate().add(new BigDecimal("0.25")) : h.annualRate();
            sb.append(bankCode).append(',').append(date).append(',').append(refPrefix).append('-').append(++n).append(',').append(h.reference())
                    .append(',').append(h.kind().replace('_', ' ').toLowerCase(java.util.Locale.ROOT)).append(" (demo),").append(h.faceValue().toPlainString())
                    .append(",0.00,0.00,").append(rate.toPlainString()).append(',').append(h.maturesOn()).append('\n');
        }
        sb.append(bankCode).append(',').append(date).append(',').append(refPrefix).append('-').append(++n)
                .append(",TD-BANK-ONLY-01,Time deposit the bank lists (demo),250000.00,1027.40,0.00,5.000000,").append(date.plusDays(60)).append('\n');
        return sb.toString();
    }

    /** Runs the days in order; the first is reviewed by {@code reviewer}, with a remark when accounts do not reconcile. */
    public void runDaysAndReviewFirst(long runner, long reviewer, String remark, LocalDate... days) {
        UUID first = null;
        int notReconciled = 0;
        for (var day : days) {
            var r = run(runner, day);
            if (first == null) {
                first = r.id();
                notReconciled = r.differenceCount();
            }
        }
        if (first != null) {
            review(reviewer, first, notReconciled == 0 ? null : remark);
        }
    }

    public DailyReconciliation.RunView run(long user, LocalDate day) {
        return Actors.as(user, () -> ctx.getBean(DailyReconciliation.class).run(day));
    }

    public DailyReconciliation.RunView review(long user, UUID run, String note) {
        return Actors.as(user, () -> ctx.getBean(DailyReconciliation.class).review(run, note));
    }

    public DailyReconciliation.RunDetail detail(long user, UUID run) {
        return Actors.as(user, () -> ctx.getBean(DailyReconciliation.class).detail(run, null));
    }
}
