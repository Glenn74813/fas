package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.financialreporting.internal.MultiYearCashForecast.Assumption;
import ph.gov.pcso.fas.financialreporting.internal.MultiYearCashForecast.Settlement;
import ph.gov.pcso.fas.financialreporting.internal.MultiYearCashForecast.Span;
import ph.gov.pcso.fas.shared.reporting.CashForecastSource;

/** The multi-year forecast's arithmetic (TOR 15.16): periods, assumptions growing by year, settlement of open documents. */
@Tag("TOR-15.16")
class MultiYearCashForecastTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 11);

    @Test
    void periodsAreCalendarMonthsQuartersOrYearsTheFirstStartingToday() {
        var end = LocalDate.of(2027, 12, 31);
        var months = MultiYearCashForecast.periods(TODAY, Span.MONTH, end);
        assertThat(months).hasSize(13);
        assertThat(months.getFirst()).containsExactly(TODAY, LocalDate.of(2026, 12, 31));
        assertThat(months.get(2)).containsExactly(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28));
        var quarters = MultiYearCashForecast.periods(TODAY, Span.QUARTER, end);
        assertThat(quarters).hasSize(5);
        assertThat(quarters.get(1)).containsExactly(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 3, 31));
        assertThat(quarters.getLast()).containsExactly(LocalDate.of(2027, 10, 1), LocalDate.of(2027, 12, 31));
        var years = MultiYearCashForecast.periods(TODAY, Span.YEAR, LocalDate.of(2030, 12, 31));
        assertThat(years).hasSize(5);
        assertThat(years.get(4)).containsExactly(LocalDate.of(2030, 1, 1), LocalDate.of(2030, 12, 31));
        assertThat(MultiYearCashForecast.label(TODAY, LocalDate.of(2026, 12, 31), Span.QUARTER)).isEqualTo("Q4 2026 (from Dec 11)");
        assertThat(MultiYearCashForecast.label(LocalDate.of(2027, 4, 1), LocalDate.of(2027, 6, 30), Span.QUARTER)).isEqualTo("Q2 2027");
        assertThat(MultiYearCashForecast.label(LocalDate.of(2028, 1, 1), LocalDate.of(2028, 12, 31), Span.YEAR)).isEqualTo("2028");
        assertThat(MultiYearCashForecast.label(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28), Span.MONTH)).isEqualTo("Feb 2027");
    }

    @Test
    void anAssumptionGrowsEachYearAndIsSpreadOverTheMonthsAPartMonthByItsDays() {
        var a = new Assumption("PRIZE", "IN", "Lotto sales share", new BigDecimal("1200000"), new BigDecimal("10"), 2027, 2029);
        assertThat(MultiYearCashForecast.monthly(a, 2026)).isEqualByComparingTo("0");
        assertThat(MultiYearCashForecast.monthly(a, 2027)).isEqualByComparingTo("100000");
        assertThat(MultiYearCashForecast.monthly(a, 2028)).isEqualByComparingTo("110000");
        assertThat(MultiYearCashForecast.monthly(a, 2029)).isEqualByComparingTo("121000");
        assertThat(MultiYearCashForecast.monthly(a, 2030)).isEqualByComparingTo("0");
        assertThat(MultiYearCashForecast.amountIn(a, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31))).isEqualByComparingTo("1200000.00");
        assertThat(MultiYearCashForecast.amountIn(a, LocalDate.of(2028, 1, 1), LocalDate.of(2028, 3, 31))).isEqualByComparingTo("330000.00");
        // half of April 2027 (15 of 30 days)
        assertThat(MultiYearCashForecast.amountIn(a, LocalDate.of(2027, 4, 16), LocalDate.of(2027, 4, 30))).isEqualByComparingTo("50000.00");
    }

    @Test
    void theProjectionAddsOpenDocumentsAsTheScenarioSettlesThemAndTheAssumptions() {
        var flows = List.of(
                new CashForecastSource.Flow(LocalDate.of(2026, 11, 20), "OPERATING", CashForecastSource.Direction.OUT, "Disbursement voucher", "DV-1", "S",
                        new BigDecimal("50000")), // overdue: first period
                new CashForecastSource.Flow(LocalDate.of(2026, 12, 20), "OPERATING", CashForecastSource.Direction.IN, "Bill", "B-1", "C",
                        new BigDecimal("100000")), // 80% collected, 20 days late: January
                new CashForecastSource.Flow(LocalDate.of(2026, 12, 20), "CHARITY", CashForecastSource.Direction.IN, "Bill", "B-2", "C",
                        new BigDecimal("999"))); // another fund
        var assumptions = List.of(new Assumption("OPERATING", "OUT", "Salaries", new BigDecimal("1200000"), BigDecimal.ZERO, 2027, 2027));
        var bounds = MultiYearCashForecast.periods(TODAY, Span.QUARTER, LocalDate.of(2027, 12, 31));
        var f = MultiYearCashForecast.project("OPERATING", new BigDecimal("200000"), flows, assumptions, new Settlement(new BigDecimal("80"), 20, 0),
                bounds, Span.QUARTER);
        var q4 = f.periods().getFirst();
        assertThat(q4.documentPayments()).isEqualByComparingTo("50000");
        assertThat(q4.documentReceipts()).isEqualByComparingTo("0");
        assertThat(q4.closing()).isEqualByComparingTo("150000");
        var q1 = f.periods().get(1);
        assertThat(q1.documentReceipts()).isEqualByComparingTo("80000.00");
        assertThat(q1.assumedPayments()).isEqualByComparingTo("300000.00");
        assertThat(q1.closing()).isEqualByComparingTo("-70000.00");
        assertThat(f.firstShortfall()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(f.periods().getLast().closing()).isEqualByComparingTo("-970000.00");
        assertThat(f.lowestClosing()).isEqualByComparingTo("-970000.00");
        assertThat(f.years()).extracting(MultiYearCashForecast.YearTotal::year).containsExactly(2026, 2027);
        assertThat(f.years().get(1).payments()).isEqualByComparingTo("1200000.00");
        assertThat(f.assumptions()).singleElement().satisfies(y -> {
            assertThat(y.year()).isEqualTo(2027);
            assertThat(y.amount()).isEqualByComparingTo("1200000.00");
        });
    }

    @Test
    void varianceIsAPercentOfTheForecast() {
        assertThat(MultiYearCashForecast.pct(new BigDecimal("-25"), new BigDecimal("100"))).isEqualByComparingTo("-25.00");
        assertThat(MultiYearCashForecast.pct(new BigDecimal("5"), BigDecimal.ZERO)).isNull();
    }
}
