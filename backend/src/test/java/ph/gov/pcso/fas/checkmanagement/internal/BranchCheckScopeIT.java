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
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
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
 * Branch-scoped access in check management (Inc 164; TOR 1.6, 15.x, 27.2.10; F-security-model tests SEC-XBRANCH-CHK-*):
 * a check belongs to the office and fund of its bank account. A Cebu preparer and signatory see, prepare and sign
 * Cebu's checks only, from Cebu's accounts, for Cebu's vouchers; another branch's check is not found; head office
 * handles every office. Accounts, amounts and names are synthetic.
 */
@Tag("TOR-1.6")
@Tag("TOR-27.2.10")
class BranchCheckScopeIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CheckService checks;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    final String sfx = Long.toString(System.nanoTime() % 1_000_000);
    long clerk, chief, controller, preparer, maker, checker, cebuPreparer, cebuSignatory;
    String expense, apControl;
    UUID cebu, davao, supplier, cebuBank, davaoBank, cebuDv, davaoDv, davaoDv2, cebuCheck, davaoCheck;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        preparer = user(fx, "Check Preparer", "CHECK_PREPARER");
        maker = user(fx, "Config Maker", "CONFIG_MAKER");
        checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        var treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        var treasurer = user(fx, "Treasurer", "TREASURER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (PayablesAndChecksIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            once(acct);
        }
        var org = new OrgFixtures(ctx);
        var ho = org.typed(chief, "KH" + sfx, "HEAD_OFFICE", null, AccountingFixtures.EPOCH);
        cebu = org.typed(chief, "KC" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        davao = org.typed(chief, "KD" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5K" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2K" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var equity = acct.account(controller, "3K" + sfx, "EQUITY", null, true, false, null);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SK" + sfx, "Branch Scope Supplies " + sfx,
                "6" + String.format("%08d", Long.parseLong(sfx)) + "00000", PayablesAndChecksIT.TAX_CATEGORY, apControl);
        var cash = new CashFixtures(ctx);
        var cebuGl = acct.account(controller, "1KC" + sfx, "ASSET", null, true, false, null);
        var davaoGl = acct.account(controller, "1KD" + sfx, "ASSET", null, true, false, null);
        cash.bankAccount(treasuryOfficer, treasurer, "KC" + sfx, "Synthetic Bank", "71" + sfx, "OPERATING", cebu, cebuGl);
        cash.bankAccount(treasuryOfficer, treasurer, "KD" + sfx, "Synthetic Bank", "72" + sfx, "OPERATING", davao, davaoGl);
        cebuBank = bank("KC" + sfx);
        davaoBank = bank("KD" + sfx);
        Actors.as(preparer, () -> checks.registerBooklet(cebuBank, 1, 50, 6));
        Actors.as(preparer, () -> checks.registerBooklet(davaoBank, 1, 50, 6));
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,KC" + sfx + "," + expense + ",100000.00\n"
                + today.getYear() + ",OPERATING,KD" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "k" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        fund(cebu, cebuGl, equity);
        fund(davao, davaoGl, equity);
        cebuDv = approvedVoucher(cebu, "1120.00");
        davaoDv = approvedVoucher(davao, "2240.00");
        davaoDv2 = approvedVoucher(davao, "3360.00");
        cebuCheck = Actors.as(preparer, () -> checks.prepare(cebuDv, cebuBank, today)).id();
        davaoCheck = Actors.as(preparer, () -> checks.prepare(davaoDv, davaoBank, today)).id();

        var cebuId = scopes.idOf(cebu).orElseThrow();
        cebuPreparer = fx.user("Cebu Check Preparer");
        fx.activeGrant(cebuPreparer, "CHECK_PREPARER", cebuId, true);
        cebuSignatory = fx.user("Cebu Signatory");
        fx.activeGrant(cebuSignatory, "CHECK_SIGNATORY_1", cebuId, true);
    }

    /** The same global settings as PayablesAndChecksIT and CheckLifeCycleGapsIT, whichever class runs first. */
    private void once(AccountingFixtures acct) {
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

    private UUID bank(String code) {
        return jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    private void fund(UUID unit, String bankGl, String equity) {
        var a = new BigDecimal("50000.00");
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "KF" + unit + sfx, "IN", null, today, today,
                false, "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    private UUID approvedVoucher(UUID unit, String gross) {
        var ap = new ApTestSupport(ctx);
        var id = ap.draft(clerk, "OPERATING", unit, supplier, today, "Branch scope supplies " + sfx, "KS-" + sfx + gross, expense, gross);
        ap.submit(clerk, id, null);
        new WorkflowFixtures(ctx).approve("AP_DV", id, chief);
        return id;
    }

    /** SEC-XBRANCH-CHK-01: the check register of a branch lists its own checks; another branch's account is not found. */
    @Test
    void aBranchSeesItsOwnChecksOnly() {
        var mine = Actors.as(cebuPreparer, () -> checks.search(null, null, today, today)).stream().map(CheckService.CheckView::id).toList();
        assertThat(mine).contains(cebuCheck).doesNotContain(davaoCheck);
        assertThat(Actors.as(preparer, () -> checks.search(null, null, today, today)).stream().map(CheckService.CheckView::id).toList())
                .contains(cebuCheck, davaoCheck);
        assertThatThrownBy(() -> Actors.as(cebuPreparer, () -> checks.booklets(davaoBank))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(cebuPreparer, () -> checks.booklets(cebuBank))).isNotEmpty();
    }

    /** SEC-XBRANCH-CHK-02: another branch's check cannot be signed: it is not found. */
    @Test
    void anotherBranchsCheckIsNotFound() {
        assertThatThrownBy(() -> Actors.as(cebuSignatory, () -> checks.sign(davaoCheck, 1))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(cebuSignatory, () -> checks.sign(cebuCheck, 1)).id()).isEqualTo(cebuCheck);
    }

    /** SEC-XBRANCH-CHK-03: a branch prepares checks on its own accounts, for its own offices' vouchers only. */
    @Test
    void aBranchPreparesChecksForItsOwnVouchersFromItsOwnAccounts() {
        assertThatThrownBy(() -> Actors.as(cebuPreparer, () -> checks.prepare(davaoDv2, davaoBank, today))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(cebuPreparer, () -> checks.prepare(davaoDv2, cebuBank, today))).isInstanceOf(Errors.NotFound.class);
    }
}
