package ph.gov.pcso.fas.bankreconciliation.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** The schedule rules (TOR 18.2) and the download format checks (TOR 18.3). */
class DailyReconRulesTest {

    private static final Predicate<LocalDate> WEEKDAYS = d -> d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY;

    private static StatementSchedules.Schedule schedule(String freq, List<String> days, Integer dom, int grace) {
        return new StatementSchedules.Schedule(UUID.randomUUID(), 1, "BANK_STATEMENT", freq, days, dom, grace, LocalDate.of(2026, 1, 1), true,
                "APPROVED", "r", 1, Instant.now(), 2L, Instant.now(), null);
    }

    @Test
    void dailyExpectsWorkingDaysWeeklyTheChosenDaysMonthlyTheDayOrTheMonthsLast() {
        var friday = LocalDate.of(2026, 12, 11);
        var saturday = friday.plusDays(1);
        assertThat(StatementSchedules.expects(schedule("DAILY", List.of(), null, 1), friday, WEEKDAYS)).isTrue();
        assertThat(StatementSchedules.expects(schedule("DAILY", List.of(), null, 1), saturday, WEEKDAYS)).isFalse();
        assertThat(StatementSchedules.expects(schedule("WEEKLY", List.of("MON", "FRI"), null, 1), friday, WEEKDAYS)).isTrue();
        assertThat(StatementSchedules.expects(schedule("WEEKLY", List.of("MON"), null, 1), friday, WEEKDAYS)).isFalse();
        assertThat(StatementSchedules.expects(schedule("MONTHLY", List.of(), 31, 5), LocalDate.of(2027, 2, 28), WEEKDAYS)).isTrue();
        assertThat(StatementSchedules.expects(schedule("MONTHLY", List.of(), 31, 5), LocalDate.of(2027, 2, 27), WEEKDAYS)).isFalse();
        assertThat(StatementSchedules.expects(schedule("DAILY", List.of(), null, 1), LocalDate.of(2025, 12, 31), WEEKDAYS)).isFalse(); // before effectivity
    }

    @Test
    void theGraceCountsWorkingDaysOnly() {
        var friday = LocalDate.of(2026, 12, 11);
        assertThat(StatementSchedules.dueBy(friday, 0, WEEKDAYS)).isEqualTo(friday);
        assertThat(StatementSchedules.dueBy(friday, 1, WEEKDAYS)).isEqualTo(friday.plusDays(3)); // Monday
        assertThat(StatementSchedules.describe(schedule("WEEKLY", List.of("MON", "WED"), null, 2))).isEqualTo("Every Monday, Wednesday; late after 2 working days");
    }

    @Test
    void theDownloadFormatIsChecked() {
        var json = new ObjectMapper();
        assertThat(TransactionDownload.problems(BankReconPlaceholders.PCSO_FORMAT, json)).isEmpty();
        assertThat(TransactionDownload.problems("not json", json)).hasSize(1);
        assertThat(TransactionDownload.problems("""
                {"name":"x","delimiter":",","dateFormat":"qqqq-bad-{","header":true,"columns":[{"field":"NOPE","title":"a"}]}""", json))
                .anyMatch(p -> p.startsWith("Unknown field NOPE")).anyMatch(p -> p.contains("transaction date")).anyMatch(p -> p.contains("amounts"));
        assertThat(Csv.cell("+63 2 1234")).isEqualTo("'+63 2 1234");
        assertThat(Csv.cell("a,b")).isEqualTo("\"a,b\"");
    }
}
