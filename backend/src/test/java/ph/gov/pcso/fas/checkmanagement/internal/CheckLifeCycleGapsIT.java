package ph.gov.pcso.fas.checkmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;
import ph.gov.pcso.fas.documents.internal.DocumentFixtures;
import ph.gov.pcso.fas.documents.internal.DocumentPrinting;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 110: the remaining gaps of the check life cycle (TOR 15.5, 15.7, 15.10, 15.12): voiding a released check
 * returned uncashed, payments made outside FAS, and the printed stale list and report of checks disbursed. Accounts,
 * amounts and names are synthetic test data.
 */
@Tag("TOR-15.5")
@Tag("TOR-15.7")
@Tag("TOR-15.10")
@Tag("TOR-15.12")
@Tag("MP-6.2-06")
@Tag("MP-6.2-07")
class CheckLifeCycleGapsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CheckService checks;
    @Autowired
    CheckTagging tagging;
    @Autowired
    CheckLifeCycleReports reports;
    @Autowired
    CheckJournalVouchers jevs;
    @Autowired
    CheckReleasedVoids voids;
    @Autowired
    OutsidePayments outside;
    @Autowired
    OutsidePaymentLinks links;
    @Autowired
    ReturnedUncashedHandling handling;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long clerk, chief, controller, preparer, sig1, sig2, disburser, treasurer, accountant, reconciler, cashierTreasurer, maker, checker;
    String sfx, expense, apControl, bankGl, equity, bankCode;
    UUID unit, supplier, bank;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    ApTestSupport ap;
    BigDecimal statementBalance = new BigDecimal("500000.00");

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        preparer = user(fx, "Check Preparer", "CHECK_PREPARER");
        sig1 = user(fx, "Signatory One", "CHECK_SIGNATORY_1");
        sig2 = user(fx, "Signatory Two", "CHECK_SIGNATORY_2");
        disburser = user(fx, "Disbursing Officer", "DISBURSING_OFFICER");
        treasurer = user(fx, "Treasurer", "TREASURER");
        accountant = user(fx, "Accountant", "ACCOUNTANT");
        reconciler = user(fx, "Bank Reconciler", "BANK_RECONCILER");
        maker = user(fx, "Config Maker", "CONFIG_MAKER");
        checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        // one person who both tags and approves: the approval must still come from someone else
        cashierTreasurer = fx.user("Treasurer And Disburser");
        fx.activeGrant(cashierTreasurer, "TREASURER");
        fx.activeGrant(cashierTreasurer, "DISBURSING_OFFICER");
        var treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var year = today.getYear();
        synchronized (PayablesAndChecksIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", year).query(Long.class).single() == 0) {
                acct.year(chief, year);
                acct.openYear(chief, year);
            }
            once(fx, acct);
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "LG" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5G" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2G" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        bankGl = acct.account(controller, "1G" + sfx, "ASSET", null, true, false, null);
        equity = acct.account(controller, "3G" + sfx, "EQUITY", null, true, false, null);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SG" + sfx, "Gapclose Merchandise " + sfx,
                "8" + String.format("%08d", Long.parseLong(sfx)) + "00000", PayablesAndChecksIT.TAX_CATEGORY, apControl);
        bankCode = "BG" + sfx;
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, bankCode, "Synthetic Bank", "77" + sfx, "OPERATING", unit, bankGl);
        bank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", bankCode).query(UUID.class).single();
        Actors.as(preparer, () -> checks.registerBooklet(bank, 1, 50, 6));
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + year + ",OPERATING,LG" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "g" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        ap = new ApTestSupport(ctx);
        var a = new BigDecimal("50000.00");
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "GF" + sfx, "IN", null, today, today, false,
                "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    /** The same global settings as PayablesAndChecksIT, whichever class runs first. */
    private void once(IdentityFixtures fx, AccountingFixtures acct) {
        if (ctx.getBean(ConfigLookup.class).effective("ap.withholding-taxes", AccountingFixtures.EPOCH).isPresent()) {
            return;
        }
        var cfg = new ConfigTestSupport(ctx);
        cfg.approved(maker, checker, "ap.withholding-taxes", """
                [{"code":"ITW1","name":"Synthetic 1%","rate":0.01,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["ITGOODS"]}]""",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "checks.stale-after-days", "180", AccountingFixtures.EPOCH);
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'DISBURSEMENT_VOUCHER'").query(Long.class).single() == 0) {
            cfg.series(maker, checker, "DISBURSEMENT_VOUCHER", "Disbursement vouchers", "DISBURSEMENT_VOUCHER", List.of("FUND"),
                    "DV-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        }
        acct.rule(chief, controller, "AP_VOUCHER", "WITHHOLDING", null, "ITW1",
                acct.account(controller, PayablesAndChecksIT.WHT_ACCOUNT, "LIABILITY", null, true, false, null));
        acct.rule(chief, controller, "CHECK", "STALE", null, null,
                acct.account(controller, PayablesAndChecksIT.STALE_ACCOUNT, "LIABILITY", null, true, false, null));
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private UUID approvedVoucher(String gross) {
        var id = ap.draft(clerk, "OPERATING", unit, supplier, today, "Gap closure merchandise " + sfx, "GM-" + sfx + gross, expense, gross);
        ap.submit(clerk, id, null);
        new WorkflowFixtures(ctx).approve("AP_DV", id, chief);
        return id;
    }

    private CheckService.CheckView released(UUID dv, LocalDate date) {
        var c = Actors.as(preparer, () -> checks.prepare(dv, bank, date));
        Actors.as(sig1, () -> checks.sign(c.id(), 1));
        Actors.as(sig2, () -> checks.sign(c.id(), 2));
        return Actors.as(disburser, () -> tagging.release(c.id(), new CheckTagging.ReleaseInput("Payee", "UMID", "0111-2222333-4", null, null, null)));
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                WHERE a.code = :c""").param("c", code).query(BigDecimal.class).single();
    }

    private String checkStatus(UUID check) {
        return jdbc.sql("SELECT status FROM chk.[check] WHERE public_id = :id").param("id", check).query(String.class).single();
    }

    private String[] voucher(UUID dv) {
        return jdbc.sql("SELECT status, COALESCE(payment_method, ''), COALESCE(payment_ref, '') FROM ap.disbursement_voucher WHERE public_id = :id")
                .param("id", dv).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).single();
    }

    /** Uploads bank statement debit lines {date-less: bankRef, description, reference, debit} dated today, balances running. */
    private void statement(String[]... debits) {
        var sb = new StringBuilder("bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n");
        var opening = statementBalance;
        var balance = statementBalance;
        for (var d : debits) {
            balance = balance.subtract(new BigDecimal(d[3]));
        }
        var closing = balance;
        balance = opening;
        for (int i = 0; i < debits.length; i++) {
            var d = debits[i];
            balance = balance.subtract(new BigDecimal(d[3]));
            sb.append(bankCode).append(',').append(today).append(',').append(d[0]).append(',').append(d[1]).append(',').append(d[2]).append(',')
                    .append(d[3]).append(",,").append(balance.toPlainString()).append(',')
                    .append(i == 0 ? opening.toPlainString() + "," + closing.toPlainString() : ",").append('\n');
        }
        statementBalance = closing;
        var csv = sb.toString();
        var job = Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, "BANK_STATEMENT", "gst-" + sfx + csv.hashCode() + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).as(() -> Actors.as(reconciler, () -> ImportTestSupport.errors(ctx, job.id()))).isEqualTo("VALIDATED");
        Actors.as(reconciler, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BANK_STATEMENT", job.id(), treasurer);
    }

    private UUID line(String bankRef) {
        return jdbc.sql("SELECT l.public_id FROM brec.statement_line l JOIN cash.bank_account b ON b.id = l.bank_account_id WHERE b.code = :b AND l.bank_ref = :r")
                .param("b", bankCode).param("r", bankRef).query(UUID.class).single();
    }

    /** TOR 15.10: a released check returned uncashed is voided with approval; its JEV reinstates the payable; the voucher is paid again. */
    @Test
    void aReleasedCheckReturnedUncashedIsVoidedAndItsVoucherAwaitsPaymentAgain() {
        var dv = approvedVoucher("3360.00");
        var c = released(dv, today);
        var number = c.checkNo();
        assertThat(voucher(dv)[0]).isEqualTo("PAID");
        var bankBefore = gl(bankGl);
        var apBefore = gl(apControl);

        var v = Actors.as(disburser, () -> voids.request(c.id(), new CheckReleasedVoids.VoidInput("CASHIER", today, null,
                "Payee returned the check uncashed: wrong payee name on the check")));
        assertThat(v.status()).isEqualTo("PENDING");
        assertThat(checkStatus(c.id())).isEqualTo("CANCEL_PENDING");
        // the reversing JEV is generated on tagging and held: Dr the bank / Cr the payable with the supplier
        assertThat(Actors.as(preparer, () -> jevs.ofCheck(c.id()))).singleElement().satisfies(j -> {
            assertThat(j.event()).isEqualTo("VOIDED");
            assertThat(j.status()).isEqualTo("PENDING");
            assertThat(j.total()).isEqualByComparingTo("3330");
            assertThat(j.lines()).extracting(CheckJournalVouchers.JevLine::accountCode).containsExactlyInAnyOrder(bankGl, apControl);
            assertThat(j.lines()).filteredOn(l -> l.accountCode().equals(apControl)).singleElement()
                    .satisfies(l -> assertThat(l.credit()).isEqualByComparingTo("3330"));
        });
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore); // nothing posted before the approval
        assertThat(Actors.as(preparer, () -> reports.timeline(c.id())).tags()).contains("Void after release awaiting approval");

        new WorkflowFixtures(ctx).approve(CheckReleasedVoids.WORKFLOW, v.id(), treasurer);
        assertThat(checkStatus(c.id())).isEqualTo("CANCELLED");
        assertThat(jdbc.sql("SELECT cancel_kind FROM chk.[check] WHERE public_id = :id").param("id", c.id()).query(String.class).single()).isEqualTo("VOIDED");
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore.add(new BigDecimal("3330")));
        assertThat(gl(apControl)).isEqualByComparingTo(apBefore.subtract(new BigDecimal("3330"))); // the payable is owed again
        assertThat(voucher(dv)).containsExactly("APPROVED", "", ""); // awaiting payment
        var tags = jdbc.sql("""
                SELECT p.lifted_by, p.lifted_reason FROM chk.paid_tag p JOIN ap.disbursement_voucher d ON d.id = p.dv_id WHERE d.public_id = :dv""")
                .param("dv", dv).query((rs, n) -> new Object[] {rs.getObject(1, Long.class), rs.getString(2)}).list();
        assertThat(tags).singleElement().satisfies(t -> {
            assertThat(t[0]).isEqualTo(treasurer);
            assertThat((String) t[1]).contains(number).contains("voided after release");
        });
        assertThat(Actors.as(preparer, () -> voids.list(null, c.id()))).singleElement().satisfies(x -> {
            assertThat(x.status()).isEqualTo("APPROVED");
            assertThat(x.decidedBy()).isEqualTo("Treasurer");
            assertThat(x.journalNo()).isNotBlank();
        });
        var timeline = Actors.as(preparer, () -> reports.timeline(c.id()));
        assertThat(timeline.tags()).contains("Voided after release");
        assertThat(timeline.events()).extracting(CheckLifeCycleReports.Event::what)
                .contains("Void after release asked (returned uncashed)", "Voided after release (approved); the voucher awaits payment again");
        var register = Actors.as(preparer, () -> reports.paid(today, today, "OPERATING", null));
        assertThat(register.vouchers()).filteredOn(r -> r.dvId().equals(dv) && r.lifted() != null).singleElement()
                .satisfies(r -> assertThat(r.lifted()).contains("Treasurer"));
        assertThat(register.vouchers()).filteredOn(r -> r.dvId().equals(dv) && !r.paid()).hasSize(1);

        // paid again by a new check: a new number, a new paid tag, and the budget moves to disbursed again
        var again = released(dv, today);
        assertThat(again.checkNo()).isNotEqualTo(number);
        assertThat(voucher(dv)[0]).isEqualTo("PAID");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM chk.paid_tag p JOIN ap.disbursement_voucher d ON d.id = p.dv_id WHERE d.public_id = :dv AND p.lifted_at IS NULL""")
                .param("dv", dv).query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM bud.budget_ledger_entry WHERE idempotency_key LIKE :k").param("k", "dv:" + dv + ":unpaid1:%")
                .query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM bud.budget_ledger_entry WHERE idempotency_key LIKE :k").param("k", "dv:" + dv + ":paid2:%")
                .query(Long.class).single()).isEqualTo(1L);
        assertThat(checkStatus(c.id())).isEqualTo("CANCELLED"); // the voided number stays voided
    }

    /** TOR 15.10: never once the bank paid it; and the requester cannot approve; a refusal posts nothing and leaves it released. */
    @Test
    void aCheckTheBankPaidIsNotVoidedAndTheRequesterCannotApprove() {
        var paid = released(approvedVoucher("1120.00"), today);
        var shown = released(approvedVoucher("2240.00"), today);
        // the bank's statement shows the first check paid (it clears it), and the second with a different amount (not cleared, still on it)
        statement(new String[] {"GS1-" + sfx, "Check paid", paid.checkNo(), "1110.00"},
                new String[] {"GS2-" + sfx, "Check paid", shown.checkNo(), "2219.00"});
        for (var c : List.of(paid, shown)) {
            assertThatThrownBy(() -> Actors.as(disburser, () -> voids.request(c.id(), new CheckReleasedVoids.VoidInput("BANK", today, "BK-" + sfx,
                    "Bank reports it unpaid")))).isInstanceOf(Errors.Conflict.class);
            assertThat(checkStatus(c.id())).isEqualTo("RELEASED");
        }

        var dv = approvedVoucher("4480.00");
        var c = released(dv, today);
        var bankBefore = gl(bankGl);
        var v = Actors.as(cashierTreasurer, () -> voids.request(c.id(), new CheckReleasedVoids.VoidInput("BANK", today, "BK2-" + sfx,
                "Bank reports the check was not negotiated")));
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(CheckReleasedVoids.WORKFLOW, v.id(), cashierTreasurer)).isInstanceOf(DomainException.class);
        new WorkflowFixtures(ctx).reject(CheckReleasedVoids.WORKFLOW, v.id(), treasurer, "Payee confirmed encashment today");
        assertThat(checkStatus(c.id())).isEqualTo("RELEASED");
        assertThat(voucher(dv)[0]).isEqualTo("PAID");
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore);
        assertThat(Actors.as(preparer, () -> jevs.ofCheck(c.id()))).singleElement().satisfies(j -> assertThat(j.status()).isEqualTo("REJECTED"));
        assertThat(Actors.as(preparer, () -> voids.list(null, c.id()))).singleElement().satisfies(x -> assertThat(x.status()).isEqualTo("REJECTED"));
        assertThat(Actors.as(preparer, () -> reports.timeline(c.id())).events()).extracting(CheckLifeCycleReports.Event::what)
                .contains("Void after release not approved; released again");
    }

    /** TOR 15.5: payments made outside FAS, tagged one voucher at a time by hand or from a statement line, approved by another, then posted. */
    @Test
    void paymentsMadeOutsideFasAreTaggedOneByOneApprovedAndPosted() {
        // by hand: an ADA, held from a check meanwhile, approved by someone other than the requester
        var dv1 = approvedVoucher("5600.00"); // net 5550
        var bankBefore = gl(bankGl);
        var apBefore = gl(apControl);
        var p1 = Actors.as(cashierTreasurer, () -> outside.request(new OutsidePayments.PaymentInput(dv1, bank, "ADA", "ADA-" + sfx, today, null,
                "LDDAP-ADA released by the bank")));
        assertThat(p1.status()).isEqualTo("PENDING");
        assertThat(voucher(dv1)).containsExactly("APPROVED", "ADA", "ADA:ADA-" + sfx);
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepare(dv1, bank, today))).isInstanceOf(DomainException.class);
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore);
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p1.id(), cashierTreasurer)).isInstanceOf(DomainException.class);
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p1.id(), treasurer);
        assertThat(voucher(dv1)[0]).isEqualTo("PAID");
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore.subtract(new BigDecimal("5550")));
        assertThat(gl(apControl)).isEqualByComparingTo(apBefore.add(new BigDecimal("5550")));
        assertThat(Actors.as(preparer, () -> outside.list(null, today, today))).filteredOn(x -> x.id().equals(p1.id())).singleElement().satisfies(x -> {
            assertThat(x.status()).isEqualTo("APPROVED");
            assertThat(x.requestedBy()).isEqualTo("Treasurer And Disburser");
            assertThat(x.decidedBy()).isEqualTo("Treasurer");
            assertThat(x.journalNo()).isNotBlank();
        });
        var register = Actors.as(preparer, () -> reports.paid(today, today, "OPERATING", "PAID"));
        assertThat(register.vouchers()).filteredOn(r -> r.dvId().equals(dv1)).singleElement().satisfies(r -> {
            assertThat(r.method()).isEqualTo("ADA (advice to debit account)");
            assertThat(r.reference()).isEqualTo("ADA:ADA-" + sfx);
            assertThat(r.taggedBy()).isEqualTo("Treasurer And Disburser");
        });

        // from the bank statement: the auto-debit line suggests the voucher by amount and payee; the user confirms it
        var dv2 = approvedVoucher("2800.00"); // net 2775
        var dv3 = approvedVoucher("1680.00"); // net 1665
        statement(new String[] {"GAD-" + sfx, "AUTO DEBIT GAPCLOSE MERCHANDISE", "AD-" + sfx, "2775.00"},
                new String[] {"GOT-" + sfx, "BANK DEBIT MEMO", "DM-" + sfx, "999.00"});
        var suggestions = Actors.as(disburser, () -> outside.suggestions(bank, today, today));
        assertThat(suggestions).extracting(OutsidePayments.Suggestion::reference).contains("AD-" + sfx);
        var s = suggestions.stream().filter(x -> ("AD-" + sfx).equals(x.reference())).findFirst().orElseThrow();
        assertThat(s.candidates()).first().satisfies(k -> {
            assertThat(k.dvId()).isEqualTo(dv2);
            assertThat(k.matchedOn()).contains("amount", "payee");
        });
        // the amount must agree, and one line pays one voucher
        assertThatThrownBy(() -> Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv3, null, "AUTO_DEBIT", null, null,
                s.lineId(), null)))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("debited");
        var p2 = Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv2, null, "AUTO_DEBIT", null, null, s.lineId(), null)));
        assertThat(p2.bankRef()).isEqualTo("AD-" + sfx);
        assertThat(p2.bankAccountCode()).isEqualTo(bankCode);
        assertThatThrownBy(() -> Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv3, null, "AUTO_DEBIT", null, null,
                s.lineId(), null)))).isInstanceOf(DomainException.class);
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p2.id(), treasurer);
        assertThat(voucher(dv2)[0]).isEqualTo("PAID");
        var matched = jdbc.sql("SELECT status, match_kind, match_ref FROM brec.statement_line WHERE public_id = :id").param("id", s.lineId())
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).single();
        assertThat(matched[0]).isEqualTo("MATCHED");
        assertThat(matched[1]).isEqualTo("BOOKED");
        assertThat(matched[2]).isNotBlank();
        assertThat(Actors.as(disburser, () -> outside.suggestions(bank, today, today))).extracting(OutsidePayments.Suggestion::reference)
                .doesNotContain("AD-" + sfx).contains("DM-" + sfx);

        // a refused tag frees the voucher for a check
        var p3 = Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv3, bank, "BANK_DEBIT", "DM-X" + sfx, today, null, null)));
        new WorkflowFixtures(ctx).reject(OutsidePayments.WORKFLOW, p3.id(), treasurer, "No such debit on the bank statement");
        assertThat(voucher(dv3)).containsExactly("APPROVED", "", "");
        assertThat(Actors.as(preparer, () -> checks.prepare(dv3, bank, today)).status()).isEqualTo("PREPARED");
    }

    /** TOR 15.7, 15.12: the stale list and each report of checks disbursed print through the approved templates, original then reprint. */
    @Test
    void theStaleListAndTheReportOfChecksDisbursedPrintThroughTheTemplates() throws Exception {
        var docs = new DocumentFixtures(ctx);
        for (var type : List.of(CheckLifeCycleDocuments.STALE, CheckLifeCycleDocuments.DISBURSED)) {
            docs.approved(maker, checker, type, "Sample (placeholder layout) — " + type.toLowerCase().replace('_', ' '),
                    Files.readString(TemplateFieldCheck.SAMPLES.resolve(type + ".html")), "FAS placeholder layout until PCSO approves its own");
        }
        var old = today.minusDays(200);
        CheckService.CheckView stale = old.getYear() == today.getYear() ? released(approvedVoucher("1792.00"), old) : null;
        var r1 = released(approvedVoucher("3920.00"), today);
        var report = Actors.as(disburser, () -> tagging.report(bank, today, today));
        assertThat(report.checks()).extracting(CheckTagging.ReportCheck::checkNo).contains(r1.checkNo());
        Actors.as(accountant, () -> tagging.receive(report.id(), "Received complete"));

        var first = Actors.as(disburser, () -> DocumentPrinting.print(ctx, CheckLifeCycleDocuments.DISBURSED, report.id().toString(), Map.of()));
        assertThat(first).contains("REPORT OF CHECKS DISBURSED").contains("PHILIPPINE CHARITY SWEEPSTAKES OFFICE").contains(report.reportNo())
                .contains(r1.checkNo()).contains("ORIGINAL").contains(CheckLifeCycleDocuments.LAYOUT_STATUS).contains("Accountant").doesNotContain("{{")
                .contains("Placeholder layout").contains("Form FAS-CHK-D01").contains("Signature over printed name").doesNotContain("PCSO to confirm");
        var second = Actors.as(disburser, () -> DocumentPrinting.print(ctx, CheckLifeCycleDocuments.DISBURSED, report.id().toString(), Map.of()));
        assertThat(second).contains("REPRINT — COPY 2");

        var list = Actors.as(preparer, () -> DocumentPrinting.print(ctx, CheckLifeCycleDocuments.STALE, today.toString(), Map.of("bank", bankCode)));
        assertThat(list).contains("LIST OF STALE CHECKS").contains("Bank account " + bankCode).contains("ORIGINAL").contains("Certification")
                .contains(CheckLifeCycleDocuments.LAYOUT_STATUS).doesNotContain("{{")
                .contains("Form FAS-CHK-S01").contains("FAS placeholder layout").doesNotContain("PCSO to confirm");
        if (stale != null) {
            assertThat(list).contains(stale.checkNo()).contains("Not yet tagged");
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM doc.print_log WHERE document_type = :t AND document_ref = :r")
                .param("t", CheckLifeCycleDocuments.DISBURSED).param("r", report.id().toString()).query(Long.class).single()).isEqualTo(2L);
    }

    private UUID approvedVoucher(String gross, String invoice) {
        var id = ap.draft(clerk, "OPERATING", unit, supplier, today, "Gap closure merchandise " + sfx, invoice + "-" + sfx, expense, gross);
        ap.submit(clerk, id, null);
        new WorkflowFixtures(ctx).approve("AP_DV", id, chief);
        return id;
    }

    private UUID tagged(UUID dv, String method, String ref) {
        return Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv, bank, method, ref, today, null, null))).id();
    }

    private String[] lineState(UUID line) {
        return jdbc.sql("SELECT status, COALESCE(match_kind, ''), COALESCE(match_ref, '') FROM brec.statement_line WHERE public_id = :id").param("id", line)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).single();
    }

    private OutsidePayments.OutsidePayment payment(UUID id) {
        return Actors.as(preparer, () -> outside.get(id));
    }

    private long journals() {
        return jdbc.sql("SELECT COUNT(*) FROM acct.journal_line l JOIN acct.account a ON a.id = l.account_id WHERE a.code = :c").param("c", bankGl)
                .query(Long.class).single();
    }

    /**
     * Increment 131, TOR 15.5: a payment tagged paid by hand is linked to its bank statement line when the statement
     * arrives (amount, date window, reference), without a second posting; ambiguous fits wait for a person; a line that
     * arrives before the approval is linked on approval.
     */
    @Test
    void aHandTaggedPaymentIsLinkedToItsStatementLineWhenTheStatementArrives() {
        var dvA = approvedVoucher("6720.00", "LA"); // net 6,660.00
        var pA = tagged(dvA, "ADA", "LDDAP-ADA-" + sfx);
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, pA, treasurer);
        var journalNo = payment(pA).journalNo();
        // two auto-debits of the same amount, tagged by hand and approved
        var dvB = approvedVoucher("7840.00", "LB"); // net 7,770.00
        var dvC = approvedVoucher("7840.00", "LC");
        var pB = tagged(dvB, "AUTO_DEBIT", "ADB-" + sfx);
        var pC = tagged(dvC, "AUTO_DEBIT", "ADC-" + sfx);
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, pB, treasurer);
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, pC, treasurer);
        // a third tagged by hand but not yet approved when its line arrives
        var dvD = approvedVoucher("8960.00", "LD"); // net 8,880.00
        var pD = tagged(dvD, "BANK_DEBIT", "DM-LD-" + sfx);
        var bankBefore = gl(bankGl);
        var postings = journals();

        statement(new String[] {"LA-" + sfx, "LDDAP-ADA DEBIT", "LDDAP-ADA-" + sfx, "6660.00"},
                new String[] {"LB-" + sfx, "BANK DEBIT", "MEMO-" + sfx, "7770.00"},
                new String[] {"LD-" + sfx, "DEBIT MEMO DM-LD-" + sfx, "DM-LD-" + sfx, "8880.00"});
        // the ADA: linked automatically, matched to its journal; nothing posted again
        assertThat(lineState(line("LA-" + sfx))).containsExactly("MATCHED", "BOOKED", journalNo);
        assertThat(payment(pA).lineLinked()).isEqualTo("AUTO");
        assertThat(payment(pA).statementLineId()).isEqualTo(line("LA-" + sfx));
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore);
        assertThat(journals()).isEqualTo(postings);
        // the bank debit fits both auto-debits by amount and date and carries neither reference: left for a person
        assertThat(lineState(line("LB-" + sfx))[0]).isEqualTo("UNMATCHED");
        var toConfirm = Actors.as(preparer, () -> links.toConfirm()).stream().filter(t -> t.bankAccountCode().equals(bankCode)).toList();
        assertThat(toConfirm).extracting(OutsidePaymentLinks.PaymentToLink::paymentId).containsExactlyInAnyOrder(pB, pC);
        assertThat(toConfirm).allSatisfy(t -> assertThat(t.lines()).singleElement().satisfies(l -> {
            assertThat(l.lineId()).isEqualTo(line("LB-" + sfx));
            assertThat(l.referenceMatches()).isFalse();
        }));
        // the pending one is not linked until approved; the line that fits it is linked on approval
        assertThat(lineState(line("LD-" + sfx))[0]).isEqualTo("UNMATCHED");
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, pD, treasurer);
        assertThat(payment(pD).lineLinked()).isEqualTo("AUTO");
        assertThat(lineState(line("LD-" + sfx))).containsExactly("MATCHED", "BOOKED", payment(pD).journalNo());

        // a person confirms: only a line that fits (same bank and amount, within the window, open)
        assertThatThrownBy(() -> Actors.as(disburser, () -> links.confirm(pB, line("LA-" + sfx)))).isInstanceOf(Errors.Conflict.class);
        Actors.as(disburser, () -> links.confirm(pC, line("LB-" + sfx)));
        assertThat(payment(pC).lineLinked()).isEqualTo("CONFIRMED");
        assertThat(payment(pC).lineLinkedBy()).isEqualTo("Disbursing Officer");
        assertThat(lineState(line("LB-" + sfx))).containsExactly("MATCHED", "BOOKED", payment(pC).journalNo());
        assertThat(Actors.as(preparer, () -> links.toConfirm())).extracting(OutsidePaymentLinks.PaymentToLink::paymentId).doesNotContain(pB, pC);
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore.subtract(new BigDecimal("8880.00"))); // only pD's own approval posted
        assertThat(OutsidePaymentLinks.referenceIn("ADA-123", "x", "LDDAP ADA-123 DEBIT")).isTrue();
        assertThat(OutsidePaymentLinks.referenceIn("ADA", "ADA")).isTrue();
        assertThat(OutsidePaymentLinks.referenceIn("ADA-123", "ADA")).isFalse(); // a short line reference is not a match
    }

    /**
     * Increment 131, TOR 15.5: a peso ADA paying a foreign-currency voucher, at the bank's rate given on the request or
     * implied by the statement debit, else the day's rate; the payable cleared at its carrying amount and the realized
     * exchange difference posted as a check's is.
     */
    @Test
    void aForeignCurrencyVoucherIsPaidByAPesoAdaWithTheExchangeDifferenceRealized() {
        var acct = new AccountingFixtures(ctx);
        var n = System.nanoTime();
        var cur = "Q" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        while (jdbc.sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c").param("c", cur).query(Long.class).single() > 0) {
            n++;
            cur = "Q" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        }
        var code = cur;
        acct.currency(accountant, code, "Test dollar", 2);
        acct.rate(accountant, chief, code, today, "50.00", "Reference rate (test)");
        var gain = acct.account(controller, "4X" + sfx, "INCOME", null, true, false, null);
        var loss = acct.account(controller, "5X" + sfx, "EXPENSE", null, true, false, null);
        acct.rule(chief, controller, "FX_REALIZED", "GAIN", "OPERATING", code, gain);
        acct.rule(chief, controller, "FX_REALIZED", "LOSS", "OPERATING", code, loss);
        var vouchers = new ph.gov.pcso.fas.accountspayable.internal.ForeignVoucherSupport(ctx);
        java.util.function.Function<String, UUID> fxVoucher = inv -> {
            // 112.00 at 50.00 = 5,600.00; 1% withheld on 5,000.00; net 111.00 in the currency (5,550.00)
            var dv = vouchers.draft(clerk, "OPERATING", unit, supplier, today, "Subscription " + sfx, inv + sfx, expense, code, "112.00", null, null);
            ap.submit(clerk, dv, null);
            new WorkflowFixtures(ctx).approve("AP_DV", dv, chief);
            return dv;
        };
        // 1. the bank's rate on the request (51.00): 5,661.00 out of the bank, a loss of 111.00; a rate needs its reason
        var dv1 = fxVoucher.apply("FA-");
        assertThatThrownBy(() -> Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv1, bank, "ADA", "FXA-" + sfx, today, null,
                null, new BigDecimal("51.00"), " ")))).isInstanceOf(Errors.RuleViolation.class);
        var bankBefore = gl(bankGl);
        var p1 = Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv1, bank, "ADA", "FXA-" + sfx, today, null, null,
                new BigDecimal("51.00"), "Bank's selling rate on the debit advice (test)")));
        assertThat(p1.amount()).isEqualByComparingTo("5661.00");
        assertThat(p1.currencyCode()).isEqualTo(code);
        assertThat(p1.foreignAmount()).isEqualByComparingTo("111.00");
        assertThat(p1.fxRate()).isEqualByComparingTo("51.00");
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p1.id(), treasurer);
        assertThat(payment(p1.id()).realizedFx()).isEqualByComparingTo("-111.00");
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore.subtract(new BigDecimal("5661.00")));
        assertThat(gl(loss)).isEqualByComparingTo("111.00");
        assertThat(voucher(dv1)[0]).isEqualTo("PAID");

        // 2. the day's approved rate (50.00): no difference
        var dv2 = fxVoucher.apply("FB-");
        var p2 = Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv2, bank, "BANK_DEBIT", "FXB-" + sfx, today, null, null)));
        assertThat(p2.amount()).isEqualByComparingTo("5550.00");
        assertThat(p2.fxRateReason()).isNull();
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p2.id(), treasurer);
        assertThat(payment(p2.id()).realizedFx()).isEqualByComparingTo("0");

        // 3. from the statement: the rate implied by the debit (5,494.50 / 111.00 = 49.50), a gain of 55.50
        var dv3 = fxVoucher.apply("FC-");
        statement(new String[] {"FXC-" + sfx, "ADA DEBIT FOREIGN PAYMENT", "FXC-" + sfx, "5494.50"});
        var suggested = Actors.as(disburser, () -> outside.suggestions(bank, today, today)).stream().filter(x -> ("FXC-" + sfx).equals(x.reference()))
                .findFirst().orElseThrow();
        assertThat(suggested.candidates()).anySatisfy(k -> {
            assertThat(k.dvId()).isEqualTo(dv3);
            assertThat(k.currencyCode()).isEqualTo(code);
            assertThat(k.foreignNet()).isEqualByComparingTo("111.00");
            assertThat(k.matchedOn()).contains("amount");
        });
        var p3 = Actors.as(disburser, () -> outside.request(new OutsidePayments.PaymentInput(dv3, null, "ADA", null, null, line("FXC-" + sfx), null)));
        assertThat(p3.amount()).isEqualByComparingTo("5494.50");
        assertThat(p3.fxRate()).isEqualByComparingTo("49.50");
        assertThat(p3.fxRateReason()).contains("statement debit");
        new WorkflowFixtures(ctx).approve(OutsidePayments.WORKFLOW, p3.id(), treasurer);
        assertThat(payment(p3.id()).realizedFx()).isEqualByComparingTo("55.50");
        assertThat(gl(gain)).isEqualByComparingTo("-55.50");
        assertThat(lineState(line("FXC-" + sfx))[0]).isEqualTo("MATCHED");
        assertThat(gl(apControl)).isEqualByComparingTo("0"); // every payable cleared at its carrying amount
    }

    /** Increment 131, TOR 15.10: a check's History lists the approvals kept under their own request's ID, such as its void after release. */
    @Test
    void aChecksHistoryListsItsVoidAfterReleaseApproval() {
        var c = released(approvedVoucher("2016.00", "HV"), today);
        var v = Actors.as(disburser, () -> voids.request(c.id(), new CheckReleasedVoids.VoidInput("CASHIER", today, null, "Returned uncashed (test)")));
        new WorkflowFixtures(ctx).approve(CheckReleasedVoids.WORKFLOW, v.id(), treasurer);
        var types = List.of("CHK_CHECK", "CHK_SIGN", "CHK_CANCEL", "CHK_STALE", "CHK_FORM_VOID", "CHK_RELEASED_VOID", "CHK_REPRINT");
        var events = Actors.as(preparer, () -> ph.gov.pcso.fas.documents.internal.DocumentHistories.events(ctx, types, List.of(c.id().toString(),
                c.checkNo())));
        assertThat(events).contains("Sent for approval: Void a released check · Disbursing Officer");
        assertThat(events).anySatisfy(e -> assertThat(e).contains("Treasurer approval").contains("approved").contains("Treasurer"));
        assertThat(events).anySatisfy(e -> assertThat(e).startsWith("Approval approved"));

        // the default way of handling a returned check is a setting; until one is approved the placeholder is in force
        var h = handling.inForce();
        assertThat(h.way()).isIn(ReturnedUncashedHandling.VOID_AFTER_RELEASE, ReturnedUncashedHandling.LOST_STALE_REPLACE);
        assertThat(h.otherWay()).isNotEqualTo(h.way());
        var validator = new ReturnedUncashedHandlingValidator();
        assertThat(validator.validate(ReturnedUncashedHandling.KEY, "lost_stale_replace")).isEmpty();
        assertThat(validator.validate(ReturnedUncashedHandling.KEY, "REISSUE")).isNotEmpty();
        assertThat(new OutsidePaymentLinkWindowValidator().validate(OutsidePaymentLinks.WINDOW_KEY, "61")).isNotEmpty();
    }
}
