package ph.gov.pcso.fas.budget.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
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
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.budget.BudgetApi.Stage;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Budget preparation and the utilization reports (TOR 21.1, 21.2, 21.5–21.7) on SQL Server. FY 2192–2193 belong to this
 * test; its accounts are unique per run and the expense classes name only this test's account prefixes.
 */
@Tag("TOR-21.1")
@Tag("TOR-21.6")
class BudgetPlanningIT extends SqlServerIntegrationTest {

    static final int YEAR = 2193;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BudgetProposalService proposals;
    @Autowired
    BudgetReports reports;
    @Autowired
    BudgetApi budgetApi;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long officer, otherOfficer, approver, accountant, chief;
    String sfx, salaries, supplies, equipment, sales, cash;
    UUID office;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        officer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        otherOfficer = user(fx, "Other Budget Officer", "BUDGET_OFFICER");
        approver = user(fx, "Budget Approver", "BUDGET_APPROVER");
        accountant = user(fx, "Accountant", "ACCOUNTANT");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (BudgetPlanningIT.class) {
            for (var y : List.of(YEAR - 1, YEAR)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
            if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(BudgetReports.CLASSES_KEY, LocalDate.now()).isEmpty()) {
                new ConfigTestSupport(ctx).approved(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"),
                        BudgetReports.CLASSES_KEY, "{\"PS\":[\"5BP\"],\"MOOE\":[\"5BM\"],\"CO\":[\"5BC\"]}", AccountingFixtures.EPOCH);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        salaries = acct.account(chief, "5BP" + sfx, "EXPENSE", null, true, false, null);
        supplies = acct.account(chief, "5BM" + sfx, "EXPENSE", null, true, false, null);
        equipment = acct.account(chief, "5BC" + sfx, "EXPENSE", null, true, false, null);
        sales = acct.account(chief, "4BS" + sfx, "INCOME", null, true, false, null);
        cash = acct.account(chief, "1BK" + sfx, "ASSET", null, true, false, null);
        office = new OrgFixtures(ctx).unit(chief, "BP" + sfx, AccountingFixtures.EPOCH);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private static List<BigDecimal> list(String... v) {
        return java.util.Arrays.stream(v).map(BigDecimal::new).toList();
    }

    private BudgetProposalService.LineInput line(String kind, String account, String phasing, String annual, List<BigDecimal> months) {
        return new BudgetProposalService.LineInput(kind, "OPERATING", office, account, phasing, annual == null ? null : new BigDecimal(annual), months,
                "Synthetic basis");
    }

    private void move(String account, Stage from, Stage to, String amount, LocalDate date, String doc) {
        Actors.as(accountant, () -> tx.execute(s -> budgetApi.move(new BudgetApi.Movement("test", "TEST_DOC", doc, "APPROVED", null, date, "OPERATING",
                office, account, from, to, new BigDecimal(amount), null, null))));
    }

    /** The proposal form offers expense accounts for expenditure and income accounts for revenue, and nothing else. */
    @Test
    void theAccountListFollowsTheKindOfLine() {
        var expense = Actors.as(officer, () -> proposals.accounts(YEAR, "EXPENSE")).stream().map(BudgetProposalService.AccountOption::code).toList();
        var income = Actors.as(officer, () -> proposals.accounts(YEAR, "REVENUE")).stream().map(BudgetProposalService.AccountOption::code).toList();
        assertThat(expense).contains(salaries, supplies, equipment).doesNotContain(sales, cash);
        assertThat(income).contains(sales).doesNotContain(salaries, cash);
    }

    @Test
    void monthlyAmountsArePhasedEvenlyByPercentOrByMonth() {
        var even = BudgetProposalService.phase("EVEN", new BigDecimal("1000.00"), List.of());
        assertThat(even).hasSize(12);
        assertThat(even.get(0)).isEqualByComparingTo("83.33");
        assertThat(even.get(11)).isEqualByComparingTo("83.37");
        var pct = BudgetProposalService.phase("PERCENT", new BigDecimal("1000.00"), list("50", "50", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0"));
        assertThat(pct.subList(0, 3)).containsExactly(new BigDecimal("500.00"), new BigDecimal("500.00"), new BigDecimal("0.00"));
        assertThat(pct.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1000.00");
    }

    @Test
    void anApprovedProposalBecomesTheBudgetAndTheReportsFollowItsUse() {
        var twelve = Collections.nCopies(12, new BigDecimal("1000.00"));
        var input = new BudgetProposalService.ProposalInput(YEAR, "FY " + YEAR + " budget (synthetic)", "Approved sales projection (synthetic)", List.of(
                line("EXPENSE", salaries, "MONTHLY", null, twelve),
                line("EXPENSE", supplies, "PERCENT", "2400.00", list("50", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "50")),
                line("EXPENSE", equipment, "EVEN", "6000.00", null),
                line("REVENUE", sales, "EVEN", "120000.00", null)));

        // the account must fit the kind, percentages add up to 100, and an account appears once
        assertThatThrownBy(() -> Actors.as(officer, () -> proposals.create(new BudgetProposalService.ProposalInput(YEAR, "x", null,
                List.of(line("REVENUE", supplies, "EVEN", "10.00", null)))))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(officer, () -> proposals.create(new BudgetProposalService.ProposalInput(YEAR, "x", null,
                List.of(line("EXPENSE", supplies, "PERCENT", "10.00", list("50", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0", "0")))))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(officer, () -> proposals.create(new BudgetProposalService.ProposalInput(YEAR, "x", null,
                List.of(line("EXPENSE", supplies, "EVEN", "10.00", null), line("EXPENSE", supplies, "EVEN", "20.00", null))))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> proposals.create(input))).isInstanceOf(Errors.Forbidden.class);

        var p = Actors.as(officer, () -> proposals.create(input));
        assertThat(p.status()).isEqualTo("DRAFT");
        assertThat(p.expenseTotal()).isEqualByComparingTo("20400.00");
        assertThat(p.revenueTotal()).isEqualByComparingTo("120000.00");
        assertThat(p.lines().get(0).annualAmount()).isEqualByComparingTo("12000.00");
        assertThat(p.lines().get(1).months().get(0)).isEqualByComparingTo("1200.00");
        assertThatThrownBy(() -> Actors.as(otherOfficer, () -> proposals.submit(p.id()))).isInstanceOf(Errors.Forbidden.class);
        Actors.as(officer, () -> proposals.submit(p.id()));
        new WorkflowFixtures(ctx).approve(BudgetProposalService.WORKFLOW, p.id(), approver);
        assertThat(Actors.as(officer, () -> proposals.get(p.id())).status()).isEqualTo("APPROVED");

        // the expenditures are now budget lines under control; the same line cannot be proposed again
        var available = Actors.as(accountant, () -> budgetApi.availability("OPERATING", office, supplies, LocalDate.of(YEAR, 6, 1)));
        assertThat(available.budget()).isEqualByComparingTo("2400.00");
        assertThatThrownBy(() -> Actors.as(officer, () -> proposals.create(new BudgetProposalService.ProposalInput(YEAR, "again", null,
                List.of(line("EXPENSE", supplies, "EVEN", "10.00", null)))))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("errors");

        // supplies are ordered in March, delivered in April and paid in May
        move(supplies, null, Stage.COMMITMENT, "1000", LocalDate.of(YEAR, 3, 10), "PO-" + sfx);
        move(supplies, Stage.COMMITMENT, Stage.ACTUAL, "1000", LocalDate.of(YEAR, 4, 10), "IAR-" + sfx);
        move(supplies, Stage.ACTUAL, Stage.DISBURSED, "1000", LocalDate.of(YEAR, 5, 10), "DV-" + sfx);

        // TOR 21.6(1): Monthly Budget Utilization, April
        var april = Actors.as(officer, () -> reports.utilization(YEAR, 4, 4, "OPERATING", List.of("FUND", "ACCOUNT"), null));
        var aprilSupplies = april.rows().stream().filter(r -> supplies.equals(r.accountCode())).findFirst().orElseThrow();
        assertThat(aprilSupplies.periodBudget()).isEqualByComparingTo("0.00");     // 50% in January, 50% in December
        assertThat(aprilSupplies.periodObligations()).isEqualByComparingTo("0.00"); // obligated in March
        assertThat(aprilSupplies.periodUtilized()).isEqualByComparingTo("1000.00");
        assertThat(aprilSupplies.ytdUtilized()).isEqualByComparingTo("1000.00");
        assertThat(aprilSupplies.balance()).isEqualByComparingTo("1400.00");
        // TOR 21.6(2): cumulative to May
        var ytd = Actors.as(officer, () -> reports.utilization(YEAR, 1, 5, "OPERATING", List.of("ACCOUNT"), null));
        var ytdSupplies = ytd.rows().stream().filter(r -> supplies.equals(r.accountCode())).findFirst().orElseThrow();
        assertThat(ytdSupplies.periodBudget()).isEqualByComparingTo("1200.00");
        assertThat(ytdSupplies.periodObligations()).isEqualByComparingTo("1000.00");
        assertThat(ytdSupplies.periodDisbursed()).isEqualByComparingTo("1000.00");
        assertThat(ytdSupplies.utilizationRate()).isEqualByComparingTo("41.67");
        assertThat(ytd.rows().stream().filter(r -> salaries.equals(r.accountCode())).findFirst().orElseThrow().periodBudget()).isEqualByComparingTo("5000.00");
        // TOR 21.6(3): registry by expense class; 21.6(4): monitoring per item of MOOE and CO only
        var registry = Actors.as(officer, () -> reports.utilization(YEAR, 1, 12, "OPERATING", List.of("CLASS"), List.of("PS", "MOOE", "CO")));
        assertThat(registry.classesConfigured()).isTrue();
        assertThat(registry.rows()).extracting(BudgetReports.Row::expenseClass).contains("PS", "MOOE", "CO");
        var monitoring = Actors.as(officer, () -> reports.utilization(YEAR, 1, 12, "OPERATING", List.of("ACCOUNT"), List.of("MOOE", "CO")));
        assertThat(monitoring.rows()).extracting(BudgetReports.Row::accountCode).contains(supplies, equipment).doesNotContain(salaries);
        // ad hoc: by office
        var byOffice = Actors.as(officer, () -> reports.utilization(YEAR, 1, 12, null, List.of("OFFICE"), List.of("PS", "MOOE", "CO")));
        assertThat(byOffice.rows()).filteredOn(r -> ("BP" + sfx).equals(r.orgUnitCode())).singleElement()
                .satisfies(r -> assertThat(r.annualBudget()).isEqualByComparingTo("20400.00"));
        assertThatThrownBy(() -> Actors.as(officer, () -> reports.utilization(YEAR, 5, 4, null, null, null))).isInstanceOf(Errors.RuleViolation.class);

        // TOR 21.5: revenue budget against the income posted in February
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("budget-it", "TEST", "SALE-" + sfx, "ISSUED", null,
                LocalDate.of(YEAR, 2, 10), LocalDate.of(YEAR, 2, 10), false, "Sales (synthetic)", List.of(
                        new PostingApi.Line(cash, "OPERATING", office, new BigDecimal("9000.00"), null, null, null, null),
                        new PostingApi.Line(sales, "OPERATING", office, null, new BigDecimal("9000.00"), null, null, null))))));
        var revenue = Actors.as(officer, () -> reports.revenue(YEAR, 2, 2, "OPERATING", List.of("ACCOUNT")));
        assertThat(revenue.rows()).filteredOn(r -> sales.equals(r.accountCode())).singleElement().satisfies(r -> {
            assertThat(r.annualBudget()).isEqualByComparingTo("120000.00");
            assertThat(r.periodBudget()).isEqualByComparingTo("10000.00");
            assertThat(r.periodActual()).isEqualByComparingTo("9000.00");
            assertThat(r.variance()).isEqualByComparingTo("-1000.00");
        });

        // TOR 21.2: five years of the account (the year before has its own approved budget)
        var prior = Actors.as(officer, () -> proposals.create(new BudgetProposalService.ProposalInput(YEAR - 1, "FY " + (YEAR - 1), null,
                List.of(line("EXPENSE", supplies, "EVEN", "2000.00", null)))));
        Actors.as(officer, () -> proposals.submit(prior.id()));
        new WorkflowFixtures(ctx).approve(BudgetProposalService.WORKFLOW, prior.id(), approver);
        var five = Actors.as(officer, () -> reports.multiYear(YEAR, "OPERATING", supplies));
        assertThat(five.years()).containsExactly(YEAR - 3, YEAR - 2, YEAR - 1, YEAR, YEAR + 1);
        assertThat(five.rows()).singleElement().satisfies(r -> {
            assertThat(r.years().get(2).budget()).isEqualByComparingTo("2000.00");
            assertThat(r.years().get(3).budget()).isEqualByComparingTo("2400.00");
            assertThat(r.years().get(3).utilized()).isEqualByComparingTo("1000.00");
            assertThat(r.years().get(4).budget()).isNull();
        });
    }

    @Test
    void aRejectedProposalCreatesNoBudget() {
        var p = Actors.as(officer, () -> proposals.create(new BudgetProposalService.ProposalInput(YEAR, "Rejected (synthetic)", null,
                List.of(line("EXPENSE", equipment, "EVEN", "500.00", null)))));
        Actors.as(officer, () -> proposals.submit(p.id()));
        new WorkflowFixtures(ctx).reject(BudgetProposalService.WORKFLOW, p.id(), approver, "Not justified");
        assertThat(Actors.as(officer, () -> proposals.get(p.id())).status()).isEqualTo("REJECTED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM bud.budget_line bl JOIN acct.account a ON a.id = bl.account_id WHERE a.code = :c")
                .param("c", equipment).query(Long.class).single()).isZero();
    }
}
