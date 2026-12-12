package ph.gov.pcso.fas.bankreconciliation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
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
import ph.gov.pcso.fas.cashmanagement.internal.CashTestSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Bank reconciliation (TOR 18) and petty cash (TOR 17) on SQL Server. Banks, statements, accounts and amounts are
 * synthetic test data.
 */
@Tag("TOR-18.1")
@Tag("TOR-18.2")
@Tag("TOR-18.4")
@Tag("TOR-17.1")
@Tag("TOR-17.2")
class BankReconAndPettyCashIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ReconService recon;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long clerk, chief, controller, preparer, sig1, sig2, disburser, treasurer, treasuryOfficer, reconciler, custodian, collector, cashier,
            budgetOfficer, budgetApprover, supplierAdmin, supplierApprover;
    String sfx, expense, apControl, bankGl, equity, pettyGl;
    UUID unit, supplier, bank;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    ApTestSupport ap;
    CashTestSupport cash;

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
        treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        reconciler = user(fx, "Bank Reconciler", "BANK_RECONCILER");
        custodian = user(fx, "Custodian", "PETTY_CASH_CUSTODIAN");
        collector = user(fx, "Collecting Officer", "COLLECTING_OFFICER");
        cashier = user(fx, "Cashier", "CASHIER");
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (BankReconAndPettyCashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            series(fx, "DISBURSEMENT_VOUCHER", List.of("FUND"), "DV-{FUND}-{YYYY}-{SEQ:5}");
            series(fx, "PETTY_CASH_VOUCHER", List.of("FUND"), "PCV-{FUND}-{YYYY}-{SEQ:5}");
            series(fx, "ORDER_OF_PAYMENT", List.of(), "OP-{YYYY}-{SEQ:6}");
            series(fx, "CASH_RECEIPT", List.of(), "AR-{YYYY}-{SEQ:6}");
            series(fx, "DEPOSIT_SLIP", List.of(), "DS-{YYYY}-{SEQ:6}");
            // Same shared account and guard as CashIT, so either test can set the rule up first.
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '1U-CASHIT'").query(Long.class).single() == 0) {
                acct.rule(chief, controller, "COLLECTION", "UNDEPOSITED", "OPERATING", null,
                        acct.account(controller, "1U-CASHIT", "ASSET", null, true, false, null));
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "BR" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5B" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2B" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        bankGl = acct.account(controller, "1B" + sfx, "ASSET", null, true, false, null);
        equity = acct.account(controller, "3B" + sfx, "EQUITY", null, true, false, null);
        pettyGl = acct.account(controller, "1C" + sfx, "ASSET", null, true, false, null);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SB" + sfx, "Synthetic Payee " + sfx,
                "7" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BR" + sfx, "Synthetic Bank", "66" + sfx, "OPERATING", unit, bankGl);
        bank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", "BR" + sfx).query(UUID.class).single();
        new CheckTestSupport(ctx).booklet(preparer, bank, 1, 50, 6);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,BR" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "b" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        ap = new ApTestSupport(ctx);
        cash = new CashTestSupport(ctx);
        fundBank("50000.00");
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private void series(IdentityFixtures fx, String code, List<String> dims, String format) {
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            return;
        }
        new ConfigTestSupport(ctx).series(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"), code,
                code, code, dims, format, AccountingFixtures.EPOCH);
    }

    private void fundBank(String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "F" + sfx, "IN", null, today,
                today, false, "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    private UUID releasedCheck(UUID dv) {
        var checks = new CheckTestSupport(ctx);
        var c = checks.prepare(preparer, dv, bank, today);
        checks.sign(sig1, c, 1);
        checks.sign(sig2, c, 2);
        checks.release(disburser, c, "Payee");
        return c;
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                WHERE a.code = :c""").param("c", code).query(BigDecimal.class).single();
    }

    /** Uploads statement lines, with the opening and closing balances worked out from the bank's running balances (TOR 1.19). */
    private void uploadStatement(String rows) {
        var csv = "bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n" + withBalances(rows);
        var job = Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, "BANK_STATEMENT", "stmt-" + sfx + rows.hashCode() + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).as(() -> Actors.as(reconciler, () -> ImportTestSupport.errors(ctx, job.id()))).isEqualTo("VALIDATED");
        Actors.as(reconciler, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BANK_STATEMENT", job.id(), treasurer);
    }

    /** Adds the opening balance (before the first line) and the closing balance (after the last) to the first line. */
    static String withBalances(String rows) {
        var lines = rows.strip().split("\n");
        var first = lines[0].split(",", -1);
        var last = lines[lines.length - 1].split(",", -1);
        var opening = new BigDecimal(first[7]).subtract(amount(first[6])).add(amount(first[5]));
        var out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            out.append(lines[i]).append(i == 0 ? "," + opening.toPlainString() + "," + last[7] : ",,").append('\n');
        }
        return out.toString();
    }

    private static BigDecimal amount(String v) {
        return v == null || v.isBlank() ? BigDecimal.ZERO : new BigDecimal(v);
    }

    @Test
    void statementMatchesChecksAndDepositsAndReconcilesToZero() {
        // a paid voucher (check 000001 for 11,100) and a deposit of 1,500
        var dv = ap.draft(clerk, "OPERATING", unit, supplier, today, "Repairs " + sfx, "SI-" + sfx, expense, "11100.00");
        ap.submit(clerk, dv, null);
        new WorkflowFixtures(ctx).approve("AP_DV", dv, chief);
        releasedCheck(dv);
        var nature = "NAT_" + sfx;
        new AccountingFixtures(ctx).rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature,
                new AccountingFixtures(ctx).account(controller, "4B" + sfx, "INCOME", null, true, false, null));
        cash.collectAndDeposit(collector, cashier, unit, nature, "1500.00", bank, today);

        var before = Actors.as(reconciler, () -> recon.reconcile(bank, today));
        assertThat(before.outstandingChecks()).extracting(o -> o.checkNo()).containsExactly("000001");
        assertThat(before.depositsInTransitTotal()).isEqualByComparingTo("1500");
        assertThat(before.bankBalance()).isNull(); // no statement yet

        var code = "BR" + sfx;
        uploadStatement(code + "," + today + ",T1-" + sfx + ",Opening funds,,," + "50000.00,50000.00\n"
                + code + "," + today + ",T2-" + sfx + ",Check paid,1,11100.00,,38900.00\n"     // bank drops leading zeros
                + code + "," + today + ",T3-" + sfx + ",Deposit,,,1500.00,40400.00\n"
                + code + "," + today + ",T4-" + sfx + ",Service charge,,50.00,,40350.00\n");

        var lines = Actors.as(reconciler, () -> recon.lines(bank, today, today, null));
        assertThat(lines).filteredOn(l -> "MATCHED".equals(l.status())).extracting(ReconService.LineView::matchKind)
                .containsExactlyInAnyOrder("CHECK", "DEPOSIT");
        var opening = lines.stream().filter(l -> l.bankRef().startsWith("T1-")).findFirst().orElseThrow();
        Actors.as(reconciler, () -> recon.match(opening.id(), "BOOKED", null, "Funding journal F" + sfx));
        assertThatThrownBy(() -> Actors.as(reconciler, () -> recon.match(opening.id(), "BOOKED", null, "again")))
                .isInstanceOf(Errors.Conflict.class);

        var r = Actors.as(reconciler, () -> recon.reconcile(bank, today));
        assertThat(r.outstandingChecks()).isEmpty();
        assertThat(r.depositsInTransit()).isEmpty();
        assertThat(r.bankBalance()).isEqualByComparingTo("40350");
        assertThat(r.bookBalance()).isEqualByComparingTo("40400");
        assertThat(r.unbookedDebits()).singleElement().satisfies(l -> assertThat(l.debit()).isEqualByComparingTo("50"));
        assertThat(r.difference()).isEqualByComparingTo("0");

        // the same bank line uploaded again is a duplicate
        var dup = "bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance\n" + code + "," + today + ",T4-" + sfx
                + ",Service charge again,,50.00,,40300.00\n";
        var job = Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, "BANK_STATEMENT", "dup-" + sfx + ".csv",
                new ByteArrayInputStream(dup.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.duplicateRows()).isEqualTo(1);
    }

    @Test
    @Tag("TOR-1.5")
    void bankChargesAndInterestAreBookedByAnAdjustingJournalThatGoesThroughApproval() {
        var acct = new AccountingFixtures(ctx);
        synchronized (BankReconAndPettyCashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.posting_rule WHERE event_type = 'BANK_RECON' AND status = 'APPROVED'").query(Long.class).single() == 0) {
                acct.rule(chief, controller, "BANK_RECON", "BANK_CHARGES", null, null, acct.account(controller, "5BC-RECON", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "BANK_RECON", "INTEREST_INCOME", null, null, acct.account(controller, "4BI-RECON", "INCOME", null, true, false, null));
            }
        }
        var fx = new IdentityFixtures(ctx);
        var accountant = user(fx, "Reconciling Accountant", "ACCOUNTANT");
        fx.activeGrant(accountant, "BANK_RECONCILER");
        var code = "BR" + sfx;
        uploadStatement(code + "," + today + ",A1-" + sfx + ",Opening funds,,,50000.00,50000.00\n"
                + code + "," + today + ",A2-" + sfx + ",Service charge,,75.00,,49925.00\n"
                + code + "," + today + ",A3-" + sfx + ",Interest earned,,,20.00,49945.00\n");
        var lines = Actors.as(accountant, () -> recon.lines(bank, today, today, null));
        var opening = lines.stream().filter(l -> l.bankRef().startsWith("A1-")).findFirst().orElseThrow();
        Actors.as(accountant, () -> recon.match(opening.id(), "BOOKED", null, "Funding journal F" + sfx));
        var charge = lines.stream().filter(l -> l.bankRef().startsWith("A2-")).findFirst().orElseThrow();
        var interest = lines.stream().filter(l -> l.bankRef().startsWith("A3-")).findFirst().orElseThrow();

        // a charge is a bank debit and interest a credit; an error needs its account; the reconciler alone cannot prepare journals
        assertThatThrownBy(() -> Actors.as(accountant, () -> recon.prepareAdjustment(new ReconService.AdjustmentInput(bank, today,
                List.of(new ReconService.AdjustmentItem(interest.id(), "BANK_CHARGE", null)))))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> recon.prepareAdjustment(new ReconService.AdjustmentInput(bank, today,
                List.of(new ReconService.AdjustmentItem(charge.id(), "ERROR", null)))))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(reconciler, () -> recon.prepareAdjustment(new ReconService.AdjustmentInput(bank, today,
                List.of(new ReconService.AdjustmentItem(charge.id(), "BANK_CHARGE", null)))))).isInstanceOf(Errors.Forbidden.class);

        var adjustment = Actors.as(accountant, () -> recon.prepareAdjustment(new ReconService.AdjustmentInput(bank, today,
                List.of(new ReconService.AdjustmentItem(charge.id(), "BANK_CHARGE", null), new ReconService.AdjustmentItem(interest.id(), "INTEREST", null)))));
        assertThat(adjustment.status()).isEqualTo("PENDING");
        assertThat(adjustment.journalId()).isNull(); // TOR 2.1.16: nothing posts before the approval
        // a second adjustment for the same line is refused while the first is pending
        assertThatThrownBy(() -> Actors.as(accountant, () -> recon.prepareAdjustment(new ReconService.AdjustmentInput(bank, today,
                List.of(new ReconService.AdjustmentItem(charge.id(), "BANK_CHARGE", null)))))).isInstanceOf(Errors.Conflict.class);

        // pending, the items are still not booked; once the chief accountant approves, they are in the book balance
        var pending = Actors.as(accountant, () -> recon.reconcile(bank, today));
        assertThat(pending.unbookedDebits()).extracting(ReconService.LineView::bankRef).contains(charge.bankRef());
        assertThat(pending.unbookedDebits()).filteredOn(l -> l.bankRef().equals(charge.bankRef())).singleElement()
                .satisfies(l -> assertThat(l.adjustingJournalStatus()).isEqualTo("PENDING_APPROVAL"));
        // the preparer cannot approve it; the chief accountant's approval posts it at once, naming both (TOR 2.1.16)
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ReconAdjustments.WORKFLOW, adjustment.id(), accountant)).isInstanceOf(RuntimeException.class);
        new WorkflowFixtures(ctx).approve(ReconAdjustments.WORKFLOW, adjustment.id(), chief);
        var journal = ctx.getBean(ReconAdjustments.class).get(adjustment.id());
        assertThat(journal.status()).isEqualTo("POSTED");
        assertThat(journal.journalNo()).isNotBlank();
        assertThat(jdbc.sql("SELECT CONCAT(status, '|', source_prepared_by, '|', source_approved_by) FROM acct.journal WHERE public_id = :j")
                .param("j", journal.journalId()).query(String.class).single()).isEqualTo("POSTED|" + accountant + "|" + chief);
        var lines2 = jdbc.sql("""
                SELECT a.code, COALESCE(l.debit, 0), COALESCE(l.credit, 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.public_id = :j ORDER BY l.line_no""").param("j", journal.journalId())
                .query((rs, n) -> rs.getString(1) + "|" + rs.getBigDecimal(2).stripTrailingZeros().toPlainString() + "|"
                        + rs.getBigDecimal(3).stripTrailingZeros().toPlainString()).list();
        assertThat(lines2).containsExactly("5BC-RECON|75|0", bankGl + "|0|75", bankGl + "|20|0", "4BI-RECON|0|20");
        var after = Actors.as(accountant, () -> recon.reconcile(bank, today));
        assertThat(after.unbookedDebits()).extracting(ReconService.LineView::bankRef).doesNotContain(charge.bankRef());
        assertThat(after.unbookedCredits()).extracting(ReconService.LineView::bankRef).doesNotContain(interest.bankRef());
        assertThat(after.bankBalance()).isEqualByComparingTo("49945");
        assertThat(after.bookBalance()).isEqualByComparingTo("49945");
        assertThat(after.difference()).isEqualByComparingTo("0");
        assertThat(Actors.as(accountant, () -> recon.lines(bank, today, today, null))).filteredOn(l -> l.bankRef().equals(charge.bankRef())).singleElement()
                .satisfies(l -> {
                    assertThat(l.adjustingKind()).isEqualTo("BANK_CHARGE");
                    assertThat(l.adjustingJournalNo()).isNotBlank();
                });
    }

    /** TOR 1.14: on a foreign-currency account the adjusting journal keeps the statement's currency, booked in pesos at the approved rate. */
    @Test
    @Tag("TOR-1.14")
    void bankChargesOnAForeignCurrencyAccountAreBookedInItsCurrencyAtTheApprovedRate() {
        var acct = new AccountingFixtures(ctx);
        synchronized (BankReconAndPettyCashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.posting_rule WHERE event_type = 'BANK_RECON' AND status = 'APPROVED'").query(Long.class).single() == 0) {
                acct.rule(chief, controller, "BANK_RECON", "BANK_CHARGES", null, null, acct.account(controller, "5BC-RECON", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "BANK_RECON", "INTEREST_INCOME", null, null, acct.account(controller, "4BI-RECON", "INCOME", null, true, false, null));
            }
        }
        var ids = new IdentityFixtures(ctx);
        var accountant = user(ids, "Reconciling Accountant", "ACCOUNTANT");
        ids.activeGrant(accountant, "BANK_RECONCILER");
        var n = System.nanoTime();
        var code = "W" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        while (jdbc.sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            n++;
            code = "W" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        }
        var cur = code;
        acct.currency(accountant, cur, "Test dollar", 2);
        acct.rate(accountant, chief, cur, today, "50.00", "Reference rate (test)");
        // revaluation rules for the test currency, so a later fund-wide revaluation by another test can revalue it
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_GAIN", "OPERATING", cur, acct.account(controller, "4WG" + sfx, "INCOME", null, true, false, null));
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_LOSS", "OPERATING", cur, acct.account(controller, "5WL" + sfx, "EXPENSE", null, true, false, null));
        var fxGl = acct.account(controller, "1W" + sfx, "ASSET", null, true, false, null);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BW" + sfx, "Synthetic Bank", "67" + sfx, "OPERATING", unit, fxGl, cur);
        var fxBank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", "BW" + sfx).query(UUID.class).single();
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "FW" + sfx, "IN", null, today, today, false,
                "Funding in " + cur, List.of(new PostingApi.Line(fxGl, "OPERATING", unit, new BigDecimal("50000.00"), null, null, null, null,
                        new PostingApi.Foreign(cur, new BigDecimal("1000.00"), BigDecimal.ZERO, new BigDecimal("50"))),
                        new PostingApi.Line(equity, "OPERATING", unit, null, new BigDecimal("50000.00"), null, null, null))))));
        // the statement is in the account's currency
        uploadStatement("BW" + sfx + "," + today + ",W1-" + sfx + ",Opening funds,,,1000.00,1000.00\n"
                + "BW" + sfx + "," + today + ",W2-" + sfx + ",Service charge,,1.50,,998.50\n"
                + "BW" + sfx + "," + today + ",W3-" + sfx + ",Interest earned,,,0.40,998.90\n");
        var lines = Actors.as(accountant, () -> recon.lines(fxBank, today, today, null));
        Actors.as(accountant, () -> recon.match(lines.stream().filter(l -> l.bankRef().startsWith("W1-")).findFirst().orElseThrow().id(), "BOOKED", null,
                "Funding journal FW" + sfx));
        var charge = lines.stream().filter(l -> l.bankRef().startsWith("W2-")).findFirst().orElseThrow();
        var interest = lines.stream().filter(l -> l.bankRef().startsWith("W3-")).findFirst().orElseThrow();

        // no date given: dated the statement date, at the approved rate of 50.00 (1.50 = 75.00, 0.40 = 20.00)
        var adjustment = Actors.as(accountant, () -> recon.prepareAdjustment(new ReconService.AdjustmentInput(fxBank, null,
                List.of(new ReconService.AdjustmentItem(charge.id(), "BANK_CHARGE", null), new ReconService.AdjustmentItem(interest.id(), "INTEREST", null)))));
        assertThat(adjustment.postingDate()).isEqualTo(today);
        // the approval posts it at once (TOR 2.1.16)
        new WorkflowFixtures(ctx).approve(ReconAdjustments.WORKFLOW, adjustment.id(), chief);
        var journal = ctx.getBean(ReconAdjustments.class).get(adjustment.id());
        assertThat(journal.status()).isEqualTo("POSTED");
        var posted = jdbc.sql("""
                SELECT a.code, COALESCE(l.debit, 0), COALESCE(l.credit, 0), l.fc_currency, l.fc_debit, l.fc_credit, l.fx_rate FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.public_id = :j ORDER BY l.line_no""").param("j", journal.journalId())
                .query((rs, i) -> rs.getString(1) + "|" + rs.getBigDecimal(2).stripTrailingZeros().toPlainString() + "|"
                        + rs.getBigDecimal(3).stripTrailingZeros().toPlainString() + (rs.getString(4) == null ? "" : "|" + rs.getString(4).trim() + "|"
                        + rs.getBigDecimal(5).stripTrailingZeros().toPlainString() + "|" + rs.getBigDecimal(6).stripTrailingZeros().toPlainString() + "|"
                        + rs.getBigDecimal(7).stripTrailingZeros().toPlainString())).list();
        assertThat(posted).containsExactly("5BC-RECON|75|0", fxGl + "|0|75|" + cur + "|0|1.5|50", fxGl + "|20|0|" + cur + "|0.4|0|50", "4BI-RECON|0|20");

        // approved, the book balance in the currency agrees with the statement
        var after = Actors.as(accountant, () -> recon.reconcile(fxBank, today));
        assertThat(after.unbookedDebits()).isEmpty();
        assertThat(after.unbookedCredits()).isEmpty();
        assertThat(after.bankBalance()).isEqualByComparingTo("998.90");
        assertThat(after.bookBalance()).isEqualByComparingTo("998.90");
        assertThat(after.difference()).isEqualByComparingTo("0");
    }

    @Test
    @Tag("MP-6.3-07")
    void ambiguousDepositsWaitWrongMatchesAreUndoneAndAReviewedReconciliationClosesItsLines() {
        // two deposits of 1,500: the bank's 1,500 credit is not matched to either by itself
        var nature = "NAU_" + sfx;
        new AccountingFixtures(ctx).rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature,
                new AccountingFixtures(ctx).account(controller, "4U" + sfx, "INCOME", null, true, false, null));
        cash.collectAndDeposit(collector, cashier, unit, nature, "1500.00", bank, today);
        cash.collectAndDeposit(collector, cashier, unit, nature, "1500.00", bank, today);
        var code = "BR" + sfx;
        // a statement whose running balance does not follow from its lines is refused (TOR 1.19)
        var misprinted = "bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n"
                + code + "," + today + ",U1-" + sfx + ",Opening funds,,,50000.00,50000.00,0.00,51600.00\n"
                + code + "," + today + ",U2-" + sfx + ",Deposit,,,1500.00,51500.00,,\n"
                + code + "," + today + ",U3-" + sfx + ",Interest,,,10.00,51600.00,,\n";   // the bank's balance column is off by 90
        var refused = Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, "BANK_STATEMENT", "bad-" + sfx + ".csv",
                new ByteArrayInputStream(misprinted.getBytes(StandardCharsets.UTF_8))));
        assertThat(refused.status()).isEqualTo("HAS_ERRORS");
        assertThat(Actors.as(reconciler, () -> ImportTestSupport.errors(ctx, refused.id()))).contains("does not follow from the previous balance");
        uploadStatement(code + "," + today + ",U1-" + sfx + ",Opening funds,,,50000.00,50000.00\n"
                + code + "," + today + ",U2-" + sfx + ",Deposit,,,1500.00,51500.00\n"
                + code + "," + today + ",U3-" + sfx + ",Interest,,,10.00,51510.00\n");
        // a book entry of 90 out of the bank account that the bank does not show: an unexplained difference
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "ADJUST", "X" + sfx, "IN", null, today, today, false,
                "Unexplained entry", List.of(new PostingApi.Line(expense, "OPERATING", unit, new BigDecimal("90.00"), null, null, null, null),
                        new PostingApi.Line(bankGl, "OPERATING", unit, null, new BigDecimal("90.00"), null, null, null))))));
        var lines = Actors.as(reconciler, () -> recon.lines(bank, today, today, null));
        var credit = lines.stream().filter(l -> l.bankRef().startsWith("U2-")).findFirst().orElseThrow();
        assertThat(credit.status()).isEqualTo("UNMATCHED");
        var opening = lines.stream().filter(l -> l.bankRef().startsWith("U1-")).findFirst().orElseThrow();
        Actors.as(reconciler, () -> recon.match(opening.id(), "BOOKED", null, "Funding journal F" + sfx));

        // a match to the wrong deposit is undone with a reason; the deposit is in transit again
        var transit = Actors.as(reconciler, () -> recon.reconcile(bank, today)).depositsInTransit();
        assertThat(transit).hasSize(2);
        Actors.as(reconciler, () -> recon.match(credit.id(), "DEPOSIT", transit.get(1).depositId(), "chosen"));
        assertThat(Actors.as(reconciler, () -> recon.reconcile(bank, today)).depositsInTransit()).hasSize(1);
        assertThatThrownBy(() -> Actors.as(reconciler, () -> recon.unmatch(credit.id(), " "))).isInstanceOf(Errors.RuleViolation.class);
        var undone = Actors.as(reconciler, () -> recon.unmatch(credit.id(), "Wrong deposit: the slip number is " + transit.get(0).depositNo()));
        assertThat(undone.status()).isEqualTo("UNMATCHED");
        assertThat(Actors.as(reconciler, () -> recon.reconcile(bank, today)).depositsInTransit()).hasSize(2);
        Actors.as(reconciler, () -> recon.match(credit.id(), "DEPOSIT", transit.get(0).depositId(), "slip " + transit.get(0).depositNo()));

        // the reconciliation is kept and reviewed by someone else; its difference must be explained first
        var r = Actors.as(reconciler, () -> recon.reconcile(bank, today));
        assertThat(r.difference()).isEqualByComparingTo("90");
        assertThatThrownBy(() -> Actors.as(reconciler, () -> recon.submit(bank, today, null))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("explain");
        var kept = Actors.as(reconciler, () -> recon.submit(bank, today, "Entry of 90 under investigation; confirmed with the bank by phone"));
        assertThat(kept.difference()).isEqualByComparingTo("90");
        assertThat(kept.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> Actors.as(reconciler, () -> recon.submit(bank, today, "again"))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ReconRecords.WORKFLOW, kept.id(), reconciler))
                .isInstanceOf(ph.gov.pcso.fas.shared.error.DomainException.class);
        new WorkflowFixtures(ctx).approve(ReconRecords.WORKFLOW, kept.id(), chief);
        var history = Actors.as(reconciler, () -> recon.history(bank));
        assertThat(history).singleElement().satisfies(h -> {
            assertThat(h.status()).isEqualTo("APPROVED");
            assertThat(h.decidedBy()).isEqualTo("Chief Accountant");
        });
        var statement = Actors.as(reconciler, () -> recon.kept(kept.id())).statement();
        assertThat(statement.depositsInTransit()).singleElement().satisfies(d -> assertThat(d.depositId()).isEqualTo(transit.get(1).depositId()));

        // completed: its lines cannot be unmatched, and the next reconciliation must be later
        assertThatThrownBy(() -> Actors.as(reconciler, () -> recon.unmatch(credit.id(), "late correction"))).isInstanceOf(Errors.Conflict.class)
                .hasMessageContaining("completed");
        assertThatThrownBy(() -> Actors.as(reconciler, () -> recon.submit(bank, today, "again"))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("after");
        assertThatThrownBy(() -> Actors.as(clerk, () -> recon.history(bank))).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void pettyCashBalanceAndReplenishment() {
        var payee = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "PC" + sfx, "Custodian " + sfx,
                "6" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        var fund = cash.pettyCashFund(treasurer, "PCF" + sfx, unit, custodian, payee, pettyGl, "5000.00");
        cash.pcv(custodian, fund, "Messenger", "Courier fees", expense, "1200.00");
        cash.pcv(custodian, fund, "Hardware store", "Light bulbs", expense, "800.00");
        assertThat(cash.balance(custodian, fund)).isEqualByComparingTo("3000");
        assertThatThrownBy(() -> cash.pcv(custodian, fund, "Too much", "x", expense, "3000.01"))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PETTY_CASH_SHORT");
        assertThatThrownBy(() -> cash.pcv(clerk, fund, "Not the custodian", "x", expense, "1.00")).isInstanceOf(Errors.Forbidden.class);

        // Cash Disbursement Record and Report of Cash Disbursed (TOR 10.1.14(13), (5))
        assertThat(cash.disbursementRecord(custodian, "PCF" + sfx, today, today)).hasSize(2)
                .allSatisfy(r -> assertThat(r).startsWith("PCV-")).extracting(r -> r.substring(r.lastIndexOf('|') + 1)).containsExactly("1200", "2000");
        assertThat(cash.cashDisbursed(custodian, "PCF" + sfx, today, today)).containsExactly(expense + "|2|2000");

        var dv = cash.replenish(custodian, fund);
        assertThat(cash.balance(custodian, fund)).isEqualByComparingTo("3000"); // still pending until paid
        new WorkflowFixtures(ctx).approve("AP_DV", dv, chief);
        assertThat(gl(expense)).isEqualByComparingTo("2000"); // the expenses are recognized on the replenishment voucher
        releasedCheck(dv);
        assertThat(cash.balance(custodian, fund)).isEqualByComparingTo("5000");
        assertThat(cash.statuses(custodian, fund)).containsOnly("REPLENISHED");
    }
}
