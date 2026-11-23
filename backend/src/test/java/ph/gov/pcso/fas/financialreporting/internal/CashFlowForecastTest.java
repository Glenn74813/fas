package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Forecast periods: calendar weeks to Sunday or months to their last day, the first starting today. */
class CashFlowForecastTest {

    @Test
    void weeksEndOnSundayAndMonthsOnTheirLastDay() {
        var thursday = LocalDate.of(2026, 10, 22);
        var weeks = CashFlowForecast.bounds(thursday, CashFlowForecast.Granularity.WEEK, 3);
        assertThat(weeks.get(0)).containsExactly(thursday, LocalDate.of(2026, 10, 25));
        assertThat(weeks.get(1)).containsExactly(LocalDate.of(2026, 10, 26), LocalDate.of(2026, 11, 1));
        assertThat(weeks.get(2)).containsExactly(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 8));
        var months = CashFlowForecast.bounds(thursday, CashFlowForecast.Granularity.MONTH, 2);
        assertThat(months.get(0)).containsExactly(thursday, LocalDate.of(2026, 10, 31));
        assertThat(months.get(1)).containsExactly(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
    }
}
