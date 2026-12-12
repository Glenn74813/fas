package ph.gov.pcso.fas.checkmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
 * Increment 93: manual checks with levels by amount, assignment rules, the funds hard stop with earmarks and its log,
 * concurrent preparers, batches, print runs and reprints, bank interface profiles and positive pay (TOR 15.9, 15.11,
 * 15.13-15.15, 15.18, 15.19). Amounts, accounts and layouts are synthetic test data.
 */
@Tag("TOR-15.9")
@Tag("TOR-15.11")
@Tag("TOR-15.13")
@Tag("TOR-15.14")
@Tag("TOR-15.15")
@Tag("TOR-15.18")
@Tag("TOR-15.19")
class CheckPreparationIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CheckService checks;
    @Autowired
    ManualChecks manual;
    @Autowired
    CheckAssignmentRules rules;
    @Autowired
    CheckBatches batches;
    @Autowired
    CheckPrinting printing;
    @Autowired
    BankInterfaces interfaces;
    @Autowired
    PositivePay positivePay;
    @Autowired
    CheckControls controls;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long clerk, chief, controller, preparer, preparer2, sig1, sig2, disburser, treasurer, treasuryOfficer, budgetOfficer, budgetApprover, reconciler;
    String sfx, expense, bankGl, bankGl2, equity;
    UUID unit, supplier, bank, bank2, unitInternal;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    ApTestSupport ap;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        preparer = user(fx, "Check Preparer", "CHECK_PREPARER");
        preparer2 = user(fx, "Second Check Preparer", "CHECK_PREPARER");
        sig1 = user(fx, "Signatory One", "CHECK_SIGNATORY_1");
        sig2 = user(fx, "Signatory Two", "CHECK_SIGNATORY_2");
        disburser = user(fx, "Disbursing Officer", "DISBURSING_OFFICER");
        treasurer = user(fx, "Treasurer", "TREASURER");
        treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        reconciler = user(fx, "Bank Reconciler", "BANK_RECONCILER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var year = today.getYear();
        synchronized (PayablesAndChecksIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", year).query(Long.class).single() == 0) {
                acct.year(chief, year);
                acct.openYear(chief, year);
            }
            onceForTheDatabase(fx, acct);
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "AQ" + sfx, AccountingFixtures.EPOCH);
        unitInternal = unit;
        expense = acct.account(controller, "5Q" + sfx, "EXPENSE", null, true, false, null);
        var apControl = acct.account(controller, "2Q" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        bankGl = acct.account(controller, "1Q" + sfx, "ASSET", null, true, false, null);
        bankGl2 = acct.account(controller, "1R" + sfx, "ASSET", null, true, false, null);
        equity = acct.account(controller, "3Q" + sfx, "EQUITY", null, true, false, null);
        supplier = new SupplierFixtures(ctx).supplier(user(fx, "Supplier Admin", "SUPPLIER_ADMIN"), user(fx, "Supplier Approver", "SUPPLIER_APPROVER"),
                "SQ" + sfx, "Synthetic Payee " + sfx, "7" + String.format("%08d", Long.parseLong(sfx)) + "00000", PayablesAndChecksIT.TAX_CATEGORY, apControl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BQ" + sfx, "Synthetic Bank", "66" + sfx, "OPERATING", unit, bankGl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BR" + sfx, "Synthetic Bank", "67" + sfx, "OPERATING", unit, bankGl2);
        bank = bankId("BQ" + sfx);
        bank2 = bankId("BR" + sfx);
        Actors.as(preparer, () -> checks.registerBooklet(bank, 1, 100, 6));
        Actors.as(preparer, () -> checks.registerBooklet(bank2, 501, 600, 6));
        loadBudget("50000000.00");
        ap = new ApTestSupport(ctx);
    }

    private UUID bankId(String code) {
        return jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private void onceForTheDatabase(IdentityFixtures fx, AccountingFixtures acct) {
        var lookup = ctx.getBean(ConfigLookup.class);
        if (lookup.effective("ap.withholding-taxes", AccountingFixtures.EPOCH).isPresent()) {
            return;
        }
        var maker = user(fx, "Config Maker", "CONFIG_MAKER");
        var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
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
        acct.rule(chief, controller, "CHECK", "STALE", null, null, acct.account(controller, PayablesAndChecksIT.STALE_ACCOUNT, "LIABILITY", null, true, false, null));
    }

    private void loadBudget(String amount) {
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,AQ" + sfx + "," + expense + "," + amount + "\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "q" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
    }

    private void fund(String gl, String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "Q" + sfx + gl + amount + System.nanoTime(), "IN",
                null, today, today, false, "Funding", List.of(new PostingApi.Line(gl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    private void drain(String gl, String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "BANK_CHARGE", "D" + sfx + System.nanoTime(), "OUT",
                null, today, today, false, "Bank debit", List.of(new PostingApi.Line(equity, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(gl, "OPERATING", unit, null, a, null, null, null))))));
    }

    private int invoice = 0;

    /** An approved voucher; the net is 99.107...% of the gross (1% withheld on the amount net of VAT). */
    private UUID voucher(String gross) {
        var id = ap.draft(clerk, "OPERATING", unit, supplier, today, "Supplies " + sfx, "SQ-" + sfx + "-" + (++invoice), expense, gross);
        ap.submit(clerk, id, null);
        new WorkflowFixtures(ctx).approve("AP_DV", id, chief);
        return id;
    }

    private long refusals(String stage) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM chk.funds_refusal r JOIN cash.bank_account b ON b.id = r.bank_account_id WHERE b.code LIKE :c AND r.stage = :s""")
                .param("c", "B_" + sfx).param("s", stage).query(Long.class).single();
    }

    private static String code(Throwable t) {
        return ((DomainException) t).code();
    }

    // --- 15.9 ---

    @Test
    void aManualCheckIsApprovedLevelByLevelByAmountThenDrawnBySomeoneWhoDidNotApproveIt() {
        fund(bankGl, "800000.00");
        var dv = voucher("672000.00"); // net 666,000: above the Finance Head's band
        var req = Actors.as(preparer, () -> manual.request(new ManualChecks.Request(dv, bank, today, "EMERGENCY", "Hospital bill due today (test)")));
        assertThat(req.status()).isEqualTo("PENDING");
        assertThat(req.waitingFor()).isEqualTo("Treasurer approval");
        // the requester cannot approve; the voucher cannot be paid any other way meanwhile
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, req.id(), preparer)).isNotNull();
        assertThatThrownBy(() -> Actors.as(preparer2, () -> checks.prepare(dv, bank, today))).satisfies(t -> assertThat(code(t)).isEqualTo("MANUAL_CHECK_REQUESTED"));
        // its amount is earmarked: another voucher's check does not fit in what is left
        var other = voucher("224000.00");
        assertThatThrownBy(() -> Actors.as(preparer2, () -> checks.prepare(other, bank, today))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(t -> assertThat(code(t)).isEqualTo("INSUFFICIENT_FUNDS")).hasMessageContaining("earmarked");
        assertThat(refusals("PREPARE")).isEqualTo(1); // kept though the attempt was rolled back
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, req.id(), treasurer);
        var afterOne = Actors.as(preparer, () -> manual.view(req.id()));
        assertThat(afterOne.status()).isEqualTo("PENDING");
        assertThat(afterOne.waitingFor()).isEqualTo("Finance Head approval");
        assertThatThrownBy(() -> Actors.as(preparer, () -> manual.draw(req.id(), null))).satisfies(t -> assertThat(code(t)).isEqualTo("NOT_APPROVED"));
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, req.id(), controller);
        var approved = Actors.as(preparer, () -> manual.view(req.id()));
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.approvals()).extracting(ManualChecks.Approval::step).containsExactly("Treasurer approval", "Finance Head approval");
        // an approver may not draw it
        new IdentityFixtures(ctx).activeGrant(controller, "CHECK_PREPARER");
        assertThatThrownBy(() -> Actors.as(controller, () -> manual.draw(req.id(), null))).isInstanceOf(Errors.SodViolation.class);
        var drawn = Actors.as(preparer, () -> manual.draw(req.id(), null));
        assertThat(drawn.status()).isEqualTo("DRAWN");
        assertThat(drawn.checkNo()).isEqualTo("000001");
        assertThat(jdbc.sql("SELECT o.origin FROM chk.check_origin o JOIN chk.[check] c ON c.id = o.check_id WHERE c.public_id = :id")
                .param("id", drawn.checkId()).query(String.class).single()).isEqualTo("MANUAL");
        // written by hand: never in the print queue, never printed
        assertThat(Actors.as(preparer, () -> printing.queue(bank)).checks()).isEmpty();
        var c = ctx.getBean(CheckRepository.class).findByPublicId(drawn.checkId()).orElseThrow();
        assertThatThrownBy(() -> printing.beforePrint(c)).satisfies(t -> assertThat(code(t)).isEqualTo("MANUAL_CHECK_NOT_PRINTED"));
    }

    @Test
    void aSmallManualCheckNeedsOnlyTheTreasurerAndAnApprovalStopsWhenFundsAreGone() {
        fund(bankGl, "50000.00");
        var dv = voucher("11200.00");
        var req = Actors.as(preparer, () -> manual.request(new ManualChecks.Request(dv, bank, null, "PRINTER_UNAVAILABLE", "Printer under repair (test)")));
        drain(bankGl, "45000.00"); // the account is drawn down before the approval
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, req.id(), treasurer))
                .satisfies(t -> assertThat(code(t)).isEqualTo("INSUFFICIENT_FUNDS"));
        assertThat(refusals("MANUAL_APPROVAL")).isEqualTo(1);
        // TOR 15.13 (increment 111): the approval had audited first in its own transaction, which was rolled back; the
        // refusal's HIGH audit entry is still there, written once that transaction ended
        var refusalId = jdbc.sql("""
                SELECT CONVERT(NVARCHAR(36), r.public_id) FROM chk.funds_refusal r JOIN cash.bank_account b ON b.id = r.bank_account_id
                WHERE b.code = :c AND r.stage = 'MANUAL_APPROVAL'""").param("c", "BQ" + sfx).query(String.class).single();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM aud.audit_event WHERE action = 'CHECK_REFUSED_INSUFFICIENT_FUNDS' AND severity = 'HIGH' AND outcome = 'DENIED'
                  AND after_json LIKE :id""").param("id", "%" + refusalId.toLowerCase() + "%").query(Long.class).single()).isEqualTo(1);
        // increment 132: the refusal is marked audited (in time, not by the sweep)
        assertThat(jdbc.sql("SELECT CONCAT(CASE WHEN audited_at IS NULL THEN 'no' ELSE 'yes' END, audit_late) FROM chk.funds_refusal WHERE public_id = :id")
                .param("id", UUID.fromString(refusalId)).query(String.class).single()).isEqualTo("yes0");
        // nothing of the rolled-back approval itself was kept
        assertThat(Actors.as(preparer, () -> manual.view(req.id())).status()).isEqualTo("PENDING");
        fund(bankGl, "45000.00");
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, req.id(), treasurer);
        assertThat(Actors.as(preparer, () -> manual.view(req.id())).status()).isEqualTo("APPROVED");
    }

    /** Increment 111: the General Manager's level starts at exactly 5,000,000; one centavo less stops at the Finance Head. */
    @Test
    void aManualCheckOfFiveMillionGoesThroughAllThreeLevelsAndOneCentavoLessSkipsTheGeneralManager() {
        fund(bankGl, "11000000.00");
        var fx = new IdentityFixtures(ctx);
        var gm = user(fx, "General Manager", "GENERAL_MANAGER");
        var big = voucher("5045045.05"); // net 5,000,000.00 after 1% withheld on the amount net of VAT
        var below = voucher("5045045.03"); // net 4,999,999.99
        var r1 = Actors.as(preparer, () -> manual.request(new ManualChecks.Request(big, bank, today, "BANK_REQUIREMENT", "Bank requires a manager's check stub (test)")));
        var r2 = Actors.as(preparer, () -> manual.request(new ManualChecks.Request(below, bank, today, "EMERGENCY", "Settlement due today (test)")));
        assertThat(r1.amount()).isEqualByComparingTo("5000000.00");
        assertThat(r2.amount()).isEqualByComparingTo("4999999.99");
        // 5,000,000.00: Treasurer, Finance Head, General Manager — three different people
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, r1.id(), treasurer);
        assertThat(Actors.as(preparer, () -> manual.view(r1.id())).waitingFor()).isEqualTo("Finance Head approval");
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, r1.id(), treasurer)).isNotNull(); // no second level for the same person
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, r1.id(), controller);
        var waiting = Actors.as(preparer, () -> manual.view(r1.id()));
        assertThat(waiting.status()).isEqualTo("PENDING");
        assertThat(waiting.waitingFor()).isEqualTo("General Manager approval");
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, r1.id(), gm);
        var done = Actors.as(preparer, () -> manual.view(r1.id()));
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(done.approvals()).extracting(ManualChecks.Approval::step)
                .containsExactly("Treasurer approval", "Finance Head approval", "General Manager approval");
        assertThat(done.approvals()).extracting(ManualChecks.Approval::by).doesNotHaveDuplicates();
        // 4,999,999.99: approved after the Finance Head, no General Manager level
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, r2.id(), treasurer);
        new WorkflowFixtures(ctx).approve(ManualChecks.WORKFLOW, r2.id(), controller);
        var small = Actors.as(preparer, () -> manual.view(r2.id()));
        assertThat(small.status()).isEqualTo("APPROVED");
        assertThat(small.approvals()).extracting(ManualChecks.Approval::step).containsExactly("Treasurer approval", "Finance Head approval");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM wf.approval_task t JOIN wf.workflow_instance i ON i.id = t.instance_id
                WHERE i.document_type = 'CHK_MANUAL' AND i.document_ref = :r AND t.step_name = 'General Manager approval'""")
                .param("r", r2.id().toString()).query(Long.class).single()).isZero();
        assertThat(Actors.as(preparer, () -> manual.draw(r1.id(), null)).status()).isEqualTo("DRAWN");
    }

    // --- 15.11 ---

    @Test
    void anApprovedRuleAssignsTheCheckToItsBankAccountAndNoOther() {
        fund(bankGl, "100000.00");
        fund(bankGl2, "100000.00");
        var rule = Actors.as(treasuryOfficer, () -> rules.propose(new CheckAssignmentRules.Proposal(null, "Office AQ" + sfx + " large payments (test)", 10,
                "OPERATING", null, null, unit, null, new BigDecimal("5000.00"), null, bank2, today, null, "Large payments from the second account (test)")));
        assertThat(rule.status()).isEqualTo("PENDING");
        var small = voucher("1120.00");
        var large = voucher("11200.00");
        // not yet approved: the preparer chooses
        assertThat(Actors.as(preparer, () -> rules.preview(ctx.getBean(ph.gov.pcso.fas.accountspayable.DisbursementApi.class).find(large).orElseThrow(), today))
                .byRule()).isFalse();
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(CheckAssignmentRules.WORKFLOW, rule.id(), treasuryOfficer)).isNotNull();
        new WorkflowFixtures(ctx).approve(CheckAssignmentRules.WORKFLOW, rule.id(), treasurer);
        assertThat(Actors.as(preparer, () -> rules.list()).stream().filter(r -> r.id().equals(rule.id())).findFirst().orElseThrow())
                .satisfies(r -> {
                    assertThat(r.status()).isEqualTo("APPROVED");
                    assertThat(r.inForce()).isTrue();
                    assertThat(r.bankAccount()).isEqualTo("BR" + sfx);
                    assertThat(r.decidedBy()).isEqualTo("Treasurer");
                });
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepare(large, bank, today)))
                .satisfies(t -> assertThat(code(t)).isEqualTo("RULE_ASSIGNS_OTHER_ACCOUNT"));
        var c = Actors.as(preparer, () -> batches.prepareOne(large, null, today, null));
        assertThat(c.bankAccountCode()).isEqualTo("BR" + sfx);
        assertThat(c.checkNo()).isEqualTo("000501");
        assertThat(jdbc.sql("""
                SELECT r.rule_code FROM chk.check_origin o JOIN chk.assignment_rule r ON r.id = o.rule_id JOIN chk.[check] k ON k.id = o.check_id
                WHERE k.public_id = :id""").param("id", c.id()).query(String.class).single()).isEqualTo(rule.ruleCode());
        // below the band no rule applies: the preparer must choose
        assertThatThrownBy(() -> Actors.as(preparer, () -> batches.prepareOne(small, null, today, null)))
                .satisfies(t -> assertThat(code(t)).isEqualTo("BANK_ACCOUNT_REQUIRED"));
        assertThat(Actors.as(preparer, () -> batches.prepareOne(small, bank, today, null)).bankAccountCode()).isEqualTo("BQ" + sfx);
        // end the rule from tomorrow (a new version)
        Actors.as(treasuryOfficer, () -> rules.propose(new CheckAssignmentRules.Proposal(rule.ruleCode(), rule.name(), 10, "OPERATING", null, null, unit, null,
                new BigDecimal("5000.00"), null, bank2, today.plusDays(1), today.plusDays(1), "Ends tomorrow (test)")));
        assertThat(Actors.as(preparer, () -> rules.list()).stream().filter(r -> r.ruleCode().equals(rule.ruleCode()))).hasSize(2);
    }

    // --- 15.13 ---

    @Test
    void theFundsHardStopHoldsForBatchesAndReleaseAndEveryRefusalIsLogged() {
        fund(bankGl, "5000.00");
        var a = voucher("2240.00");
        var b = voucher("3360.00"); // together 5,550 net: more than the 5,000 there is
        assertThatThrownBy(() -> Actors.as(preparer, () -> batches.prepare(new CheckBatches.BatchRequest(List.of(a, b), bank, today, "key-" + sfx + "-a",
                "test", null)))).satisfies(t -> assertThat(code(t)).isEqualTo("INSUFFICIENT_FUNDS"));
        assertThat(Actors.as(preparer, () -> checks.search(null, bank, null, null))).isEmpty(); // all or nothing
        assertThat(refusals("BATCH")).isEqualTo(1);
        // a pending transfer out of the account is earmarked as well
        var c = Actors.as(preparer, () -> checks.prepare(a, bank, today));
        Actors.as(sig1, () -> checks.sign(c.id(), 1));
        Actors.as(sig2, () -> checks.sign(c.id(), 2));
        drain(bankGl, "4000.00"); // the account is now overdrawn per books
        assertThatThrownBy(() -> Actors.as(disburser, () -> checks.release(c.id(), "Payee"))).satisfies(t -> assertThat(code(t)).isEqualTo("INSUFFICIENT_FUNDS"));
        assertThat(refusals("RELEASE")).isEqualTo(1);
        var log = Actors.as(preparer, () -> controls.refusals(today, today, bank));
        assertThat(log).hasSize(2).allSatisfy(r -> assertThat(r.user()).isNotBlank());
        fund(bankGl, "4000.00");
        assertThat(Actors.as(disburser, () -> checks.release(c.id(), "Payee")).status()).isEqualTo("RELEASED");
        var funds = Actors.as(preparer, () -> controls.fundsView(bank)).getFirst();
        assertThat(funds.available()).isEqualByComparingTo(funds.bookBalance());
    }

    // --- 15.18 ---

    @Test
    void twoPreparersAtOnceNeverPayAVoucherTwiceAndNumbersStayInOrder() throws Exception {
        fund(bankGl, "100000.00");
        var same = voucher("1120.00");
        var errors = Collections.synchronizedList(new ArrayList<Throwable>());
        var made = Collections.synchronizedList(new ArrayList<String>());
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        for (var who : List.of(preparer, preparer2)) {
            pool.submit(() -> {
                try {
                    start.await();
                    made.add(Actors.as(who, () -> checks.prepare(same, bank, today)).checkNo());
                } catch (Throwable t) {
                    errors.add(t);
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        assertThat(made).hasSize(1);
        assertThat(errors).hasSize(1);
        // different vouchers at once: both drawn, consecutive numbers
        var v1 = voucher("2240.00");
        var v2 = voucher("3360.00");
        var both = Collections.synchronizedList(new ArrayList<String>());
        var go = new CountDownLatch(1);
        var pool2 = Executors.newFixedThreadPool(2);
        for (var pair : List.of(new Object[] {preparer, v1}, new Object[] {preparer2, v2})) {
            pool2.submit(() -> {
                try {
                    go.await();
                    both.add(Actors.as((long) pair[0], () -> checks.prepare((UUID) pair[1], bank, today)).checkNo());
                } catch (Throwable t) {
                    errors.add(t);
                }
            });
        }
        go.countDown();
        pool2.shutdown();
        assertThat(pool2.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        assertThat(both).containsExactlyInAnyOrder("000002", "000003");
        assertThat(errors).hasSize(1);
    }

    @Test
    void reservationsKeysAndDuplicateDetectionPreventDoubleWork() {
        fund(bankGl, "100000.00");
        var a = voucher("1120.00");
        var b = voucher("2240.00");
        var held = Actors.as(preparer, () -> batches.reserve(List.of(a, b)));
        assertThat(held.reserved()).hasSize(2);
        var other = Actors.as(preparer2, () -> batches.reserve(List.of(a)));
        assertThat(other.reserved()).isEmpty();
        assertThat(other.heldByOthers()).singleElement().asString().contains("Check Preparer");
        assertThatThrownBy(() -> Actors.as(preparer2, () -> checks.prepare(a, bank, today))).satisfies(t -> assertThat(code(t)).isEqualTo("VOUCHER_RESERVED"));
        var candidates = Actors.as(preparer2, () -> batches.candidates(new CheckBatches.Filter("OPERATING", null, "Synthetic Payee " + sfx, null, null, null,
                null)));
        assertThat(candidates.vouchers()).hasSize(2).allSatisfy(c -> assertThat(c.reservedBy()).isEqualTo("Check Preparer"));
        // the batch is prepared once, however often it is sent
        var key = "batch-" + sfx + "-1";
        var first = Actors.as(preparer, () -> batches.prepare(new CheckBatches.BatchRequest(List.of(a, b), bank, today, key, "Payee " + sfx, null)));
        var again = Actors.as(preparer, () -> batches.prepare(new CheckBatches.BatchRequest(List.of(a, b), bank, today, key, "Payee " + sfx, null)));
        assertThat(first.checkCount()).isEqualTo(2);
        assertThat(again.replayed()).isTrue();
        assertThat(again.batchNo()).isEqualTo(first.batchNo());
        assertThat(Actors.as(preparer, () -> checks.search(null, bank, null, null))).hasSize(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM chk.voucher_reservation r JOIN ap.disbursement_voucher d ON d.id = r.dv_id WHERE d.public_id IN (:a, :b)")
                .param("a", a).param("b", b).query(Long.class).single()).isZero();
        // a second voucher for the same payee and amount is a possible duplicate
        var dup = voucher("1120.00");
        assertThatThrownBy(() -> Actors.as(preparer, () -> batches.prepareOne(dup, bank, today, null)))
                .satisfies(t -> assertThat(code(t)).isEqualTo("POSSIBLE_DUPLICATE")).hasMessageContaining("000001");
        var c = Actors.as(preparer, () -> batches.prepareOne(dup, bank, today, "Second delivery under the same PO (test)"));
        assertThat(jdbc.sql("SELECT o.duplicate_reason FROM chk.check_origin o JOIN chk.[check] k ON k.id = o.check_id WHERE k.public_id = :id")
                .param("id", c.id()).query(String.class).single()).contains("Second delivery");
    }

    // --- 15.19 ---

    @Test
    void checksPrintInRunsAndAReprintNeedsApprovalOnce() throws Exception {
        fund(bankGl, "100000.00");
        var a = voucher("1120.00");
        var b = voucher("2240.00");
        var c = voucher("3360.00");
        Actors.as(preparer, () -> batches.prepare(new CheckBatches.BatchRequest(List.of(a, b, c), bank, today, "print-" + sfx, null, null)));
        var queue = Actors.as(preparer, () -> printing.queue(bank));
        assertThat(queue.count()).isEqualTo(3);
        assertThat(queue.checks()).allSatisfy(q -> assertThat(q.batchNo()).startsWith("CB-"));
        var ids = queue.checks().stream().map(CheckPrinting.QueueItem::checkId).toList();
        var run = Actors.as(preparer, () -> printing.run(bank, ids));
        assertThat(run.items()).extracting(CheckPrinting.RunItem::checkNo).containsExactly("000001", "000002", "000003");
        assertThatThrownBy(() -> Actors.as(preparer, () -> printing.run(bank, ids))).satisfies(t -> assertThat(code(t)).isEqualTo("IN_ANOTHER_RUN"));
        ensureCheckTemplate();
        for (var id : ids) {
            assertThat(Actors.as(preparer, () -> DocumentPrinting.print(ctx, "CHECK", id.toString(), Map.of()))).contains("Synthetic Payee " + sfx)
                    .doesNotContain("data-print-offset"); // no profile: printed where the template puts it
        }
        var align = Actors.as(preparer, () -> printing.alignment(bank));
        assertThat(Actors.as(preparer, () -> DocumentPrinting.print(ctx, "CHECK", align.printRef(), Map.of()))).contains("ALIGNMENT TEST");
        Actors.as(preparer, () -> printing.confirm(run.id(), List.of(ids.get(2)), "Paper jam (test)"));
        assertThat(Actors.as(preparer, () -> checks.search("CANCEL_PENDING", bank, null, null))).singleElement()
                .satisfies(x -> assertThat(x.checkNo()).isEqualTo("000003"));
        assertThat(Actors.as(preparer, () -> printing.queue(bank)).checks()).isEmpty();
        // a second copy only with an approved reprint, used once
        assertThatThrownBy(() -> Actors.as(preparer, () -> DocumentPrinting.print(ctx, "CHECK", ids.get(0).toString(), Map.of())))
                .satisfies(t -> assertThat(code(t)).isEqualTo("REPRINT_NEEDS_APPROVAL"));
        var rr = Actors.as(preparer, () -> printing.requestReprint(ids.get(0), "Ink smudged the amount (test)"));
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(CheckPrinting.WORKFLOW, rr.id(), preparer)).isNotNull();
        new WorkflowFixtures(ctx).approve(CheckPrinting.WORKFLOW, rr.id(), treasurer);
        assertThat(Actors.as(preparer, () -> DocumentPrinting.print(ctx, "CHECK", ids.get(0).toString(), Map.of()))).contains("REPRINT");
        assertThatThrownBy(() -> Actors.as(preparer, () -> DocumentPrinting.print(ctx, "CHECK", ids.get(0).toString(), Map.of())))
                .satisfies(t -> assertThat(code(t)).isEqualTo("REPRINT_NEEDS_APPROVAL"));
        var log = Actors.as(preparer, () -> printing.printLog(today, today)).stream().filter(l -> "BQ".concat(sfx).equals(l.bankAccount()) || l.documentRef()
                .equals(align.printRef())).toList();
        assertThat(log).extracting(CheckPrinting.LogEntry::copy).contains("Original", "Reprint", "Alignment test (void)");
        assertThat(log).filteredOn(l -> "Reprint".equals(l.copy())).singleElement().satisfies(l -> {
            assertThat(l.reprintReason()).contains("Ink smudged");
            assertThat(l.reprintApprovedBy()).isEqualTo("Treasurer");
        });
    }

    private void ensureCheckTemplate() throws Exception {
        synchronized (CheckPreparationIT.class) {
            if (jdbc.sql("""
                    SELECT COUNT(*) FROM doc.template_version WHERE document_type = 'CHECK' AND status = 'APPROVED'""").query(Long.class).single() > 0) {
                return;
            }
            var fx = new IdentityFixtures(ctx);
            new DocumentFixtures(ctx).approved(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"), "CHECK",
                    "Check (test)", Files.readString(DocumentFixtures.SAMPLES.resolve("CHECK.html")), "test");
        }
    }

    // --- 15.14, 15.15 ---

    @Test
    void positivePayReportsIssuesAndVoidsInTheBanksLayoutWithAcknowledgementAndExceptions() throws Exception {
        fund(bankGl, "100000.00");
        var profile = Actors.as(treasuryOfficer, () -> interfaces.propose(new BankInterfaces.Proposal("BI" + sfx, "Synthetic Bank positive pay (demo layout)",
                "Synthetic Bank", "DEMO", null, true, BankFileLayouts.DEMO_POSITIVE_PAY, null, "DOWNLOAD", null, null, null, BankFileLayouts.DEMO_STATEMENT,
                "Pre-printed continuous form (test)", new BigDecimal("1.5"), new BigDecimal("-0.5"), List.of(bank), today, "Demo layout until the bank's spec (test)")));
        assertThatThrownBy(() -> Actors.as(preparer, () -> positivePay.generate(bank))).satisfies(t -> assertThat(code(t)).isEqualTo("NO_POSITIVE_PAY"));
        new WorkflowFixtures(ctx).approve(BankInterfaces.WORKFLOW, profile.id(), treasurer);
        var a = Actors.as(preparer, () -> checks.prepare(voucher("1120.00"), bank, today));
        var b = Actors.as(preparer, () -> checks.prepare(voucher("2240.00"), bank, today));
        // increment 111 (TOR 15.19): the profile's alignment (1.5 mm down, 0.5 mm left) moves the printed check and the alignment test
        ensureCheckTemplate();
        var printed = Actors.as(preparer, () -> DocumentPrinting.print(ctx, "CHECK", a.id().toString(), Map.of()));
        assertThat(printed).startsWith("<div data-print-offset=\"1.5;-0.5\" style=\"position:relative;top:1.5mm;left:-0.5mm\">")
                .contains("Synthetic Payee " + sfx);
        var align = Actors.as(preparer, () -> printing.alignment(bank));
        assertThat(align.offsetTopMm()).isEqualByComparingTo("1.5");
        assertThat(Actors.as(preparer, () -> DocumentPrinting.print(ctx, "CHECK", align.printRef(), Map.of())))
                .contains("data-print-offset=\"1.5;-0.5\"").contains("top:1.5mm;left:-0.5mm").contains("ALIGNMENT TEST");
        var f1 = Actors.as(preparer, () -> positivePay.generate(bank)).orElseThrow();
        assertThat(f1.issueCount()).isEqualTo(2);
        assertThat(f1.demoLayout()).isTrue();
        assertThat(positivePay.content(f1.id())).contains("66" + sfx + ",000001," + today + ",1110.00").contains("TOTAL,2,3330.00");
        assertThat(Actors.as(preparer, () -> positivePay.generate(bank))).isEmpty(); // nothing new
        Actors.as(preparer, () -> checks.requestCancel(b.id(), "Wrong amount (test)", "SPOILED"));
        new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, b.id(), treasurer);
        var f2 = Actors.as(preparer, () -> positivePay.generate(bank)).orElseThrow();
        assertThat(f2.voidCount()).isEqualTo(1);
        assertThat(positivePay.content(f2.id())).contains("000002").contains(",V");
        assertThat(Actors.as(preparer, () -> positivePay.download(f1.id())).status()).isEqualTo("DOWNLOADED");
        assertThatThrownBy(() -> Actors.as(preparer, () -> positivePay.send(f1.id()))).satisfies(t -> assertThat(code(t)).isEqualTo("ALREADY_SENT"));
        assertThat(Actors.as(preparer, () -> positivePay.acknowledge(f1.id(), true, "ACK-" + sfx, null)).status()).isEqualTo("ACKNOWLEDGED");
        Actors.as(preparer, () -> positivePay.download(f2.id()));
        Actors.as(preparer, () -> positivePay.acknowledge(f2.id(), false, null, "Bad trailer (test)"));
        var f3 = Actors.as(preparer, () -> positivePay.generate(bank)).orElseThrow(); // the rejected void is sent again
        assertThat(f3.voidCount()).isEqualTo(1);
        // exceptions: a check never issued and one presented for more than issued
        var ex = Actors.as(preparer, () -> positivePay.recordExceptions(bank, List.of(
                new PositivePay.PresentedCheck("009999", today, new BigDecimal("500.00"), null, "Not on issue file"),
                new PositivePay.PresentedCheck(a.checkNo(), today, new BigDecimal("9110.00"), null, "Amount mismatch"))));
        assertThat(ex).extracting(PositivePay.ExceptionView::finding).containsExactly("NOT_ISSUED", "AMOUNT_DIFFERS");
        assertThat(ex).extracting(PositivePay.ExceptionView::suggested).containsOnly("RETURN");
        new IdentityFixtures(ctx).activeGrant(preparer, "TREASURER");
        assertThatThrownBy(() -> Actors.as(preparer, () -> positivePay.decide(ex.get(0).id(), "RETURN", "Not ours"))).isInstanceOf(Errors.SodViolation.class);
        assertThat(Actors.as(treasurer, () -> positivePay.decide(ex.get(0).id(), "RETURN", "Not issued by PCSO (test)")).decision()).isEqualTo("RETURN");
        // the statement layout turns the bank's file into the PCSO upload
        var csv = Actors.as(reconciler, () -> interfaces.convertStatement(bank, "Date,Ref,Narration,Check,Debit,Credit,Balance\n"
                + "12/01/2026,R1,Deposit,,,100.00,1100.00\n"));
        assertThat(csv).contains("BQ" + sfx + ",2026-12-01,R1,Deposit,,,100.00,1100.00,1000.00,1100.00");
        // a second profile cannot take the same account
        assertThatThrownBy(() -> Actors.as(treasuryOfficer, () -> interfaces.propose(new BankInterfaces.Proposal("BJ" + sfx, "Other", "Other bank", "DEMO",
                null, false, null, null, "API", "bank-api-" + sfx, null, null, null, null, null, null, List.of(bank), today, "test"))))
                .satisfies(t -> assertThat(code(t)).isEqualTo("ACCOUNT_IN_OTHER_PROFILE"));
    }

    // --- the simulated bank (TOR 15.14, 15.15 end to end) ---

    @Test
    void theSimulatedBankAcknowledgesTheFileFlagsAnAlteredCheckAndWritesTheStatement() {
        fund(bankGl, "100000.00");
        var profile = Actors.as(treasuryOfficer, () -> interfaces.propose(new BankInterfaces.Proposal("BS" + sfx, "Simulated bank (demo) " + sfx,
                "Simulated bank (demo)", "DEMO", null, true, BankFileLayouts.DEMO_POSITIVE_PAY, null, "API", "simulated-bank", null, null,
                BankFileLayouts.DEMO_STATEMENT, null, null, null, List.of(bank), today, "Simulated bank for the test")));
        new WorkflowFixtures(ctx).approve(BankInterfaces.WORKFLOW, profile.id(), treasurer);
        var a = Actors.as(preparer, () -> checks.prepare(voucher("1120.00"), bank, today));
        var b = Actors.as(preparer, () -> checks.prepare(voucher("2240.00"), bank, today));
        var file = Actors.as(preparer, () -> positivePay.generate(bank)).orElseThrow();
        assertThat(Actors.as(preparer, () -> positivePay.send(file.id())).status()).isEqualTo("SENT");
        ph.gov.pcso.fas.integration.internal.OutboxRelaySupport.relayOnce(ctx);
        var answered = Actors.as(preparer, () -> positivePay.files(bank)).stream().filter(f -> f.id().equals(file.id())).findFirst().orElseThrow();
        assertThat(answered.status()).isEqualTo("ACKNOWLEDGED");
        assertThat(answered.ackReference()).startsWith("SIMBANK-");
        assertThat(answered.ackBy()).isNull(); // the bank's answer, not a user's
        var simulator = ctx.getBean(SimulatedBank.class);
        var flagged = Actors.as(preparer, () -> simulator.present(bank, SimulatedBank.Presentation.ALTERED_AMOUNT));
        assertThat(flagged).singleElement().satisfies(x -> {
            assertThat(x.checkNo()).isEqualTo(b.checkNo());
            assertThat(x.finding()).isEqualTo("AMOUNT_DIFFERS");
            assertThat(x.suggested()).isEqualTo("RETURN");
            assertThat(x.decision()).isNull();
        });
        var unknown = Actors.as(preparer, () -> simulator.present(bank, SimulatedBank.Presentation.UNKNOWN_NUMBER));
        assertThat(unknown).singleElement().extracting(PositivePay.ExceptionView::finding).isEqualTo("NOT_ISSUED");
        new IdentityFixtures(ctx).activeGrant(preparer, "TREASURER");
        assertThatThrownBy(() -> Actors.as(preparer, () -> positivePay.decide(flagged.getFirst().id(), "RETURN", "x"))).isInstanceOf(Errors.SodViolation.class);
        assertThat(Actors.as(treasurer, () -> positivePay.decide(flagged.getFirst().id(), "RETURN", "Altered amount (test)")).decision()).isEqualTo("RETURN");
        // the statement in the profile's layout converts into the PCSO statement upload
        var statement = Actors.as(preparer, () -> simulator.statement(bank));
        assertThat(statement).contains(a.checkNo()).contains(b.checkNo());
        var upload = Actors.as(reconciler, () -> interfaces.convertStatement(bank, statement));
        assertThat(upload).contains("BQ" + sfx + "," + today + ",").contains(",1110.00,").contains(",2220.00,");
    }

    // --- increment 132 ---

    @Test
    void theSweepWritesTheAuditEntryOfARefusalLeftWithoutOneAndOnlyOnce() {
        // a refusal kept just before the server stopped: no audit entry yet
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.funds_refusal (public_id, occurred_at, stage, bank_account_id, fund_code, dv_id, document_ref, currency_code, amount,
                    book_balance, earmarked, available, user_id, message)
                SELECT :id, DATEADD(MINUTE, -10, SYSUTCDATETIME()), 'PREPARE', b.id, b.fund_code, NULL, 'DV-TEST-' + :sfx, 'PHP', 5000, 100, 0, 100, :u,
                       'Insufficient funds (test of the sweep)'
                FROM cash.bank_account b WHERE b.code = :c""").param("id", id).param("sfx", sfx).param("u", preparer).param("c", "BQ" + sfx).update();
        assertThat(ctx.getBean(FundsRefusalAudit.class).unauditedIds()).contains(id);
        var job = ctx.getBean(FundsRefusalAuditJob.class);
        // the scheduled sweep leaves refusals younger than the grace period to their own attempt
        assertThat(job.run(java.time.Instant.now().minus(java.time.Duration.ofMinutes(30)))).isGreaterThanOrEqualTo(0);
        assertThat(ctx.getBean(FundsRefusalAudit.class).unauditedIds()).contains(id);
        assertThat(job.run(java.time.Instant.now())).isGreaterThanOrEqualTo(1);
        assertThat(ctx.getBean(FundsRefusalAudit.class).unauditedIds()).doesNotContain(id);
        var entries = jdbc.sql("""
                SELECT CONCAT(severity, '|', outcome, '|', transaction_ref, '|', after_json) FROM aud.audit_event
                WHERE action = 'CHECK_REFUSED_INSUFFICIENT_FUNDS' AND after_json LIKE :id""").param("id", "%" + id + "%").query(String.class).list();
        assertThat(entries).singleElement().satisfies(e -> assertThat(e).startsWith("HIGH|DENIED|DV-TEST-" + sfx + "|").contains("\"writtenLate\":true")
                .contains("Check Preparer"));
        assertThat(jdbc.sql("SELECT audit_late FROM chk.funds_refusal WHERE public_id = :id").param("id", id).query(Boolean.class).single()).isTrue();
        // again: nothing more is written
        job.run(java.time.Instant.now());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'CHECK_REFUSED_INSUFFICIENT_FUNDS' AND after_json LIKE :id")
                .param("id", "%" + id + "%").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void changingTheApprovedRoutingChangesTheManualCheckLevels() {
        fund(bankGl, "2000000.00");
        var fx = new IdentityFixtures(ctx);
        var gm = user(fx, "General Manager", "GENERAL_MANAGER");
        var wf = new WorkflowFixtures(ctx);
        var before = Actors.as(preparer, () -> manual.levels());
        try {
            // placeholder bands (or PCSO's, if approved since): 600,000 needs the Treasurer and the Finance Head only
            assertThat(before.levels()).extracting(ManualChecks.Level::step).contains("Treasurer approval", "Finance Head approval", "General Manager approval");
            // PCSO approves its own bands: Finance Head from 100,000, the General Manager from 600,000
            wf.route(ctx, ManualChecks.WORKFLOW, new Object[] {"Treasurer approval", "chk:manual:approve", null},
                    new Object[] {"Finance Head approval", "wf:level:finance-head", "100000"},
                    new Object[] {"General Manager approval", "wf:level:gm", "600000"});
            var now = Actors.as(preparer, () -> manual.levels());
            assertThat(now.placeholder()).isFalse();
            assertThat(now.version()).isGreaterThan(before.version());
            assertThat(now.levels()).extracting(l -> l.fromAmount() == null ? null : l.fromAmount().toPlainString())
                    .containsExactly(null, "100000.00", "600000.00");
            var dv = voucher("605405.41"); // net 600,000.00
            var r = Actors.as(preparer, () -> manual.request(new ManualChecks.Request(dv, bank, today, "EMERGENCY", "Settlement due today (test)")));
            assertThat(r.amount()).isEqualByComparingTo("600000.00");
            wf.approve(ManualChecks.WORKFLOW, r.id(), treasurer);
            wf.approve(ManualChecks.WORKFLOW, r.id(), controller);
            assertThat(Actors.as(preparer, () -> manual.view(r.id())).waitingFor()).isEqualTo("General Manager approval");
            wf.approve(ManualChecks.WORKFLOW, r.id(), gm);
            assertThat(Actors.as(preparer, () -> manual.view(r.id())).approvals()).extracting(ManualChecks.Approval::step)
                    .containsExactly("Treasurer approval", "Finance Head approval", "General Manager approval");
        } finally {
            // back to the bands in force before, for the other tests of this database
            var steps = before.levels().stream().map(l -> new Object[] {l.step(), switch (l.stepNo()) {
                case 1 -> "chk:manual:approve";
                case 2 -> "wf:level:finance-head";
                default -> "wf:level:gm";
            }, l.fromAmount()}).toArray(Object[][]::new);
            wf.route(ctx, ManualChecks.WORKFLOW, steps);
        }
        assertThat(Actors.as(preparer, () -> manual.levels()).levels()).extracting(l -> l.fromAmount() == null ? null : l.fromAmount().toPlainString())
                .containsExactly(null, "500000.00", "5000000.00");
    }

    @Test
    void theMicrLineCarriesTheApprovedBrstnOrThePlaceholder() throws Exception {
        ensureCheckTemplate();
        var align = Actors.as(preparer, () -> printing.alignment(bank));
        var docs = ctx.getBean(CheckRecordDocuments.class);
        var data = Actors.as(preparer, () -> docs.data("CHECK", align.printRef(), Map.of()));
        assertThat(data.get("micrPlaceholder")).isEqualTo(true);
        assertThat((String) data.get("micrLine")).contains("\u2446000000000\u2446");
        assertThat(docs.documentTypes()).filteredOn(t -> t.code().equals("CHECK")).singleElement()
                .satisfies(t -> assertThat(t.placeholderTemplate()).isEqualTo("documents/placeholders/CHECK.html"));
        var fx = new IdentityFixtures(ctx);
        var cfg = new ConfigTestSupport(ctx);
        var current = ctx.getBean(ConfigLookup.class).effective(CheckPrinting.MICR_BRSTN_KEY, today).map(ConfigLookup.Value::value).orElse("{}");
        var merged = new com.fasterxml.jackson.databind.ObjectMapper().readTree(current).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) merged).put("BQ" + sfx, "010330123");
        cfg.approved(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"), CheckPrinting.MICR_BRSTN_KEY,
                merged.toString(), today);
        var after = Actors.as(preparer, () -> docs.data("CHECK", align.printRef(), Map.of()));
        assertThat(after.get("micrPlaceholder")).isEqualTo(false);
        assertThat((String) after.get("micrLine")).startsWith("\u24480000000\u2448 \u2446010330123\u2446 ");
    }
}
