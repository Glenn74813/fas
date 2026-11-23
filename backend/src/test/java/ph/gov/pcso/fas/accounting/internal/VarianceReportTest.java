package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

/** Comparison periods and per cent changes of the GL variance report (MP-5.6-20). */
@Tag("MP-5.6-20")
class VarianceReportTest {

    @Test
    void thePriorPeriodIsTheSameNumberOfMonthsOrDaysBefore() {
        assertThat(VarianceReport.comparison("PRIOR_PERIOD", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), null, null))
                .containsExactly(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28));
        assertThat(VarianceReport.comparison("PRIOR_PERIOD", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 6, 30), null, null))
                .containsExactly(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31));
        assertThat(VarianceReport.comparison("PRIOR_PERIOD", LocalDate.of(2026, 3, 10), LocalDate.of(2026, 3, 19), null, null))
                .containsExactly(LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 9));
        assertThat(VarianceReport.comparison("PRIOR_YEAR", LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29), null, null))
                .containsExactly(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28));
        assertThat(VarianceReport.comparison("CUSTOM", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31)))
                .containsExactly(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31));
        assertThatThrownBy(() -> VarianceReport.comparison("CUSTOM", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), null, null))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> VarianceReport.comparison("LAST_WEEK", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), null, null))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void thePerCentIsOfTheComparisonFigureAndNoneFromZero() {
        assertThat(VarianceReport.percent(new BigDecimal("50"), new BigDecimal("200"))).isEqualByComparingTo("25.0");
        assertThat(VarianceReport.percent(new BigDecimal("150"), new BigDecimal("-100"))).isEqualByComparingTo("150.0");
        assertThat(VarianceReport.percent(new BigDecimal("1"), new BigDecimal("3"))).isEqualByComparingTo("33.3");
        assertThat(VarianceReport.percent(new BigDecimal("10"), BigDecimal.ZERO)).isNull();
    }
}
