package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Inter-branch accounting (TOR 1.6, 6.8, 6.9) on SQL Server: entries post both reciprocal sides, the reconciliation finds
 * a one-sided entry, and the consolidated trial balance offsets the reciprocal accounts. FY 2188 and the reciprocal
 * accounts belong to this test.
 */
@Tag("TOR-6.8")
@Tag("TOR-6.9")
class InterBranchIT extends SqlServerIntegrationTest {

    static final int YEAR = 2188;
    static final String DUE_FROM = "1IB-DFIT";
    static final String DUE_TO = "2IB-DTIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    InterBranchService interBranch;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    @Test
    void entriesPostBothSidesAndTheReconciliationAndConsolidationOffsetThem() {
        var fx = new IdentityFixtures(ctx);
        var accountant = fx.user("Accountant");
        fx.activeGrant(accountant, "ACCOUNTANT");
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var clerk = fx.user("AP Clerk");
        fx.activeGrant(clerk, "AP_CLERK");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (InterBranchIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", DUE_FROM).query(Long.class).single() == 0) {
                acct.account(controller, DUE_FROM, "ASSET", null, true, false, null);
                acct.account(controller, DUE_TO, "LIABILITY", null, true, false, null);
                var maker = fx.user("Config Maker");
                fx.activeGrant(maker, "CONFIG_MAKER");
                var checker = fx.user("Config Approver");
                fx.activeGrant(checker, "CONFIG_APPROVER");
                new ConfigTestSupport(ctx).approved(maker, checker, InterBranchService.KEY,
                        "{\"dueFromBranches\":\"" + DUE_FROM + "\",\"dueToHeadOffice\":\"" + DUE_TO + "\",\"branchTypes\":[\"BRANCH\"]}", AccountingFixtures.EPOCH);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var orgFx = new OrgFixtures(ctx);
        var ho = orgFx.unit(chief, "IH" + sfx, AccountingFixtures.EPOCH);
        var branch = orgFx.typed(chief, "IB" + sfx, "BRANCH", null, AccountingFixtures.EPOCH);
        var branchOffice = orgFx.child(chief, "IC" + sfx, branch, AccountingFixtures.EPOCH);
        var hoCash = acct.account(controller, "1IH" + sfx, "ASSET", null, true, false, null);
        var branchCash = acct.account(controller, "1IC" + sfx, "ASSET", null, true, false, null);
        var date = LocalDate.of(YEAR, 3, 15);

        // the head office funds the branch with 10,000; the branch remits 2,500
        var funded = Actors.as(accountant, () -> interBranch.post(new InterBranchService.EntryInput(date, "OPERATING", ho, branchOffice, hoCash, branchCash,
                new BigDecimal("10000.00"), "HO_TO_BRANCH", "Revolving fund of the branch")));
        assertThat(funded.branchCode()).isEqualTo("IB" + sfx);
        Actors.as(accountant, () -> interBranch.post(new InterBranchService.EntryInput(date, "OPERATING", ho, branchOffice, hoCash, branchCash,
                new BigDecimal("2500.00"), "BRANCH_TO_HO", "Remittance of collections")));
        var lines = jdbc.sql("""
                SELECT a.code, u.code, l.debit - l.credit, l.subledger_ref FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id JOIN org.org_unit u ON u.id = l.org_unit_id WHERE j.public_id = :j ORDER BY l.id""")
                .param("j", funded.journalId()).query((rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getBigDecimal(3).setScale(2) + "|"
                        + rs.getString(4)).list();
        assertThat(lines).containsExactly(DUE_FROM + "|IH" + sfx + "|10000.00|IB" + sfx, hoCash + "|IH" + sfx + "|-10000.00|null",
                branchCash + "|IC" + sfx + "|10000.00|null", DUE_TO + "|IC" + sfx + "|-10000.00|null");

        // the units must be on the right side, and the reciprocal accounts are not the other account
        assertThatThrownBy(() -> Actors.as(accountant, () -> interBranch.post(new InterBranchService.EntryInput(date, "OPERATING", branchOffice, branchOffice,
                hoCash, branchCash, BigDecimal.TEN, "HO_TO_BRANCH", "x")))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("head-office");
        assertThatThrownBy(() -> Actors.as(accountant, () -> interBranch.post(new InterBranchService.EntryInput(date, "OPERATING", ho, ho, hoCash, branchCash,
                BigDecimal.TEN, "HO_TO_BRANCH", "x")))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("branch");
        assertThatThrownBy(() -> Actors.as(accountant, () -> interBranch.post(new InterBranchService.EntryInput(date, "OPERATING", ho, branchOffice, DUE_TO,
                branchCash, BigDecimal.TEN, "HO_TO_BRANCH", "x")))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> interBranch.post(new InterBranchService.EntryInput(date, "OPERATING", ho, branchOffice, hoCash,
                branchCash, BigDecimal.TEN, "HO_TO_BRANCH", "x")))).isInstanceOf(Errors.Forbidden.class);

        // a 300 transfer the head office booked and the branch has not yet (in transit)
        var onesided = LocalDate.of(YEAR, 3, 20);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("ib-it", "TEST", "TRANSIT-" + sfx, "POSTED", null, onesided, onesided,
                false, "Supplies sent to the branch", List.of(new PostingApi.Line(DUE_FROM, "OPERATING", ho, new BigDecimal("300.00"), null, null, "BRANCH", "IB" + sfx),
                        new PostingApi.Line(hoCash, "OPERATING", ho, null, new BigDecimal("300.00"), null, null, null))))));

        // TOR 6.8: the reciprocal reconciliation finds it
        var end = LocalDate.of(YEAR, 3, 31);
        var r = Actors.as(accountant, () -> interBranch.reconcile(end, "OPERATING"));
        assertThat(r.branches()).filteredOn(b -> b.branchCode().equals("IB" + sfx)).singleElement().satisfies(b -> {
            assertThat(b.headOfficeBalance()).isEqualByComparingTo("7800.00");
            assertThat(b.branchBalance()).isEqualByComparingTo("7500.00");
            assertThat(b.difference()).isEqualByComparingTo("300.00");
            assertThat(b.unmatched()).singleElement().satisfies(i -> {
                assertThat(i.side()).isEqualTo("HEAD_OFFICE_ONLY");
                assertThat(i.amount()).isEqualByComparingTo("300.00");
                assertThat(i.description()).isEqualTo("Supplies sent to the branch");
            });
        });
        // before the one-sided entry, it reconciled
        assertThat(Actors.as(accountant, () -> interBranch.reconcile(date, "OPERATING")).branches()).filteredOn(b -> b.branchCode().equals("IB" + sfx))
                .singleElement().satisfies(b -> assertThat(b.difference()).isEqualByComparingTo("0.00"));

        // TOR 6.9: consolidation offsets the reciprocal accounts; what is left is the 300 in transit
        var c = Actors.as(accountant, () -> interBranch.consolidate(end, "OPERATING"));
        assertThat(c.branches()).contains("IB" + sfx);
        assertThat(c.rows()).filteredOn(x -> x.accountCode().equals(hoCash)).singleElement().satisfies(x -> {
            assertThat(x.headOffice()).isEqualByComparingTo("-7800.00");
            assertThat(x.consolidated()).isEqualByComparingTo("-7800.00");
        });
        assertThat(c.rows()).filteredOn(x -> x.accountCode().equals(branchCash)).singleElement().satisfies(x -> {
            assertThat(x.branches().get("IB" + sfx)).isEqualByComparingTo("7500.00");
            assertThat(x.headOffice()).isEqualByComparingTo("0.00");
        });
        assertThat(c.rows()).filteredOn(x -> x.accountCode().equals(DUE_FROM) || x.accountCode().equals(DUE_TO))
                .allSatisfy(x -> assertThat(x.consolidated()).isEqualByComparingTo("0.00"));
        assertThat(c.reciprocalDifference()).isEqualByComparingTo(r.difference());
        assertThatThrownBy(() -> Actors.as(clerk, () -> interBranch.consolidate(end, null))).isInstanceOf(Errors.Forbidden.class);
    }
}
