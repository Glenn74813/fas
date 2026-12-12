package ph.gov.pcso.fas.checkmanagement.internal;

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
import ph.gov.pcso.fas.accountspayable.internal.ForeignVoucherSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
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
 * Voucher to check end to end (TOR 11, 13, 15): withholding from the approved table, budget to actual and disbursed,
 * AP control by supplier, the no-override funds hard stop, two signatures, release, cancellations and stale checks.
 * Tax codes, rates, accounts and amounts are synthetic test data, not BIR or PCSO figures.
 */
@Tag("TOR-11.3")
@Tag("TOR-13.11")
@Tag("TOR-15.13")
@Tag("TOR-15.17")
class PayablesAndChecksIT extends SqlServerIntegrationTest {

    static final String WHT_ACCOUNT = "2W-APIT";
    static final String STALE_ACCOUNT = "2S-APIT";
    static final String TAX_CATEGORY = "ITGOODS";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CheckService checks;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TreasuryReports reports;

    long clerk, chief, controller, preparer, sig1, sig2, disburser, treasurer, treasuryOfficer, budgetOfficer, budgetApprover,
            supplierAdmin, supplierApprover;
    String sfx, expense, apControl, bankGl, equity;
    UUID unit, supplier, bank;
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
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var year = today.getYear();
        synchronized (PayablesAndChecksIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", year).query(Long.class).single() == 0) {
                acct.year(chief, year);
                acct.openYear(chief, year);
            }
            onceForTheDatabase(fx, acct);
            cashAndAgentOnce(fx, acct);
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "AP" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5P" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2P" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        bankGl = acct.account(controller, "1P" + sfx, "ASSET", null, true, false, null);
        equity = acct.account(controller, "3P" + sfx, "EQUITY", null, true, false, null);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SP" + sfx, "Synthetic Supplies " + sfx,
                "8" + String.format("%08d", Long.parseLong(sfx)) + "00000", TAX_CATEGORY, apControl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BK" + sfx, "Synthetic Bank", "77" + sfx, "OPERATING", unit, bankGl);
        bank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", "BK" + sfx).query(UUID.class).single();
        Actors.as(preparer, () -> checks.registerBooklet(bank, 1, 50, 6));
        loadBudget("100000.00");
        ap = new ApTestSupport(ctx);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    /** Global settings and rules shared by every test (rules and settings are keyed globally). */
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
                acct.account(controller, WHT_ACCOUNT, "LIABILITY", null, true, false, null));
        acct.rule(chief, controller, "CHECK", "STALE", null, null, acct.account(controller, STALE_ACCOUNT, "LIABILITY", null, true, false, null));
    }

    static final String CASH_ACCOUNT = "1D-CASHIT";

    /** The disbursing officer's cash account and PCSO as withholding agent (global, set once whichever test runs first). */
    private void cashAndAgentOnce(IdentityFixtures fx, AccountingFixtures acct) {
        if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", CASH_ACCOUNT).query(Long.class).single() > 0) {
            return;
        }
        acct.rule(chief, controller, "CASH_DISBURSEMENT", "CASH", "OPERATING", null, acct.account(controller, CASH_ACCOUNT, "ASSET", null, true, false, null));
        if (ctx.getBean(ConfigLookup.class).effective("ap.withholding-agent", AccountingFixtures.EPOCH).isEmpty()) {
            new ConfigTestSupport(ctx).approved(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"), "ap.withholding-agent",
                    "{\"tin\":\"000111222000\",\"name\":\"Synthetic Withholding Agent (test)\",\"address\":\"1 Test Avenue\",\"zip\":\"1550\","
                            + "\"signatoryName\":\"Test Signatory\",\"signatoryTin\":\"999888777000\",\"signatoryTitle\":\"Chief Accountant (test)\"}",
                    AccountingFixtures.EPOCH);
        }
    }

    private void fundCash(String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "CASH_FUNDING", "C" + sfx + amount, "IN",
                null, today, today, false, "Cash on hand", List.of(new PostingApi.Line(CASH_ACCOUNT, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    private void loadBudget(String amount) {
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,AP" + sfx + "," + expense + "," + amount + "\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "b" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
    }

    private void fundBank(String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "F" + sfx + amount, "IN",
                null, today, today, false, "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                WHERE a.code = :c""").param("c", code).query(BigDecimal.class).single();
    }

    private BigDecimal budgetStage(String column) {
        return jdbc.sql("SELECT " + column + " FROM bud.budget_line l JOIN acct.account a ON a.id = l.account_id WHERE a.code = :c")
                .param("c", expense).query(BigDecimal.class).single();
    }

    private UUID approvedVoucher(String gross) {
        var id = ap.draft(clerk, "OPERATING", unit, supplier, today, "Office supplies " + sfx, "SI-" + sfx, expense, gross);
        ap.submit(clerk, id, null);
        new WorkflowFixtures(ctx).approve("AP_DV", id, chief);
        return id;
    }

    @Test
    void aMistypedTaxCategoryStopsTheVoucherInsteadOfWithholdingNothing() {
        var typo = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SQ" + sfx, "Typo Supplies " + sfx,
                "9" + String.format("%08d", Long.parseLong(sfx)) + "00000", "ITGOOD", apControl);
        var id = ap.draft(clerk, "OPERATING", unit, typo, today, "Office supplies " + sfx, "SQ-" + sfx, expense, "1000.00");
        assertThatThrownBy(() -> ap.submit(clerk, id, null)).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "TAX_CATEGORY_UNKNOWN");
    }

    @Test
    void voucherToCheckToRelease() {
        fundBank("50000.00");
        var whtBefore = gl(WHT_ACCOUNT);
        var dv = approvedVoucher("11200.00");
        var view = ap.get(clerk, dv);
        assertThat(view.status()).isEqualTo("APPROVED");
        assertThat(view.dvNo()).startsWith("DV-OPERATING-");
        assertThat(view.taxAmount()).isEqualByComparingTo("100.00"); // 1% of 11,200 / 1.12
        assertThat(view.netAmount()).isEqualByComparingTo("11100.00");
        assertThat(gl(expense)).isEqualByComparingTo("11200");
        assertThat(gl(WHT_ACCOUNT).subtract(whtBefore)).isEqualByComparingTo("-100");
        assertThat(gl(apControl)).isEqualByComparingTo("-11100");
        assertThat(budgetStage("actual")).isEqualByComparingTo("11200");

        var check = Actors.as(preparer, () -> checks.prepare(dv, bank, today));
        assertThat(check.checkNo()).isEqualTo("000001");
        assertThat(gl(apControl)).isEqualByComparingTo("0");
        // Increment 150: the printed check carries its number as a barcode, and the scan field finds the check
        assertThat(Actors.as(treasurer, () -> ph.gov.pcso.fas.documents.internal.DocumentPrinting.print(ctx, "CHECK", check.id().toString(), java.util.Map.of())))
                .contains("alt=\"Barcode of the check number\"").contains("data:image/png;base64,");
        assertThat(ph.gov.pcso.fas.accountspayable.internal.ApScanTestSupport.links(ctx, treasurer, check.checkNo()))
                .contains("/checks?tab=life-cycle&check=" + check.id());
        assertThat(gl(bankGl)).isEqualByComparingTo("38900");

        new IdentityFixtures(ctx).activeGrant(preparer, "CHECK_SIGNATORY_1");
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.sign(check.id(), 1))).isInstanceOf(Errors.SodViolation.class);
        assertThat(Actors.as(sig1, () -> checks.sign(check.id(), 1)).status()).isEqualTo("PARTLY_SIGNED");
        new IdentityFixtures(ctx).activeGrant(sig1, "CHECK_SIGNATORY_2");
        assertThatThrownBy(() -> Actors.as(sig1, () -> checks.sign(check.id(), 2))).isInstanceOf(Errors.SodViolation.class);
        assertThatThrownBy(() -> Actors.as(disburser, () -> checks.release(check.id(), "Juan"))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(sig2, () -> checks.sign(check.id(), 2)).status()).isEqualTo("AVAILABLE");

        assertThat(Actors.as(disburser, () -> checks.release(check.id(), "Juan dela Cruz (supplier rep)")).status()).isEqualTo("RELEASED");
        assertThat(ap.get(clerk, dv).status()).isEqualTo("PAID");
        assertThat(budgetStage("actual")).isEqualByComparingTo("0");
        assertThat(budgetStage("disbursed")).isEqualByComparingTo("11200");
        // one check per voucher
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepare(dv, bank, today))).isInstanceOf(Errors.Conflict.class);
    }

    @Test
    void checksStopHardWhenFundsAreShort() {
        fundBank("1000.00");
        var dv = approvedVoucher("11200.00");
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepare(dv, bank, today)))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "INSUFFICIENT_FUNDS");
        assertThat(gl(bankGl)).isEqualByComparingTo("1000");
        assertThat(jdbc.sql("SELECT next_no FROM chk.check_booklet b JOIN cash.bank_account a ON a.id = b.bank_account_id WHERE a.code = :c")
                .param("c", "BK" + sfx).query(Long.class).single()).isEqualTo(1L); // no number consumed
    }

    @Test
    void cancelledVoucherIsReversedAndReleasesItsBudget() {
        var dv = approvedVoucher("5600.00");
        ap.requestCancel(clerk, dv, "Duplicate billing");
        new WorkflowFixtures(ctx).approve("AP_DV_CANCEL", dv, chief);
        assertThat(ap.get(clerk, dv).status()).isEqualTo("CANCELLED");
        assertThat(gl(expense)).isEqualByComparingTo("0");
        assertThat(gl(apControl)).isEqualByComparingTo("0");
        assertThat(budgetStage("actual")).isEqualByComparingTo("0");
    }

    @Test
    void cancelledCheckIsReversedAndTheVoucherCanBePaidAgain() {
        fundBank("20000.00");
        var dv = approvedVoucher("1120.00");
        var first = Actors.as(preparer, () -> checks.prepare(dv, bank, today));
        Actors.as(preparer, () -> checks.requestCancel(first.id(), "Misprinted"));
        new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, first.id(), treasurer);
        assertThat(gl(bankGl)).isEqualByComparingTo("20000");
        var second = Actors.as(preparer, () -> checks.prepare(dv, bank, today));
        assertThat(second.checkNo()).isEqualTo("000002"); // numbers are never reused
        assertThat(Actors.as(preparer, () -> checks.search("CANCELLED", bank, null, null))).extracting(CheckService.CheckView::checkNo)
                .containsExactly("000001");
    }

    @Test
    void staleCheckReturnsToTheBankAgainstALiabilityAfterApproval() {
        fundBank("20000.00");
        var dv = approvedVoucher("2240.00");
        var old = today.minusDays(200).isBefore(LocalDate.of(today.getYear(), 1, 1)) ? LocalDate.of(today.getYear(), 1, 2) : today.minusDays(200);
        var c = Actors.as(preparer, () -> checks.prepare(dv, bank, old));
        Actors.as(sig1, () -> checks.sign(c.id(), 1));
        Actors.as(sig2, () -> checks.sign(c.id(), 2));
        Actors.as(disburser, () -> checks.release(c.id(), "Payee"));
        if (old.plusDays(180).isAfter(today)) {
            assertThatThrownBy(() -> Actors.as(preparer, () -> checks.requestStale(c.id(), "Not encashed")))
                    .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "NOT_STALE_YET");
            return; // early in the year the test cannot date a check 180 days back inside an open period
        }
        var staleBefore = gl(STALE_ACCOUNT);
        Actors.as(preparer, () -> checks.requestStale(c.id(), "Not encashed within the period"));
        assertThat(gl(bankGl)).isEqualByComparingTo("17780"); // nothing posts before approval (TOR 15.8)
        new WorkflowFixtures(ctx).approve(CheckService.STALE_WORKFLOW, c.id(), treasurer);
        assertThat(gl(bankGl)).isEqualByComparingTo("20000");
        assertThat(gl(STALE_ACCOUNT).subtract(staleBefore)).isEqualByComparingTo("-2220");
    }

    @Test
    void aBatchNumbersChecksInOrderAndIsAllOrNothing() {
        fundBank("50000.00");
        var a = approvedVoucher("1120.00");
        var b = approvedVoucher("2240.00");
        var c = approvedVoucher("3360.00");
        var batch = Actors.as(preparer, () -> checks.prepareBatch(List.of(a, b), bank, today));
        assertThat(batch).extracting(CheckService.CheckView::checkNo).containsExactly("000001", "000002");
        assertThat(batch).extracting(CheckService.CheckView::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("1110.00"), new BigDecimal("2220.00"));
        // b already has a check: nothing of this batch is prepared, and no number is used
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepareBatch(List.of(c, b), bank, today))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(preparer, () -> checks.search(null, bank, null, null))).hasSize(2);
        assertThat(Actors.as(preparer, () -> checks.prepareBatch(List.of(c), bank, today))).singleElement()
                .satisfies(x -> assertThat(x.checkNo()).isEqualTo("000003"));
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepareBatch(List.of(c, c), bank, today))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> checks.prepareBatch(List.of(c), bank, today))).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void treasuryReportsFollowEachCheckFromPreparationToRelease() {
        fundBank("50000.00");
        var paid = approvedVoucher("1120.00");
        var waiting = approvedVoucher("2240.00");
        var unpaid = approvedVoucher("3360.00");
        var batch = Actors.as(preparer, () -> checks.prepareBatch(List.of(paid, waiting), bank, today));
        var released = batch.get(0);
        Actors.as(sig1, () -> checks.sign(released.id(), 1));
        Actors.as(sig2, () -> checks.sign(released.id(), 2));
        Actors.as(disburser, () -> checks.release(released.id(), "Supplier representative"));
        var bankCode = "BK" + sfx;

        // checks not yet available for release (TOR 10.1.14(8))
        assertThat(Actors.as(preparer, () -> reports.notYetAvailable(bank))).singleElement().satisfies(r -> {
            assertThat(r.checkNo()).isEqualTo("000002");
            assertThat(r.waitingFor()).isEqualTo("Both signatures");
            assertThat(r.daysSincePrepared()).isZero();
        });

        // Check Disbursement Record (TOR 10.1.14(14))
        var ckdr = Actors.as(preparer, () -> reports.checkDisbursementRecord(bank, today, today));
        assertThat(ckdr.bankAccountCode()).isEqualTo(bankCode);
        assertThat(ckdr.rows()).extracting(TreasuryReports.RecordRow::runningTotal).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("1110.00"), new BigDecimal("3330.00"));
        assertThat(ckdr.rows().getFirst().particulars()).isEqualTo("Office supplies " + sfx);

        // checks disbursed / payment register (TOR 10.1.14(4); MP-7.2-10)
        var disbursed = Actors.as(preparer, () -> reports.checksDisbursed(bank, null, today, today));
        assertThat(disbursed.rows()).singleElement().satisfies(r -> {
            assertThat(r.checkNo()).isEqualTo("000001");
            assertThat(r.gross()).isEqualByComparingTo("1120.00");
            assertThat(r.tax()).isEqualByComparingTo("10.00");
            assertThat(r.net()).isEqualByComparingTo("1110.00");
            assertThat(r.releasedTo()).isEqualTo("Supplier representative");
            assertThat(r.releasedOn()).isEqualTo(today);
            assertThat(r.dvNo()).startsWith("DV-OPERATING-");
        });

        // time monitoring per preparer (TOR 10.1.14(10)): the checks of this test's preparer
        var times = Actors.as(preparer, () -> reports.preparationTimes(today, today));
        assertThat(times.rows()).anySatisfy(r -> {
            assertThat(r.preparedBy()).isEqualTo("Check Preparer");
            assertThat(r.checks()).isGreaterThanOrEqualTo(2);
            assertThat(r.avgHoursApprovalToPreparation()).isNotNull();
            assertThat(r.avgHoursPreparationToAvailable()).isNotNull();
            assertThat(r.notYetReleased()).isGreaterThanOrEqualTo(1);
        });

        // per fund (TOR 15.4) and the cash requirement (TOR 15.1)
        assertThat(Actors.as(preparer, () -> reports.byFund(today, today))).anySatisfy(r -> {
            assertThat(r.fundCode()).isEqualTo("OPERATING");
            assertThat(r.prepared()).isGreaterThanOrEqualTo(2);
            assertThat(r.released()).isGreaterThanOrEqualTo(1);
            assertThat(r.outstanding()).isGreaterThanOrEqualTo(1);
        });
        var requirement = Actors.as(preparer, () -> reports.cashRequirement("OPERATING"));
        assertThat(requirement).singleElement().satisfies(f -> {
            assertThat(f.vouchers()).anySatisfy(v -> {
                assertThat(v.dvId()).isEqualTo(unpaid);
                assertThat(v.checkPrepared()).isFalse();
                assertThat(v.net()).isEqualByComparingTo("3330.00");
            });
            assertThat(f.vouchers()).anySatisfy(v -> {
                assertThat(v.dvId()).isEqualTo(waiting);
                assertThat(v.checkPrepared()).isTrue(); // listed, but its check already reduced the bank balance
            });
            assertThat(f.vouchers()).noneSatisfy(v -> assertThat(v.dvId()).isEqualTo(paid));
            assertThat(f.required()).isGreaterThanOrEqualTo(new BigDecimal("3330.00"));
        });

        // stale monitoring (TOR 15.7): a check released today is not due
        var stale = Actors.as(preparer, () -> reports.stale(today));
        assertThat(stale.staleAfterDays()).isEqualTo(180);
        assertThat(stale.due()).noneSatisfy(r -> assertThat(r.checkId()).isEqualTo(released.id()));

        assertThatThrownBy(() -> Actors.as(clerk, () -> reports.notYetAvailable(bank))).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void aVoucherPaidInCashIsRecordedOnceAndNeverAlsoByCheck() {
        fundCash("5000.00");
        fundBank("5000.00");
        var cash = new ph.gov.pcso.fas.cashmanagement.internal.CashTestSupport(ctx);
        var dv = approvedVoucher("1120.00");
        assertThatThrownBy(() -> cash.payInCash(disburser, dv, today, " ")).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> cash.payInCash(preparer, dv, today, "Rep")).isInstanceOf(Errors.Forbidden.class);
        cash.payInCash(disburser, dv, today, "Supplier representative");
        assertThat(ap.get(clerk, dv).status()).isEqualTo("PAID");
        assertThat(gl(apControl)).isEqualByComparingTo("0");
        assertThat(budgetStage("disbursed")).isEqualByComparingTo("1120");
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepare(dv, bank, today))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> cash.payInCash(disburser, dv, today, "Again")).isInstanceOf(Errors.Conflict.class);
        var dvNo = ap.get(clerk, dv).dvNo();
        assertThat(cash.cashPaidVouchers(disburser, CASH_ACCOUNT, today, today)).anySatisfy(l -> assertThat(l).startsWith(dvNo + "|1110|"));

        // a voucher whose check is under way can be neither paid in cash nor cancelled
        var withCheck = approvedVoucher("2240.00");
        var check = Actors.as(preparer, () -> checks.prepare(withCheck, bank, today));
        assertThatThrownBy(() -> cash.payInCash(disburser, withCheck, today, "Rep")).isInstanceOf(Errors.Conflict.class)
                .hasFieldOrPropertyWithValue("code", "DV_PAYMENT_IN_PROGRESS");
        assertThatThrownBy(() -> ap.requestCancel(clerk, withCheck, "Duplicate")).isInstanceOf(Errors.RuleViolation.class);
        // once the check is cancelled the voucher is free again
        Actors.as(preparer, () -> checks.requestCancel(check.id(), "Misprinted"));
        new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, check.id(), treasurer);
        cash.payInCash(disburser, withCheck, today, "Supplier representative");
        assertThat(ap.get(clerk, withCheck).status()).isEqualTo("PAID");

        // cash on hand must cover the payment: 5,000 less 1,110 and 2,220 leaves 1,670
        var tooBig = approvedVoucher("2240.00");
        assertThatThrownBy(() -> cash.payInCash(disburser, tooBig, today, "Rep")).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "INSUFFICIENT_CASH");

        // the forecast expects the unpaid voucher, not the paid ones (MP-6.2-10)
        var items = new ph.gov.pcso.fas.financialreporting.internal.ReportingTestSupport(ctx).forecastItems(chief, "OPERATING");
        var tooBigNo = ap.get(clerk, tooBig).dvNo();
        assertThat(items).contains("OUT|Disbursement voucher|" + tooBigNo + "|2220");
        assertThat(items).noneSatisfy(i -> assertThat(i).contains("|" + dvNo + "|"));
    }

    /** A test currency of its own with an approved rate of 50.00 today, and its realized-difference rules (TOR 1.14). */
    private String[] testCurrency(AccountingFixtures acct) {
        var n = System.nanoTime();
        var code = "P" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        while (jdbc.sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            n++;
            code = "P" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        }
        var accountant = user(new IdentityFixtures(ctx), "Accountant", "ACCOUNTANT");
        acct.currency(accountant, code, "Test dollar", 2);
        acct.rate(accountant, chief, code, today, "50.00", "Reference rate (test)");
        var gain = acct.account(controller, "4G" + sfx, "INCOME", null, true, false, null);
        var loss = acct.account(controller, "5L" + sfx, "EXPENSE", null, true, false, null);
        acct.rule(chief, controller, "FX_REALIZED", "GAIN", "OPERATING", code, gain);
        acct.rule(chief, controller, "FX_REALIZED", "LOSS", "OPERATING", code, loss);
        // revaluation rules too, so a later fund-wide revaluation by another test can revalue this currency
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_GAIN", "OPERATING", code, gain);
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_LOSS", "OPERATING", code, loss);
        return new String[] {code, gain, loss};
    }

    @Test
    void aForeignCurrencyVoucherIsBookedAtTheApprovedRateAndItsCheckPostsTheRealizedDifference() {
        var acct = new AccountingFixtures(ctx);
        var t = testCurrency(acct);
        var cur = t[0];
        fundBank("100000.00");
        var vouchers = new ForeignVoucherSupport(ctx);
        // an own rate without a reason is refused
        assertThatThrownBy(() -> vouchers.draft(clerk, "OPERATING", unit, supplier, today, "Software " + sfx, "FX-" + sfx, expense, cur, "112.00", "51.00", " "))
                .isInstanceOf(Errors.RuleViolation.class).satisfies(e -> assertThat(((ph.gov.pcso.fas.shared.error.DomainException) e).violations())
                        .anySatisfy(x -> assertThat(x.code()).isEqualTo("RATE_OVERRIDE_REASON")));
        // 112.00 at 50.00 = 5,600.00; 1% withheld on 5,000.00 = 50.00 (kept in pesos); net 5,550.00 = 111.00 in the currency
        var dv = vouchers.draft(clerk, "OPERATING", unit, supplier, today, "Software " + sfx, "FX-" + sfx, expense, cur, "112.00", null, null);
        ap.submit(clerk, dv, null);
        new WorkflowFixtures(ctx).approve("AP_DV", dv, chief);
        var v = vouchers.get(clerk, dv);
        assertThat(v.currency()).isEqualTo(cur);
        assertThat(v.rate()).isEqualByComparingTo("50.00");
        assertThat(v.gross()).isEqualByComparingTo("5600.00");
        assertThat(v.net()).isEqualByComparingTo("5550.00");
        assertThat(v.fcGross()).isEqualByComparingTo("112.00");
        assertThat(v.fcNet()).isEqualByComparingTo("111.00");
        assertThat(gl(apControl)).isEqualByComparingTo("-5550.00");
        assertThat(budgetStage("actual")).isEqualByComparingTo("5600");
        assertThat(foreign(apControl, cur)).isEqualByComparingTo("-111.00");

        // paid from a peso account at the bank's rate of 51.00 (with its reason): 5,661.00 out of the bank, a loss of 111.00
        var drawn = new ForeignCheckSupport(ctx).prepare(preparer, dv, bank, today, "51.00", "Bank's selling rate on the day (test)");
        assertThat(drawn.amount()).isEqualByComparingTo("5661.00");
        assertThat(drawn.foreignAmount()).isEqualByComparingTo("111.00");
        assertThat(drawn.realizedFx()).isEqualByComparingTo("-111.00");
        assertThat(gl(apControl)).isEqualByComparingTo("0");
        assertThat(foreign(apControl, cur)).isEqualByComparingTo("0");
        assertThat(gl(t[2])).isEqualByComparingTo("111.00");
        assertThat(gl(bankGl)).isEqualByComparingTo("94339.00");

        // a bank account in the currency, funded with 1,000.00: it pays vouchers in that currency only
        var fxGl = acct.account(controller, "1F" + sfx, "ASSET", null, true, false, null);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BF" + sfx, "Synthetic Bank", "78" + sfx, "OPERATING", unit, fxGl, cur);
        var fxBank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", "BF" + sfx).query(UUID.class).single();
        Actors.as(preparer, () -> checks.registerBooklet(fxBank, 1, 50, 6));
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "FX" + sfx, "IN", null, today, today, false,
                "Funding in " + cur, List.of(new PostingApi.Line(fxGl, "OPERATING", unit, new BigDecimal("50000.00"), null, null, null, null,
                        new PostingApi.Foreign(cur, new BigDecimal("1000.00"), BigDecimal.ZERO, new BigDecimal("50"))),
                        new PostingApi.Line(equity, "OPERATING", unit, null, new BigDecimal("50000.00"), null, null, null))))));
        var peso = approvedVoucher("1120.00");
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.prepare(peso, fxBank, today))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "CURRENCY_MISMATCH");
        var dv2 = vouchers.draft(clerk, "OPERATING", unit, supplier, today, "Licence " + sfx, "FY-" + sfx, expense, cur, "56.00", null, null);
        ap.submit(clerk, dv2, null);
        new WorkflowFixtures(ctx).approve("AP_DV", dv2, chief);
        // 56.00 = 2,800.00; 1% of 2,500.00 withheld = 25.00 = 0.50: the check is for 55.50 (2,775.00) at the same rate, no difference
        var second = new ForeignCheckSupport(ctx).prepare(preparer, dv2, fxBank, today, null, null);
        assertThat(second.foreignAmount()).isEqualByComparingTo("55.50");
        assertThat(second.amount()).isEqualByComparingTo("2775.00");
        assertThat(second.realizedFx()).isEqualByComparingTo("0");
        assertThat(gl(fxGl)).isEqualByComparingTo("47225.00");
        assertThat(foreign(fxGl, cur)).isEqualByComparingTo("944.50");
    }

    private BigDecimal foreign(String account, String currency) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.fc_debit - l.fc_credit), 0) FROM acct.journal_line l JOIN acct.account a ON a.id = l.account_id
                WHERE a.code = :a AND l.fc_currency = :c""").param("a", account).param("c", currency).query(BigDecimal.class).single();
    }

    @Test
    void bir2307ShowsTheQuartersIncomePaymentsAndTaxWithheldPerAtc() {
        approvedVoucher("1120.00");
        approvedVoucher("2240.00");
        var quarter = (today.getMonthValue() - 1) / 3 + 1;
        var month = (today.getMonthValue() - 1) % 3;
        var cert = ap.bir2307(clerk, supplier, today.getYear(), quarter);
        assertThat(cert.payeeName()).isEqualTo("Synthetic Supplies " + sfx);
        assertThat(cert.payeeTin()).matches("\\d{3}-\\d{3}-\\d{3}-00000");
        assertThat(cert.payorName()).isEqualTo("Synthetic Withholding Agent (test)");
        assertThat(cert.payorTin()).isEqualTo("000-111-222-000");
        // bases net of VAT: 1,000 + 2,000 in this month of the quarter; 1% withheld
        var amounts = new String[] {"0.00", "0.00", "0.00"};
        amounts[month] = "3000.00";
        assertThat(cert.rows()).containsExactly("EXPANDED|ITW1|" + String.join("|", amounts) + "|3000.00|30.00",
                "TOTAL|null|" + String.join("|", amounts) + "|3000.00|30.00");
        assertThat(new ApTestSupport(ctx).bir2307Payees(clerk, today.getYear(), quarter)).contains("Synthetic Supplies " + sfx + "|30");
        assertThatThrownBy(() -> ap.bir2307(clerk, supplier, today.getYear(), 5)).isInstanceOf(Errors.RuleViolation.class);
    }

    /** Increment 72: the signatories follow the check-signing routing's amount bands; a third signature above the band. */
    @Test
    void thirdSignatoryAboveTheAmountBand() {
        fundBank("120000.00");
        var big = approvedVoucher("70000.00");
        var small = approvedVoucher("20000.00");
        var sig3 = user(new IdentityFixtures(ctx), "Signatory Three", "CHECK_SIGNATORY_3");
        var wf = new WorkflowFixtures(ctx);
        CheckService.CheckView bigCheck, smallCheck;
        wf.route(ctx, CheckService.SIGN_WORKFLOW, new Object[] {"Countersignature", "chk:check:sign1", null},
                new Object[] {"Principal signature", "chk:check:sign2", null}, new Object[] {"Third signature", "chk:check:sign3", "60000"});
        try {
            bigCheck = Actors.as(preparer, () -> checks.prepare(big, bank, today));
            smallCheck = Actors.as(preparer, () -> checks.prepare(small, bank, today));
        } finally {
            // back to two signatures for the other tests (checks already prepared keep their routing)
            wf.route(ctx, CheckService.SIGN_WORKFLOW, new Object[] {"Countersignature", "chk:check:sign1", null},
                    new Object[] {"Principal signature", "chk:check:sign2", null});
        }
        assertThat(bigCheck.signaturesRequired()).isEqualTo(3);
        assertThat(bigCheck.nextSignature()).isEqualTo(1);
        assertThat(smallCheck.signaturesRequired()).isEqualTo(2);
        // the signatures come in the routing's order
        assertThatThrownBy(() -> Actors.as(sig2, () -> checks.sign(bigCheck.id(), 2))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(sig1, () -> checks.sign(bigCheck.id(), 1)).status()).isEqualTo("PARTLY_SIGNED");
        var two = Actors.as(sig2, () -> checks.sign(bigCheck.id(), 2));
        assertThat(two.status()).isEqualTo("PARTLY_SIGNED");
        assertThat(two.nextSignature()).isEqualTo(3);
        assertThatThrownBy(() -> Actors.as(disburser, () -> checks.release(bigCheck.id(), "Juan"))).isInstanceOf(Errors.Conflict.class);
        var three = Actors.as(sig3, () -> checks.sign(bigCheck.id(), 3));
        assertThat(three.status()).isEqualTo("AVAILABLE");
        assertThat(three.signed3()).isTrue();
        assertThat(jdbc.sql("SELECT signed3_by FROM chk.[check] WHERE public_id = :id").param("id", bigCheck.id()).query(Long.class).single())
                .isEqualTo(sig3);
        // below the band two signatures make the check available; no third is asked
        Actors.as(sig1, () -> checks.sign(smallCheck.id(), 1));
        assertThat(Actors.as(sig2, () -> checks.sign(smallCheck.id(), 2)).status()).isEqualTo("AVAILABLE");
        assertThatThrownBy(() -> Actors.as(sig3, () -> checks.sign(smallCheck.id(), 3))).isInstanceOf(Errors.Conflict.class);
    }

    @Autowired
    CheckStatusReports statusReports;

    /**
     * The check reports of TOR 10.1.14: a spoiled check, one available for release and one still waiting for its
     * principal signature, each in its report with its status, signatories in order and times, and the bank account's
     * Checks and ADA Disbursements Record agreeing with the books (TOR 10.1.6, 10.1.14(6)–(10), (14)).
     */
    @Test
    @Tag("TOR-10.1.14")
    void checkReportsFollowEachCheckThroughItsLife() {
        fundBank("50000.00");
        var spoiled = Actors.as(preparer, () -> checks.prepare(approvedVoucher("1120.00"), bank, today));
        Actors.as(preparer, () -> checks.requestCancel(spoiled.id(), "Form torn in the printer", "SPOILED"));
        new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, spoiled.id(), treasurer);
        var ready = Actors.as(preparer, () -> checks.prepare(approvedVoucher("2240.00"), bank, today));
        Actors.as(sig1, () -> checks.sign(ready.id(), 1));
        Actors.as(sig2, () -> checks.sign(ready.id(), 2));
        var waiting = Actors.as(preparer, () -> checks.prepare(approvedVoucher("3360.00"), bank, today));
        Actors.as(sig1, () -> checks.sign(waiting.id(), 1));
        assertThatThrownBy(() -> Actors.as(preparer, () -> checks.requestCancel(waiting.id(), "x", "LOST"))).isInstanceOf(Errors.RuleViolation.class);
        var only = CheckStatusReports.Filters.of(bank, null, null);

        var cancelled = Actors.as(preparer, () -> statusReports.cancelled(today, today, only));
        assertThat(cancelled.rows()).singleElement().satisfies(r -> {
            assertThat(r.kind()).isEqualTo("SPOILED");
            assertThat(r.checkNo()).isEqualTo(spoiled.checkNo());
            assertThat(r.approvedBy()).isNotBlank();
        });
        var available = Actors.as(preparer, () -> statusReports.availableForRelease(only));
        assertThat(available.rows()).singleElement().satisfies(r -> {
            assertThat(r.checkNo()).isEqualTo(ready.checkNo());
            assertThat(r.signatures()).extracting(CheckStatusReports.Signature::level).containsExactly(1, 2);
            assertThat(r.signatures().get(0).signedBy()).isNotEqualTo(r.signatures().get(1).signedBy());
        });
        var notYet = Actors.as(preparer, () -> statusReports.notYetAvailable(only));
        assertThat(notYet.rows()).singleElement().satisfies(r -> {
            assertThat(r.checkNo()).isEqualTo(waiting.checkNo());
            assertThat(r.reason()).isNotBlank();
        });
        var status = Actors.as(preparer, () -> statusReports.status(today, today, only));
        assertThat(status.checks()).isEqualTo(3);
        assertThat(status.rows()).extracting(CheckStatusReports.StatusRow::category).containsExactlyInAnyOrder("SPOILED", "ON_HAND", "PREPARED");
        var times = Actors.as(preparer, () -> statusReports.timeMonitor(today, today, only));
        assertThat(times.checks()).hasSize(2); // the spoiled check is left out
        assertThat(times.users()).singleElement().satisfies(u -> assertThat(u.notYetReleased()).isEqualTo(2));

        var record = Actors.as(preparer, () -> statusReports.checkAdaRecord(bank, today, today));
        assertThat(record.closing()).isEqualByComparingTo(gl(bankGl));
        assertThat(record.checks()).isEqualByComparingTo(ready.amount().add(waiting.amount()));
        assertThat(record.rows()).filteredOn(r -> "PER_BOOKS".equals(r.status())).singleElement() // the funding entry, posted straight to the books
                .satisfies(r -> assertThat(r.deposit()).isEqualByComparingTo("50000.00"));
    }
}
