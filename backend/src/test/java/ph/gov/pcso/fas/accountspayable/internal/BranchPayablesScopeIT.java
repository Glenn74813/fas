package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Branch-scoped access in accounts payable (Inc 165; TOR 1.6, 12.x, 27.2.10; F-security-model tests SEC-XBRANCH-AP-*):
 * a Cebu AP clerk sees, opens and prepares Cebu's vouchers only; another branch's voucher is not found and one cannot
 * be prepared for another branch; head office sees every office. Accounts, amounts and names are synthetic.
 */
@Tag("TOR-1.6")
@Tag("TOR-27.2.10")
class BranchPayablesScopeIT extends SqlServerIntegrationTest {

    static final String TAX_CATEGORY = "ITGOODS"; // as PayablesAndChecksIT
    static final String WHT_ACCOUNT = "2W-APIT";
    static final String STALE_ACCOUNT = "2S-APIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    VoucherService vouchers;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    JdbcClient jdbc;

    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    final String sfx = Long.toString(System.nanoTime() % 1_000_000);
    long clerk, chief, controller, maker, checker, cebuClerk;
    String expense;
    UUID cebu, davao, supplier, cebuDv, davaoDv;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        maker = user(fx, "Config Maker", "CONFIG_MAKER");
        checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (ph.gov.pcso.fas.support.SqlServerIntegrationTest.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            once(acct);
        }
        var org = new OrgFixtures(ctx);
        var ho = org.typed(chief, "PH" + sfx, "HEAD_OFFICE", null, AccountingFixtures.EPOCH);
        cebu = org.typed(chief, "PC" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        davao = org.typed(chief, "PD" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5P" + sfx, "EXPENSE", null, true, false, null);
        var apControl = acct.account(controller, "2P" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SP" + sfx, "Branch Payables Supplies " + sfx,
                "7" + String.format("%08d", Long.parseLong(sfx)) + "00000", TAX_CATEGORY, apControl);
        var ap = new ApTestSupport(ctx);
        cebuDv = ap.draft(clerk, "OPERATING", cebu, supplier, today, "Cebu supplies " + sfx, "PC-" + sfx, expense, "1120.00");
        davaoDv = ap.draft(clerk, "OPERATING", davao, supplier, today, "Davao supplies " + sfx, "PD-" + sfx, expense, "2240.00");
        cebuClerk = fx.user("Cebu AP Clerk");
        fx.activeGrant(cebuClerk, "AP_CLERK", scopes.idOf(cebu).orElseThrow(), true);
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
                acct.account(controller, WHT_ACCOUNT, "LIABILITY", null, true, false, null));
        acct.rule(chief, controller, "CHECK", "STALE", null, null,
                acct.account(controller, STALE_ACCOUNT, "LIABILITY", null, true, false, null));
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    /** SEC-XBRANCH-AP-01: a branch's voucher list holds its own vouchers; head office sees both. */
    @Test
    void aBranchListsItsOwnVouchersOnly() {
        var mine = Actors.as(cebuClerk, () -> vouchers.search(null, null, supplier, today, today)).stream().map(VoucherService.VoucherView::id).toList();
        assertThat(mine).containsExactly(cebuDv);
        var page = Actors.as(cebuClerk, () -> vouchers.searchPage(null, null, supplier, today, today, ph.gov.pcso.fas.shared.web.PageView.request(0, 50, null, null, VoucherService.SORTABLE, "dvDate")));
        assertThat(page.items()).extracting(VoucherService.VoucherView::id).containsExactly(cebuDv);
        assertThat(page.total()).isEqualTo(1);
        assertThat(Actors.as(clerk, () -> vouchers.search(null, null, supplier, today, today)).stream().map(VoucherService.VoucherView::id).toList())
                .contains(cebuDv, davaoDv);
    }

    /** SEC-XBRANCH-AP-02: another branch's voucher is not found; one cannot be prepared for another branch. */
    @Test
    void anotherBranchsVoucherIsNotFoundAndCannotBePrepared() {
        assertThatThrownBy(() -> Actors.as(cebuClerk, () -> vouchers.get(davaoDv))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(cebuClerk, () -> vouchers.get(cebuDv)).id()).isEqualTo(cebuDv);
        var ap = new ApTestSupport(ctx);
        assertThatThrownBy(() -> ap.draft(cebuClerk, "OPERATING", davao, supplier, today, "Not mine " + sfx, "PX-" + sfx, expense, "10.00"))
                .isInstanceOf(Errors.Forbidden.class);
        assertThat(ap.draft(cebuClerk, "OPERATING", cebu, supplier, today, "Mine " + sfx, "PY-" + sfx, expense, "10.00")).isNotNull();
    }
}
