package ph.gov.pcso.fas.workflow.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.util.EnumSet;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** SLA due times in working hours (TOR 1.17): office hours, lunch break, weekends and holidays are not counted. */
class WorkingTimeTest {

    static final ZoneId MANILA = ZoneId.of("Asia/Manila");
    static final WorkingTime.Hours HOURS = new WorkingTime.Hours(LocalTime.of(8, 0), LocalTime.of(17, 0), LocalTime.of(12, 0), LocalTime.of(13, 0),
            EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
    // Thursday 10 April 2031 is a (test) holiday
    static final WorkingTime CAL = new WorkingTime(MANILA, d -> HOURS, d -> Set.of(java.time.LocalDate.of(2031, 4, 10)).contains(d));

    static Instant at(int month, int day, int hour, int minute) {
        return LocalDateTime.of(2031, month, day, hour, minute).atZone(MANILA).toInstant();
    }

    @Test
    void aFridayAfternoonTaskIsDueOnMonday() {
        // Friday 4 April 2031, 16:00 + 8 working hours: 1 on Friday, 4 + 3 on Monday
        assertThat(CAL.plus(at(4, 4, 16, 0), 8 * 60)).isEqualTo(at(4, 7, 16, 0));
        assertThat(CAL.minutesBetween(at(4, 4, 16, 0), at(4, 7, 16, 0))).isEqualTo(8 * 60);
    }

    @Test
    void holidaysAreSkipped() {
        // Wednesday 9 April 16:00, Thursday a holiday: due Friday 16:00
        assertThat(CAL.plus(at(4, 9, 16, 0), 8 * 60)).isEqualTo(at(4, 11, 16, 0));
        assertThat(CAL.minutesBetween(at(4, 9, 16, 0), at(4, 11, 16, 0))).isEqualTo(8 * 60);
        assertThat(CAL.workingDay(java.time.LocalDate.of(2031, 4, 10))).isFalse();
        assertThat(CAL.workingDay(java.time.LocalDate.of(2031, 4, 12))).as("a Saturday").isFalse();
    }

    @Test
    void theLunchBreakAndTimeOutsideOfficeHoursDoNotCount() {
        assertThat(CAL.plus(at(4, 8, 11, 0), 120)).isEqualTo(at(4, 8, 14, 0));
        // opened on a Saturday: the clock starts on Monday at 8
        assertThat(CAL.plus(at(4, 5, 10, 0), 60)).isEqualTo(at(4, 7, 9, 0));
        assertThat(CAL.minutesBetween(at(4, 5, 10, 0), at(4, 6, 22, 0))).isZero();
        // opened in the evening: counts from the next morning
        assertThat(CAL.minutesBetween(at(4, 8, 19, 0), at(4, 9, 9, 30))).isEqualTo(90);
    }
}
