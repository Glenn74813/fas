package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

/** The columns of the date-driven reports (TOR 6.1, 6.3, 6.5, 6.10), the fund utilization defaults and the schedule dates. */
class ReportColumnsTest {

    static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    @Test
    void aRangeSplitsOnCalendarBoundariesCutToTheRange() {
        var months = ReportColumns.columns(d("2026-01-15"), d("2026-03-31"), ReportColumns.Frequency.MONTHLY, true, List.of());
        assertThat(months).extracting(ReportColumns.ReportColumn::label)
                .containsExactly("Jan 15, 2026 to Jan 31, 2026", "Feb 2026", "Mar 2026", "Total, Jan 15, 2026 to Mar 31, 2026");
        assertThat(months.get(3).kind()).isEqualTo("TOTAL");
        assertThat(ReportColumns.columns(d("2026-01-01"), d("2026-12-31"), ReportColumns.Frequency.QUARTERLY, false, List.of()))
                .extracting(ReportColumns.ReportColumn::label).containsExactly("Q1 2026", "Q2 2026", "Q3 2026", "Q4 2026");
        assertThat(ReportColumns.columns(d("2026-01-01"), d("2026-12-31"), ReportColumns.Frequency.SEMI_ANNUAL, false, List.of()))
                .extracting(ReportColumns.ReportColumn::to).containsExactly(d("2026-06-30"), d("2026-12-31"));
        assertThat(ReportColumns.columns(d("2024-01-01"), d("2026-12-31"), ReportColumns.Frequency.YEARLY, false, List.of()))
                .extracting(ReportColumns.ReportColumn::label).containsExactly("Year 2024", "Year 2025", "Year 2026");
        assertThat(ReportColumns.columns(d("2026-12-01"), d("2026-12-03"), ReportColumns.Frequency.DAILY, false, List.of())).hasSize(3);
        assertThatThrownBy(() -> ReportColumns.columns(d("2026-01-01"), d("2026-12-31"), ReportColumns.Frequency.DAILY, false, List.of()))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void comparisonsCoverARangeOfTheSameShape() {
        var cols = ReportColumns.columns(d("2026-01-01"), d("2026-12-31"), ReportColumns.Frequency.NONE, true, List.of(d("2025-12-31"), d("2024-12-31")));
        assertThat(cols).hasSize(3);
        assertThat(cols.get(1).from()).isEqualTo(d("2025-01-01"));
        assertThat(cols.get(2).from()).isEqualTo(d("2024-01-01"));
        assertThat(cols.get(2).kind()).isEqualTo("COMPARISON");
        // a range that is not whole months keeps its number of days
        assertThat(ReportColumns.comparableStart(d("2026-03-05"), d("2026-03-14"), d("2025-03-14"))).isEqualTo(d("2025-03-05"));
    }

    @Test
    void varianceIsAgainstTheEarlierAmount() {
        assertThat(ReportColumns.variance(new BigDecimal("150"), new BigDecimal("100"))).isEqualByComparingTo("50");
        assertThat(ReportColumns.percent(new BigDecimal("150"), new BigDecimal("100"))).isEqualByComparingTo("50.00");
        assertThat(ReportColumns.percent(new BigDecimal("-50"), new BigDecimal("-100"))).isEqualByComparingTo("50.00");
        assertThat(ReportColumns.percent(BigDecimal.ONE, BigDecimal.ZERO)).isNull();
    }

    @Test
    void theFundUtilizationDefaultsFollowTheCharter() {
        var json = new ObjectMapper();
        assertThat(FundUtilization.DEFAULT.funds()).extracting(FundUtilization.FundRule::legalShare)
                .containsExactly(new BigDecimal("0.55"), new BigDecimal("0.30"), new BigDecimal("0.15"));
        for (var fund : List.of("PRIZE", "CHARITY", "OPERATING")) {
            var lines = FundUtilization.defaultLines(fund, new BigDecimal("0.30"));
            assertThat(StatementLayout.validate(lines)).as(fund).isEmpty();
            assertThat(lines).extracting(StatementLayout.Line::label).contains("Fund balance at the start of the period", "Total allocation",
                    "Total utilization", "Fund balance at the end of the period");
        }
        var s = FundUtilization.parse("""
                {"basis":"RA 1169 Sec. 6","allocationAccounts":["40202300"],"funds":[{"fund":"prize","legalShare":0.55},{"fund":"OPERATING","legalShare":0.15,"ceiling":true}]}""",
                json);
        assertThat(s.funds().get(0).fund()).isEqualTo("PRIZE");
        assertThatThrownBy(() -> FundUtilization.parse("{\"basis\":\"x\",\"allocationAccounts\":[\"40202300\"],\"funds\":[{\"fund\":\"PRIZE\",\"legalShare\":0.8},"
                + "{\"fund\":\"CHARITY\",\"legalShare\":0.3}]}", json)).hasMessageContaining("more than 100%");
        assertThatThrownBy(() -> FundUtilization.parse("{\"basis\":\"x\",\"allocationAccounts\":[\"50206020\"],\"funds\":[{\"fund\":\"PRIZE\",\"legalShare\":0.5}]}",
                json)).hasMessageContaining("income accounts");
    }

    @Test
    void schedulesCoverTheDatesBeforeTheirRun() {
        var monday = d("2026-12-07");
        assertThat(AdHocSchedules.range("PREVIOUS_WEEK", d("2026-12-09"))).containsExactly(d("2026-11-30"), d("2026-12-06"));
        assertThat(AdHocSchedules.range("PREVIOUS_MONTH", d("2026-12-01"))).containsExactly(d("2026-11-01"), d("2026-11-30"));
        assertThat(AdHocSchedules.range("PREVIOUS_QUARTER", d("2026-10-01"))).containsExactly(d("2026-07-01"), d("2026-09-30"));
        assertThat(AdHocSchedules.range("PREVIOUS_HALF", d("2026-07-01"))).containsExactly(d("2026-01-01"), d("2026-06-30"));
        assertThat(AdHocSchedules.range("YEAR_TO_DATE", d("2026-12-10"))).containsExactly(d("2026-01-01"), d("2026-12-10"));
        assertThat(AdHocSchedules.next("WEEKLY", monday)).isEqualTo(d("2026-12-14"));
        assertThat(AdHocSchedules.next("MONTHLY", d("2026-12-10"))).isEqualTo(d("2027-01-01"));
        assertThat(AdHocSchedules.next("QUARTERLY", d("2026-12-10"))).isEqualTo(d("2027-01-01"));
        assertThat(AdHocSchedules.next("SEMI_ANNUAL", d("2026-03-10"))).isEqualTo(d("2026-07-01"));
    }
}
