package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The multi-year cash-flow forecast (TOR 15.16): a scenario of assumptions prepared and approved by different people,
 * forecasts by quarter and by year over several years with and without it, a baseline saved and the actual receipts
 * posted since set against it. Amounts are synthetic test data.
 */
@Tag("TOR-15.16")
class CashForecastScenariosIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CashForecastScenarios scenarios;
    @Autowired
    MultiYearCashForecast forecast;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    @Test
    void anApprovedScenarioDrivesAMultiYearForecastAndABaselineIsComparedWithActuals() {
        var fx = new IdentityFixtures(ctx);
        var officer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        var treasurer = user(fx, "Treasurer", "TREASURER");
        var chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        var controller = user(fx, "Controller", "CONTROLLER");
        var clerk = user(fx, "AP Clerk", "AP_CLERK");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (CashForecastScenariosIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var next = today.getYear() + 1;
        var input = new CashForecastScenarios.ScenarioInput("Base case " + sfx + " (test)", "BASE", "Synthetic assumptions", null, null, null, List.of(
                new CashForecastScenarios.AssumptionInput("CHARITY", "OUT", "Medical assistance (test)", "Synthetic", new BigDecimal("1200000"),
                        new BigDecimal("10"), next, next + 1)));
        assertThatThrownBy(() -> Actors.as(clerk, () -> scenarios.create(input))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(officer, () -> scenarios.create(new CashForecastScenarios.ScenarioInput("Bad " + sfx, "BASE", null, null, null,
                null, List.of(new CashForecastScenarios.AssumptionInput("CHARITY", "SIDEWAYS", "x", null, BigDecimal.ONE, null, next, next))))))
                .isInstanceOf(Errors.RuleViolation.class);
        var s = Actors.as(officer, () -> scenarios.create(input));
        assertThat(s.status()).isEqualTo("DRAFT");
        assertThat(s.assumptions()).singleElement().satisfies(a -> assertThat(a.fundCode()).isEqualTo("CHARITY"));
        // only approved scenarios are used
        assertThatThrownBy(() -> Actors.as(chief, () -> forecast.forecast("CHARITY", "YEAR", 3, s.id()))).isInstanceOf(Errors.RuleViolation.class);
        Actors.as(officer, () -> scenarios.submit(s.id()));
        assertThatThrownBy(() -> Actors.as(officer, () -> scenarios.approve(s.id(), null))).isInstanceOf(Errors.Forbidden.class);
        var approved = Actors.as(treasurer, () -> scenarios.approve(s.id(), "Consistent with the approved budget (test)"));
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decidedBy()).isNotBlank();
        assertThat(approved.decidedAt()).isNotNull();
        assertThatThrownBy(() -> Actors.as(officer, () -> scenarios.update(s.id(), input))).isInstanceOf(Errors.Conflict.class);

        // someone holding both roles cannot approve what they prepared; a rejection needs a reason
        var both = user(fx, "Treasury Officer and Treasurer", "TREASURY_OFFICER");
        fx.activeGrant(both, "TREASURER");
        var own = new CashForecastScenarios.ScenarioInput("Own " + sfx + " (test)", "PESSIMISTIC", null, new BigDecimal("80"), 30, 0, List.of());
        var prepared = Actors.as(both, () -> scenarios.create(own));
        Actors.as(both, () -> scenarios.submit(prepared.id()));
        assertThatThrownBy(() -> Actors.as(both, () -> scenarios.approve(prepared.id(), null))).isInstanceOf(Errors.SodViolation.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> scenarios.reject(prepared.id(), " "))).isInstanceOf(Errors.RuleViolation.class);
        assertThat(Actors.as(chief, () -> scenarios.reject(prepared.id(), "Delays not supported (test)")).status()).isEqualTo("REJECTED");

        // by year, three years: the assumption adds 1,200,000 next year and 1,320,000 the year after to Charity's payments
        var plain = Actors.as(chief, () -> forecast.forecast("CHARITY", "YEAR", 3, null));
        var withScenario = Actors.as(chief, () -> forecast.forecast("CHARITY", "YEAR", 3, s.id()));
        assertThat(withScenario.funds()).singleElement().satisfies(f -> {
            assertThat(f.periods()).hasSize(3);
            assertThat(f.periods().get(1).label()).isEqualTo(String.valueOf(next));
            assertThat(f.periods().get(1).assumedPayments()).isEqualByComparingTo("1200000.00");
            assertThat(f.periods().get(2).assumedPayments()).isEqualByComparingTo("1320000.00");
            var plainClosing = plain.funds().isEmpty() ? BigDecimal.ZERO : plain.funds().getFirst().periods().get(2).closing();
            assertThat(plainClosing.subtract(f.periods().get(2).closing())).isEqualByComparingTo("2520000.00");
        });
        // by quarter over two years: the rest of this year's quarters and four more
        var quarters = Actors.as(chief, () -> forecast.forecast("CHARITY", "QUARTER", 2, s.id()));
        assertThat(quarters.funds().getFirst().periods()).hasSize(4 - (today.getMonthValue() - 1) / 3 + 4);
        assertThatThrownBy(() -> Actors.as(chief, () -> forecast.forecast(null, "YEAR", 6, null))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> forecast.forecast(null, "WEEKLY", 1, null))).isInstanceOf(Errors.RuleViolation.class);

        // a Charity bank account of this test, a baseline, then a receipt posted: actual against forecast this month
        var unit = new OrgFixtures(ctx).unit(chief, "FC" + sfx, AccountingFixtures.EPOCH);
        var bankGl = acct.account(controller, "1F" + sfx, "ASSET", null, true, false, null);
        var revenue = acct.account(controller, "4F" + sfx, "INCOME", null, true, false, null);
        new CashFixtures(ctx).bankAccount(officer, treasurer, "BF" + sfx, "Synthetic Bank", "55" + sfx, "CHARITY", unit, bankGl);
        var baseline = Actors.as(officer, () -> forecast.saveBaseline("Monthly " + sfx + " (test)", "CHARITY", "MONTH", 1, s.id()));
        assertThat(baseline.periods()).isEqualTo(12 - today.getMonthValue() + 1);
        assertThat(baseline.scenarioName()).isEqualTo(s.name());
        var received = new BigDecimal("7777.00");
        Actors.as(chief, () -> tx.execute(x -> posting.post(new PostingApi.PostingRequest("test", "RECEIPT", "FC" + sfx, "IN", null, today, today, false,
                "Receipt", List.of(new PostingApi.Line(bankGl, "CHARITY", unit, received, null, null, null, null),
                        new PostingApi.Line(revenue, "CHARITY", unit, null, received, null, null, null))))));
        var v = Actors.as(chief, () -> forecast.variance(baseline.id()));
        assertThat(v.funds()).singleElement().satisfies(f -> {
            var first = f.periods().getFirst();
            assertThat(first.status()).isIn("TO_DATE", "ACTUAL");
            assertThat(first.actualReceipts()).isGreaterThanOrEqualTo(received);
            assertThat(first.receiptsVariance()).isEqualByComparingTo(first.actualReceipts().subtract(first.forecastReceipts()));
            if (f.periods().size() > 1) {
                assertThat(f.periods().get(1).status()).isEqualTo("FUTURE");
                assertThat(f.periods().get(1).actualReceipts()).isNull();
            }
        });
        assertThat(Actors.as(chief, () -> forecast.baselines())).extracting(MultiYearCashForecast.Baseline::id).contains(baseline.id());
        assertThatThrownBy(() -> Actors.as(chief, () -> forecast.variance(UUID.randomUUID()))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(treasurer, () -> scenarios.retire(s.id(), "Superseded (test)")).status()).isEqualTo("RETIRED");
    }

    /** Increment 130: the forecast opens on the approved default scenario in force; a placeholder is labelled and replaced. */
    @Test
    void theDefaultScenarioIsAPlaceholderUntilAnApprovedDefaultReplacesIt() {
        var fx = new IdentityFixtures(ctx);
        var officer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        var treasurer = user(fx, "Treasurer", "TREASURER");
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var next = today.getYear() + 1;
        java.util.function.BiFunction<String, java.time.LocalDate, java.util.UUID> make = (name, from) -> {
            var in = new CashForecastScenarios.ScenarioInput(name, "BASE", null, null, null, null, List.of(
                    new CashForecastScenarios.AssumptionInput("CHARITY", "IN", "Share of sales (test)", null, new BigDecimal("1200000"), BigDecimal.ZERO,
                            next, next)), name.startsWith("Placeholder"), true, from);
            var id = Actors.as(officer, () -> scenarios.create(in)).id();
            Actors.as(officer, () -> scenarios.submit(id));
            return id;
        };
        // a default needs its date
        assertThatThrownBy(() -> Actors.as(officer, () -> scenarios.create(new CashForecastScenarios.ScenarioInput("No date " + sfx, "BASE", null, null,
                null, null, List.of(), false, true, null)))).isInstanceOf(Errors.RuleViolation.class);
        var placeholder = make.apply("Placeholder default " + sfx + " (test)", today.minusDays(1));
        // not approved yet: not in force
        assertThat(Actors.as(officer, () -> scenarios.defaultInForce())).map(CashForecastScenarios.Scenario::id).isNotEqualTo(java.util.Optional.of(placeholder));
        Actors.as(treasurer, () -> scenarios.approve(placeholder, "Placeholder until PCSO's assumptions (test)"));
        var f = Actors.as(officer, () -> forecast.forecast("CHARITY", "YEAR", 2, null, true));
        assertThat(f.scenario()).isNotNull();
        assertThat(f.scenario().id()).isEqualTo(placeholder);
        assertThat(f.scenario().placeholder()).isTrue();
        assertThat(f.scenario().byDefault()).isTrue();
        assertThat(f.notes()).anySatisfy(n -> assertThat(n).startsWith("PLACEHOLDER"));
        // without asking for the default, open documents only (as before)
        assertThat(Actors.as(officer, () -> forecast.forecast("CHARITY", "YEAR", 2, null)).scenario()).isNull();
        // PCSO's own default from today replaces it; one from a later date is not yet in force
        var own = make.apply("PCSO base " + sfx + " (test)", today);
        Actors.as(treasurer, () -> scenarios.approve(own, "PCSO's approved assumptions (test)"));
        var later = make.apply("PCSO later " + sfx + " (test)", today.plusDays(30));
        Actors.as(treasurer, () -> scenarios.approve(later, "Next quarter (test)"));
        var g = Actors.as(officer, () -> forecast.forecast("CHARITY", "YEAR", 2, null, true));
        assertThat(g.scenario().id()).isEqualTo(own);
        assertThat(g.scenario().placeholder()).isFalse();
        assertThat(g.notes()).noneSatisfy(n -> assertThat(n).startsWith("PLACEHOLDER"));
        assertThat(Actors.as(officer, () -> scenarios.get(placeholder)).placeholder()).isTrue();
    }
}
