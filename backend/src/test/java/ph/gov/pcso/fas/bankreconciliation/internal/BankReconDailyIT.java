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
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Bank reconciliation, TOR 18.1–18.4 (increment 120) on SQL Server: the daily run over every account with the day's
 * checks issued, released and cleared and the outstanding checks list; statement schedules and late files; investment
 * statements uploaded after a checker approves them; downloads of several accounts in PCSO's format. Synthetic data.
 */
@Tag("TOR-18.1")
@Tag("TOR-18.2")
@Tag("TOR-18.3")
@Tag("TOR-18.4")
class BankReconDailyIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    DailyReconciliation daily;
    @Autowired
    StatementSchedules schedules;
    @Autowired
    InvestmentStatements investments;
    @Autowired
    TransactionDownload downloads;
    @Autowired
    ReconService recon;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ConfigLookup config;

    long clerk, chief, controller, preparer, sig1, sig2, disburser, treasurer, treasuryOfficer, reconciler, budgetOfficer, budgetApprover,
            supplierAdmin, supplierApprover;
    String sfx, code, code2, expense, apControl, bankGl, bankGl2, equity;
    UUID unit, supplier, bank, bank2;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    ApTestSupport ap;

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
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'DISBURSEMENT_VOUCHER'").query(Long.class).single() == 0) {
                new ConfigTestSupport(ctx).series(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"),
                        "DISBURSEMENT_VOUCHER", "DISBURSEMENT_VOUCHER", "DISBURSEMENT_VOUCHER", List.of("FUND"), "DV-{FUND}-{YYYY}-{SEQ:5}",
                        AccountingFixtures.EPOCH);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        code = "BD" + sfx;
        code2 = "BE" + sfx;
        unit = new OrgFixtures(ctx).unit(chief, "BD" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5D" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2D" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        bankGl = acct.account(controller, "1D" + sfx, "ASSET", null, true, false, null);
        bankGl2 = acct.account(controller, "1E" + sfx, "ASSET", null, true, false, null);
        equity = acct.account(controller, "3D" + sfx, "EQUITY", null, true, false, null);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SD" + sfx, "Synthetic Payee " + sfx,
                "8" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, code, "Synthetic Bank", "77" + sfx, "OPERATING", unit, bankGl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, code2, "Synthetic Bank", "78" + sfx, "OPERATING", unit, bankGl2);
        bank = id(code);
        bank2 = id(code2);
        new CheckTestSupport(ctx).booklet(preparer, bank, 1, 50, 6);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,BD" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "bd" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        ap = new ApTestSupport(ctx);
        fund(bankGl, "50000.00");
    }

    private UUID id(String c) {
        return jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", c).query(UUID.class).single();
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private void fund(String gl, String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "FD" + gl, "IN", null, today,
                today, false, "Funding", List.of(new PostingApi.Line(gl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    private UUID releasedCheck(String particulars, String amount) {
        var dv = ap.draft(clerk, "OPERATING", unit, supplier, today, particulars + " " + sfx, "SI-" + particulars.hashCode() + sfx, expense, amount);
        ap.submit(clerk, dv, null);
        new WorkflowFixtures(ctx).approve("AP_DV", dv, chief);
        var checks = new CheckTestSupport(ctx);
        var c = checks.prepare(preparer, dv, bank, today);
        checks.sign(sig1, c, 1);
        checks.sign(sig2, c, 2);
        checks.release(disburser, c, "Payee");
        return c;
    }

    private void upload(String type, String workflow, String csv) {
        var job = Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, type, type + sfx + csv.hashCode() + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).as(() -> Actors.as(reconciler, () -> ImportTestSupport.errors(ctx, job.id()))).isEqualTo("VALIDATED");
        Actors.as(reconciler, () -> ImportTestSupport.submit(ctx, job.id()));
        // TOR 18.2: the uploader cannot be the checker; nothing is loaded before the approval
        assertThat(jdbc.sql("SELECT COUNT(*) FROM brec.investment_statement_line WHERE import_job = :j").param("j", job.id().toString())
                .query(Long.class).single()).isZero();
        new WorkflowFixtures(ctx).approve(workflow, job.id(), treasurer);
    }

    private DailyReconciliation.AccountDay row(DailyReconciliation.RunDetail detail, String bankCode) {
        return detail.accounts().stream().filter(a -> bankCode.equals(a.bankAccountCode())).findFirst().orElseThrow();
    }

    @Test
    void theDailyRunComparesChecksIssuedReleasedAndClearedReconcilesAndKeepsTheOutstandingList() {
        releasedCheck("Repairs", "11100.00");
        releasedCheck("Supplies", "2000.00");
        upload("BANK_STATEMENT", "IMPORT_BANK_STATEMENT", DailyReconTestSupport.HEADER
                + code + "," + today + ",D1-" + sfx + ",Opening funds,,,50000.00,50000.00,0.00,38900.00\n"
                + code + "," + today + ",D2-" + sfx + ",Check paid,1,11100.00,,38900.00,,\n");
        var opening = Actors.as(reconciler, () -> recon.lines(bank, today, today, null)).stream().filter(l -> l.bankRef().startsWith("D1-")).findFirst()
                .orElseThrow();
        Actors.as(reconciler, () -> recon.match(opening.id(), "BOOKED", null, "Funding journal"));

        var first = Actors.as(reconciler, () -> daily.run(today));
        assertThat(first.accountCount()).isGreaterThanOrEqualTo(2); // every account, ours among them
        var second = Actors.as(reconciler, () -> daily.run(today));
        var detail = Actors.as(reconciler, () -> daily.detail(second.id(), null));
        var ours = row(detail, code);
        assertThat(ours.issuedCount()).isEqualTo(2);
        assertThat(ours.issuedAmount()).isEqualByComparingTo("13100");
        assertThat(ours.releasedCount()).isEqualTo(2);
        assertThat(ours.clearedCount()).isEqualTo(1);
        assertThat(ours.clearedAmount()).isEqualByComparingTo("11100");
        assertThat(ours.outstandingCount()).isEqualTo(1);
        assertThat(ours.outstandingAmount()).isEqualByComparingTo("2000");
        assertThat(ours.statementBalance()).isEqualByComparingTo("38900");
        assertThat(ours.bookBalance()).isEqualByComparingTo("36900");
        assertThat(ours.difference()).isEqualByComparingTo("0");
        assertThat(ours.status()).isEqualTo("RECONCILED");
        // the other account has no statement: flagged, not reconciled
        assertThat(row(detail, code2).status()).isEqualTo("NO_STATEMENT");
        assertThat(detail.funds()).anySatisfy(f -> assertThat(f.fundCode()).isEqualTo("OPERATING"));
        // the day's outstanding checks list of the account, and as CSV
        var list = Actors.as(reconciler, () -> daily.outstanding(second.id(), bank));
        assertThat(list).singleElement().satisfies(o -> {
            assertThat(o.checkNo()).isEqualTo("000002");
            assertThat(o.amount()).isEqualByComparingTo("2000");
            assertThat(o.daysOutstanding()).isZero();
        });
        assertThat(new String(Actors.as(reconciler, () -> daily.outstandingCsv(second.id(), bank)), StandardCharsets.UTF_8))
                .startsWith("Bank account,Fund,Currency,Check no.").contains(code + ",OPERATING,PHP,000002");
        // the later run of the day is the current one; the earlier is kept
        assertThat(Actors.as(reconciler, () -> daily.runs(today, today, false))).extracting(DailyReconciliation.RunView::id).contains(first.id(), second.id());
        assertThat(Actors.as(reconciler, () -> daily.runs(today, today, true))).extracting(DailyReconciliation.RunView::id).containsExactly(second.id());
        // review (TOR 18.4): not by the reconciler, not a replaced run, remarks needed while accounts are not reconciled
        assertThatThrownBy(() -> Actors.as(reconciler, () -> daily.review(second.id(), "ok"))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> Actors.as(treasurer, () -> daily.review(first.id(), "ok"))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(treasurer, () -> daily.review(second.id(), null))).isInstanceOf(Errors.RuleViolation.class);
        var reviewed = Actors.as(treasurer, () -> daily.review(second.id(), "Accounts without statements followed up with the banks"));
        assertThat(reviewed.reviewedBy()).isNotNull();
    }

    @Test
    void schedulesAreApprovedByAnotherPersonAndALateFileIsFlagged() {
        var everyDay = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
        assertThatThrownBy(() -> Actors.as(reconciler, () -> schedules.propose(new StatementSchedules.ScheduleInput(bank, "BANK_STATEMENT", "WEEKLY",
                List.of(), null, 0, today.minusDays(10), true, "no days")))).isInstanceOf(Errors.RuleViolation.class);
        var s = Actors.as(reconciler, () -> schedules.propose(new StatementSchedules.ScheduleInput(bank, "BANK_STATEMENT", "WEEKLY", everyDay, null, 0,
                today.minusDays(10), true, "Statement every day (synthetic)")));
        assertThat(s.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> Actors.as(reconciler, () -> schedules.propose(new StatementSchedules.ScheduleInput(bank, "BANK_STATEMENT", "DAILY", null,
                null, 1, today, true, "again")))).isInstanceOf(Errors.Conflict.class);
        var self = new IdentityFixtures(ctx).user("Reviewer Reconciler");
        new IdentityFixtures(ctx).activeGrant(self, "BANK_RECONCILER");
        new IdentityFixtures(ctx).activeGrant(self, "TREASURER");
        var mine = Actors.as(self, () -> schedules.propose(new StatementSchedules.ScheduleInput(bank2, "BANK_STATEMENT", "DAILY", null, null, 1, today,
                true, "mine")));
        assertThatThrownBy(() -> Actors.as(self, () -> schedules.decide(mine.id(), true, null))).isInstanceOf(Errors.RuleViolation.class);
        var approved = Actors.as(treasurer, () -> schedules.decide(s.id(), true, null));
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.description()).startsWith("Every Monday");

        // no statement yet: the file of yesterday is late (grace 0)
        assertThat(schedules.lateFiles(today)).anySatisfy(l -> {
            assertThat(l.bankAccountCode()).isEqualTo(code);
            assertThat(l.expectedFor()).isEqualTo(today.minusDays(1));
        });
        // a statement of three days ago: yesterday's file is late, today's is awaited
        var d3 = today.minusDays(3);
        upload("BANK_STATEMENT", "IMPORT_BANK_STATEMENT", DailyReconTestSupport.HEADER
                + code + "," + d3 + ",L1-" + sfx + ",Opening funds,,,50000.00,50000.00,0.00,50000.00\n");
        var y = Actors.as(reconciler, () -> daily.run(today.minusDays(1)));
        assertThat(row(Actors.as(reconciler, () -> daily.detail(y.id(), null)), code).status()).isEqualTo("STATEMENT_LATE");
        var t = Actors.as(reconciler, () -> daily.run(today));
        var ours = row(Actors.as(reconciler, () -> daily.detail(t.id(), null)), code);
        assertThat(ours.status()).isEqualTo("AWAITING_FILE");
        assertThat(ours.expectedFile()).isTrue();
        assertThat(daily.openDifferences()).anySatisfy(i -> assertThat(i.text()).startsWith(code + " on " + today));
    }

    @Test
    void investmentStatementsAreLoadedAfterTheCheckerAndComparedWithTheInvestmentsOnFile() {
        var placed = today.minusMonths(1);
        insertInvestment("TD-A" + sfx, "1000000.00", "5.000000", placed, today.plusMonths(2));
        insertInvestment("TD-B" + sfx, "2000000.00", "6.000000", placed, today.plusMonths(3));
        insertInvestment("TD-C" + sfx, "300000.00", "4.500000", placed, today.plusMonths(4));
        var csv = DailyReconTestSupport.INVESTMENT_HEADER
                + code + "," + today + ",I1-" + sfx + ",TD-A" + sfx + ",Time deposit,1000000.00,4109.59,0.00,5.000000," + today.plusMonths(2) + "\n"
                + code + "," + today + ",I2-" + sfx + ",td-b" + sfx + ",Time deposit,2000000.00,9863.01,0.00,6.250000," + today.plusMonths(3) + "\n"
                + code + "," + today + ",I3-" + sfx + ",TD-X" + sfx + ",Time deposit,250000.00,0.00,0.00,5.000000,\n";
        upload("INVESTMENT_STATEMENT", "IMPORT_INVESTMENT_STATEMENT", csv);
        var c = Actors.as(reconciler, () -> investments.compare(bank, today));
        assertThat(c.statementDate()).isEqualTo(today);
        assertThat(c.agree()).isEqualTo(1);
        assertThat(c.differ()).isEqualTo(1);
        assertThat(c.notOnFile()).isEqualTo(1);
        assertThat(c.lines()).filteredOn(l -> "DIFFERS".equals(l.status())).singleElement()
                .satisfies(l -> assertThat(l.note()).contains("rate 6.25% per bank, 6% on file"));
        assertThat(c.unreported()).extracting(InvestmentStatements.Unreported::reference).containsExactly("TD-C" + sfx);
        // the identical file is refused outright; the bank resending the lines with other wording: every line a duplicate
        assertThatThrownBy(() -> Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, "INVESTMENT_STATEMENT", "same" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))))).isInstanceOf(Errors.Conflict.class);
        var resent = csv.replace(",Time deposit,", ",Time deposit (resent),");
        var job = Actors.as(reconciler, () -> ImportTestSupport.upload(ctx, "INVESTMENT_STATEMENT", "dup" + sfx + ".csv",
                new ByteArrayInputStream(resent.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.duplicateRows()).isEqualTo(3);
    }

    private void insertInvestment(String ref, String face, String rate, LocalDate placed, LocalDate matures) {
        var bankId = jdbc.sql("SELECT id FROM cash.bank_account WHERE public_id = :p").param("p", bank).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO cash.investment (public_id, kind, issuer, reference, bank_account_id, fund_code, face_value, cost, annual_rate, placed_on,
                    matures_on, status, prepared_by, prepared_at, decided_by)
                VALUES (NEWID(), 'TIME_DEPOSIT', 'Synthetic Bank', :r, :b, 'OPERATING', :f, :f, :rate, :p, :m, 'ACTIVE', :by, SYSUTCDATETIME(), :ap)""")
                .param("r", ref).param("b", bankId).param("f", new BigDecimal(face)).param("rate", new BigDecimal(rate)).param("p", placed)
                .param("m", matures).param("by", treasuryOfficer).param("ap", treasurer).update();
    }

    @Test
    void bankTransactionsOfSeveralAccountsDownloadInPcsosFormat() {
        fund(bankGl2, "1000.00");
        upload("BANK_STATEMENT", "IMPORT_BANK_STATEMENT", DailyReconTestSupport.HEADER
                + code + "," + today + ",X1-" + sfx + ",Opening funds,,,50000.00,50000.00,0.00,49990.00\n"
                + code + "," + today + ",X2-" + sfx + ",\"Charge, monthly\",,10.00,,49990.00,,\n"
                + code2 + "," + today + ",Y1-" + sfx + ",Opening funds,,,1000.00,1000.00,0.00,1000.00\n");
        synchronized (BankReconDailyIT.class) {
            if (config.effective(TransactionDownload.KEY, today).isEmpty()) {
                var built = Actors.as(reconciler, () -> downloads.format());
                assertThat(built.source()).isEqualTo("BUILT_IN");
                new ConfigTestSupport(ctx).approved(user(new IdentityFixtures(ctx), "Config Maker", "CONFIG_MAKER"),
                        user(new IdentityFixtures(ctx), "Config Approver", "CONFIG_APPROVER"), TransactionDownload.KEY, BankReconPlaceholders.PCSO_FORMAT,
                        AccountingFixtures.EPOCH);
            }
        }
        var use = Actors.as(reconciler, () -> downloads.format());
        assertThat(use.source()).isEqualTo("APPROVED");
        var file = new String(Actors.as(reconciler, () -> downloads.download(new TransactionDownload.DownloadInput(List.of(bank, bank2), today, today))),
                StandardCharsets.UTF_8);
        var rows = file.split("\r\n");
        assertThat(rows[0]).isEqualTo("FUND,BANK,ACCT NO (LAST 4),TRANS DATE,BANK REF NO,CHECK NO,PARTICULARS,WITHDRAWAL,DEPOSIT,BALANCE,RECON STATUS");
        assertThat(rows).hasSize(4);
        var mmddyyyy = String.format("%02d/%02d/%d", today.getMonthValue(), today.getDayOfMonth(), today.getYear());
        assertThat(rows[2]).contains(mmddyyyy).contains("\"Charge, monthly\"").contains(",10.00,");
        assertThat(rows[3]).startsWith("OPERATING,Synthetic Bank,");
        assertThat(Csv.cell("=SUM(A1)")).isEqualTo("'=SUM(A1)"); // a formula in the bank's narration is neutralised
        if (("77" + sfx).length() > 4) {
            assertThat(file).doesNotContain("77" + sfx); // never the full account number
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'BANK_TRANSACTIONS_DOWNLOADED' AND transaction_ref LIKE :c")
                .param("c", "%" + code + "%").query(Long.class).single()).isPositive();
        assertThatThrownBy(() -> Actors.as(reconciler, () -> downloads.download(new TransactionDownload.DownloadInput(List.of(), today, today))))
                .isInstanceOf(Errors.RuleViolation.class);
    }
}
