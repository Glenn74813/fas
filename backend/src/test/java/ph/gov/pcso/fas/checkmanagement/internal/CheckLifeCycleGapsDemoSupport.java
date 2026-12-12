package ph.gov.pcso.fas.checkmanagement.internal;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Demo portal records for increment 110: checks voided after release and payments made outside FAS. */
public final class CheckLifeCycleGapsDemoSupport {

    private final ApplicationContext ctx;
    private final CheckReleasedVoids voids;
    private final OutsidePayments outside;
    private final JdbcClient jdbc;

    public CheckLifeCycleGapsDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.voids = ctx.getBean(CheckReleasedVoids.class);
        this.outside = ctx.getBean(OutsidePayments.class);
        this.jdbc = ctx.getBean(JdbcClient.class);
    }

    /** Voids a released check returned uncashed to the cashier; when {@code treasurer} is given the void (and its JEV) is approved. */
    public void voidAfterRelease(long officer, Long treasurer, UUID checkId, LocalDate returnedOn, String reason) {
        var v = Actors.as(officer, () -> voids.request(checkId, new CheckReleasedVoids.VoidInput("CASHIER", returnedOn, null, reason)));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(CheckReleasedVoids.WORKFLOW, v.id(), treasurer);
        }
    }

    /** Tags a voucher paid outside FAS by hand; when {@code treasurer} is given the payment is approved and posted. */
    public UUID paidByHand(long officer, Long treasurer, UUID dvId, UUID bankAccountId, String method, String bankRef, LocalDate paidOn, String note) {
        var p = Actors.as(officer, () -> outside.request(new OutsidePayments.PaymentInput(dvId, bankAccountId, method, bankRef, paidOn, null, note)));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p.id(), treasurer);
        }
        return p.id();
    }

    /** As {@link #paidByHand} for a foreign-currency voucher paid in pesos at the bank's rate (increment 131). */
    public UUID paidByHandAtRate(long officer, Long treasurer, UUID dvId, UUID bankAccountId, String method, String bankRef, LocalDate paidOn, String rate,
            String rateReason) {
        var p = Actors.as(officer, () -> outside.request(new OutsidePayments.PaymentInput(dvId, bankAccountId, method, bankRef, paidOn, null, null,
                rate == null ? null : new BigDecimal(rate), rateReason)));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p.id(), treasurer);
        }
        return p.id();
    }

    /** Confirms the voucher a bank statement debit line (by its bank_ref) paid; when {@code treasurer} is given it is approved and posted. */
    public void paidFromStatement(long officer, Long treasurer, UUID dvId, String bankCode, String lineBankRef, String method) {
        var line = jdbc.sql("""
                SELECT l.public_id FROM brec.statement_line l JOIN cash.bank_account b ON b.id = l.bank_account_id WHERE b.code = :b AND l.bank_ref = :r""")
                .param("b", bankCode).param("r", lineBankRef).query(UUID.class).single();
        var p = Actors.as(officer, () -> outside.request(new OutsidePayments.PaymentInput(dvId, null, method, null, null, line, null)));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p.id(), treasurer);
        }
    }

    /**
     * Uploads a bank statement of debits {bankRef, description, reference, amount} dated {@code date}, continuing from the
     * account's last statement on file (its closing balance), approved by {@code approver}.
     */
    public void statement(long reconciler, long approver, String bankCode, LocalDate date, List<String[]> debits) {
        var opening = jdbc.sql("""
                SELECT TOP 1 s.closing_balance FROM brec.bank_statement s JOIN cash.bank_account b ON b.id = s.bank_account_id
                WHERE b.code = :b ORDER BY s.period_to DESC, s.id DESC""").param("b", bankCode).query(BigDecimal.class).optional()
                .orElse(new BigDecimal("2000000.00"));
        var closing = opening;
        for (var d : debits) {
            closing = closing.subtract(new BigDecimal(d[3]));
        }
        var sb = new StringBuilder("bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n");
        var balance = opening;
        for (int i = 0; i < debits.size(); i++) {
            var d = debits.get(i);
            balance = balance.subtract(new BigDecimal(d[3]));
            sb.append(bankCode).append(',').append(date).append(',').append(d[0]).append(',').append(d[1]).append(',').append(d[2]).append(',').append(d[3])
                    .append(",,").append(balance.toPlainString()).append(',').append(i == 0 ? opening.toPlainString() + "," + closing.toPlainString() : ",")
                    .append('\n');
        }
        var csv = sb.toString();
        var job = Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, "BANK_STATEMENT", "demo-outside-" + bankCode + "-" + date + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        if (!"VALIDATED".equals(job.status())) {
            throw new IllegalStateException("Demo statement not valid: " + Actors.as(reconciler, () -> ImportTestSupport.errors(ctx, job.id())));
        }
        Actors.as(reconciler, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BANK_STATEMENT", job.id(), approver);
    }
}
