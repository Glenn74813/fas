package ph.gov.pcso.fas.budget.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Branch-scoped access in budgeting (Inc 163; TOR 1.6, 21.x, 27.2.10; F-security-model tests SEC-XBRANCH-BUD-*): a Cebu
 * budget officer sees and proposes the budget of Cebu only; head office sees every office. FY 2179 belongs to this test.
 */
@Tag("TOR-1.6")
@Tag("TOR-27.2.10")
class BranchBudgetScopeIT extends SqlServerIntegrationTest {

    static final int YEAR = 2179;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BudgetService budget;
    @Autowired
    BudgetProposalService proposals;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    JdbcClient jdbc;

    final String sfx = Long.toString(System.nanoTime() % 1_000_000);
    long headOfficer, cebuOfficer;
    UUID cebu, davao, cebuProposal, davaoProposal;
    String supplies;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        headOfficer = fx.user("Head Office Budget Officer");
        fx.activeGrant(headOfficer, "BUDGET_OFFICER");
        var approver = fx.user("Budget Approver");
        fx.activeGrant(approver, "BUDGET_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (BranchBudgetScopeIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        supplies = acct.account(chief, "5XB" + sfx, "EXPENSE", null, true, false, null);
        var org = new OrgFixtures(ctx);
        var ho = org.typed(chief, "YH" + sfx, "HEAD_OFFICE", null, AccountingFixtures.EPOCH);
        cebu = org.typed(chief, "YC" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        davao = org.typed(chief, "YD" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        var support = new BudgetTestSupport(ctx);
        cebuProposal = support.approvedProposal(headOfficer, approver, YEAR, "Cebu " + sfx, cebu, List.of("EXPENSE|" + supplies + "|EVEN|1200.00"));
        davaoProposal = support.approvedProposal(headOfficer, approver, YEAR, "Davao " + sfx, davao, List.of("EXPENSE|" + supplies + "|EVEN|2400.00"));
        cebuOfficer = fx.user("Cebu Budget Officer");
        fx.activeGrant(cebuOfficer, "BUDGET_OFFICER", scopes.idOf(cebu).orElseThrow(), true);
    }

    private List<BigDecimal> budgets(long user) {
        return Actors.as(user, () -> budget.utilization(YEAR, "OPERATING", null, null)).stream()
                .filter(a -> a.budgetAccountCode().equals(supplies)).map(BudgetApi.Availability::budget).toList();
    }

    /** SEC-XBRANCH-BUD-01: budget utilization lists the user's offices only. */
    @Test
    void aBranchSeesItsOwnBudgetLinesOnly() {
        assertThat(budgets(cebuOfficer)).singleElement().satisfies(b -> assertThat(b).isEqualByComparingTo("1200"));
        assertThat(budgets(headOfficer)).hasSize(2);
    }

    /** SEC-XBRANCH-BUD-02: another branch's proposal is not listed and not found. */
    @Test
    void anotherBranchsProposalIsNotFound() {
        var listed = Actors.as(cebuOfficer, () -> proposals.list(YEAR)).stream().map(BudgetProposalService.ProposalView::id).toList();
        assertThat(listed).contains(cebuProposal).doesNotContain(davaoProposal);
        assertThatThrownBy(() -> Actors.as(cebuOfficer, () -> proposals.get(davaoProposal))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(headOfficer, () -> proposals.list(YEAR)).stream().map(BudgetProposalService.ProposalView::id).toList())
                .contains(cebuProposal, davaoProposal);
    }

    /** SEC-XBRANCH-BUD-03: a branch budget officer cannot propose another branch's budget. */
    @Test
    void aBranchCannotProposeAnotherBranchsBudget() {
        var in = new BudgetProposalService.ProposalInput(YEAR, "Davao by Cebu", null, List.of(new BudgetProposalService.LineInput("EXPENSE",
                "OPERATING", davao, supplies, "EVEN", new BigDecimal("100.00"), null, "basis")));
        assertThatThrownBy(() -> Actors.as(cebuOfficer, () -> proposals.create(in))).isInstanceOf(Errors.Forbidden.class);
    }
}
