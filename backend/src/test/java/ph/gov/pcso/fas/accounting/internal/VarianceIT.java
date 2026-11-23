package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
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
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The GL variance report on SQL Server (MP-5.6-20; TOR 7.3): movements against the prior year and the prior month,
 * balances at period ends, the user's thresholds, and one account's part of the chart. Two far-future years keep the
 * figures apart from other tests; all data is synthetic.
 */
@Tag("MP-5.6-20")
class VarianceIT extends SqlServerIntegrationTest {

    static final int PRIOR = 2184;
    static final int YEAR = 2185;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    VarianceReport variance;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief, viewer;
    String sfx, cash, revenue, supplies, travel, expenses, module;
    UUID unit;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        viewer = fx.user("No Reports");
        var acct = new AccountingFixtures(ctx);
        synchronized (VarianceIT.class) {
            for (var y : List.of(PRIOR, YEAR)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        module = "variance-it-" + sfx;
        unit = new OrgFixtures(ctx).unit(chief, "VA" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1VA" + sfx, "ASSET", null, true, false, null);
        revenue = acct.account(controller, "4VA" + sfx, "INCOME", null, true, false, null);
        expenses = acct.account(controller, "5VA" + sfx, "EXPENSE", null, false, false, null);
        supplies = acct.account(controller, "5VS" + sfx, "EXPENSE", expenses, true, false, null);
        travel = acct.account(controller, "5VT" + sfx, "EXPENSE", expenses, true, false, null);
        // March of the prior year: sales 1,000, supplies 400, travel 100
        post(LocalDate.of(PRIOR, 3, 10), cash, revenue, "1000");
        post(LocalDate.of(PRIOR, 3, 12), supplies, cash, "400");
        post(LocalDate.of(PRIOR, 3, 15), travel, cash, "100");
        // February of this year: sales 500
        post(LocalDate.of(YEAR, 2, 14), cash, revenue, "500");
        // March of this year: sales 1,200, supplies 400 (no change), travel 300 (tripled), nothing else
        post(LocalDate.of(YEAR, 3, 5), cash, revenue, "1200");
        post(LocalDate.of(YEAR, 3, 8), supplies, cash, "400");
        post(LocalDate.of(YEAR, 3, 20), travel, cash, "300");
    }

    private void post(LocalDate date, String debit, String credit, String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest(module, "TEST", date + "-" + debit + "-" + sfx, "ISSUED", null,
                date, date, false, "variance test", List.of(
                        new PostingApi.Line(debit, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(credit, "OPERATING", unit, null, a, null, null, null))))));
    }

    private VarianceReport.Report run(String basis, String measure, String account, BigDecimal minAmount, BigDecimal minPercent, boolean onlyFlagged) {
        return Actors.as(chief, () -> variance.run(new VarianceReport.Query(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), basis, null, null,
                measure, "OPERATING", account, null, minAmount, minPercent, onlyFlagged)));
    }

    private static List<String> mine(VarianceReport.Report r, String... accounts) {
        var codes = List.of(accounts);
        return r.rows().stream().filter(x -> codes.contains(x.accountCode()))
                .map(x -> x.accountCode() + "|" + x.current().toPlainString() + "|" + x.comparison().toPlainString() + "|" + x.variance().toPlainString()
                        + "|" + (x.percent() == null ? "-" : x.percent().toPlainString()) + "|" + x.flagged()).toList();
    }

    @Test
    void marchIsComparedWithMarchOfThePriorYearOnEachAccountsNormalSide() {
        var r = run("PRIOR_YEAR", "ACTIVITY", null, null, null, false);
        assertThat(r.compareFrom()).isEqualTo(LocalDate.of(PRIOR, 3, 1));
        assertThat(r.compareTo()).isEqualTo(LocalDate.of(PRIOR, 3, 31));
        assertThat(mine(r, cash, revenue, supplies, travel)).containsExactly(
                cash + "|500.00|500.00|0.00|0.0|false",
                revenue + "|1200.00|1000.00|200.00|20.0|false",
                supplies + "|400.00|400.00|0.00|0.0|false",
                travel + "|300.00|100.00|200.00|200.0|false");
        assertThat(r.flaggedCount()).isZero(); // no thresholds given
    }

    @Test
    void thePriorPeriodIsFebruaryAndNewFiguresHaveNoPerCent() {
        var r = run("PRIOR_PERIOD", "ACTIVITY", null, BigDecimal.ZERO, null, false);
        assertThat(r.compareFrom()).isEqualTo(LocalDate.of(YEAR, 2, 1));
        assertThat(r.compareTo()).isEqualTo(LocalDate.of(YEAR, 2, 28));
        assertThat(mine(r, revenue, travel)).containsExactly(revenue + "|1200.00|500.00|700.00|140.0|true", travel + "|300.00|0.00|300.00|-|true");
    }

    @Test
    void thresholdsFlagOnlyChangesReachingBothTheAmountAndThePerCent() {
        // 200 and 20 % for sales, 200 and 200 % for travel: a 50 % floor leaves travel only
        var r = run("PRIOR_YEAR", "ACTIVITY", null, new BigDecimal("150"), new BigDecimal("50"), true);
        assertThat(mine(r, cash, revenue, supplies, travel)).containsExactly(travel + "|300.00|100.00|200.00|200.0|true");
        assertThat(run("PRIOR_YEAR", "ACTIVITY", null, new BigDecimal("250"), null, true).rows()).noneMatch(x -> x.accountCode().endsWith(sfx));
    }

    @Test
    void anAccountWithItsChildrenAndBalancesAtPeriodEnds() {
        var below = run("PRIOR_YEAR", "ACTIVITY", expenses, null, null, false);
        assertThat(below.rows()).extracting(VarianceReport.Row::accountCode).containsExactly(supplies, travel);
        assertThat(below.totals()).singleElement().satisfies(t -> {
            assertThat(t.accountType()).isEqualTo("EXPENSE");
            assertThat(t.current()).isEqualByComparingTo("700");
            assertThat(t.comparison()).isEqualByComparingTo("500");
            assertThat(t.percent()).isEqualByComparingTo("40.0");
        });
        // balances: cash carries over from the prior year; revenue counts from the start of each fiscal year
        var balances = run("PRIOR_YEAR", "BALANCE", null, null, new BigDecimal("100"), false);
        assertThat(mine(balances, cash, revenue)).containsExactly(cash + "|1500.00|500.00|1000.00|200.0|true", revenue + "|1700.00|1000.00|700.00|70.0|false");
    }

    @Test
    void badRequestsAndMissingPermissionAreRefused() {
        assertThatThrownBy(() -> run("LAST_WEEK", "ACTIVITY", null, null, null, false)).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> run("PRIOR_YEAR", "AVERAGE", null, null, null, false)).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> run("PRIOR_YEAR", "ACTIVITY", null, new BigDecimal("-1"), null, false)).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> run("PRIOR_YEAR", "ACTIVITY", "NO-SUCH-" + sfx, null, null, false)).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(viewer, () -> variance.run(new VarianceReport.Query(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31),
                "PRIOR_YEAR", null, null, "ACTIVITY", null, null, null, null, null, false)))).isInstanceOf(Errors.Forbidden.class);
    }
}
