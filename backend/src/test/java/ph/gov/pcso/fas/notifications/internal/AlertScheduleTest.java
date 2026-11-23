package ph.gov.pcso.fas.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.notifications.internal.AlertService.Frequency;

/** When scheduled alerts are due (TOR 22.2.4). */
@Tag("TOR-22.2.4")
class AlertScheduleTest {

    static final LocalDate TUE = LocalDate.of(2026, 10, 27);

    @Test
    void dailyWeeklyAndMonthly() {
        assertThat(AlertService.due(Frequency.DAILY, null, null, TUE, null)).isTrue();
        assertThat(AlertService.due(Frequency.DAILY, null, null, TUE, TUE)).isFalse(); // once a day
        assertThat(AlertService.due(Frequency.DAILY, null, null, TUE, TUE.minusDays(1))).isTrue();
        assertThat(AlertService.due(Frequency.WEEKLY, 2, null, TUE, null)).isTrue();
        assertThat(AlertService.due(Frequency.WEEKLY, 1, null, TUE, null)).isFalse();
        assertThat(AlertService.due(Frequency.MONTHLY, 27, null, TUE, null)).isFalse(); // monthDay is the third argument
        assertThat(AlertService.due(Frequency.MONTHLY, null, 27, TUE, null)).isTrue();
        // day 31 falls on the last day of shorter months
        assertThat(AlertService.due(Frequency.MONTHLY, null, 31, LocalDate.of(2027, 2, 28), null)).isTrue();
        assertThat(AlertService.due(Frequency.MONTHLY, null, 31, LocalDate.of(2027, 3, 30), null)).isFalse();
    }

    @Test
    void schedulesInWords() {
        assertThat(AlertService.schedule(Frequency.WEEKLY, 1, null)).isEqualTo("Every Monday");
        assertThat(AlertService.schedule(Frequency.MONTHLY, null, 31)).isEqualTo("Monthly on day 31 (or the last day)");
        assertThat(AlertService.schedule(Frequency.DAILY, null, null)).isEqualTo("Every day");
    }
}
