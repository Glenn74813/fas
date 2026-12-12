package ph.gov.pcso.fas.workflow.internal;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Working-time arithmetic for SLA due times (TOR 1.17): only office hours on working days count, so a task opened on a
 * Friday afternoon with an eight-hour SLA is due on Monday afternoon, and one opened before a holiday skips it. Pure:
 * the office hours of each day and the holidays are given by the caller.
 */
final class WorkingTime {

    /** The office hours in force on a day: the day's span less an optional break, on the listed days of the week. */
    record Hours(LocalTime start, LocalTime end, LocalTime breakStart, LocalTime breakEnd, Set<DayOfWeek> days) {

        /** The working intervals of a day, in order. */
        List<LocalTime[]> intervals() {
            var out = new ArrayList<LocalTime[]>();
            if (breakStart == null || breakEnd == null) {
                out.add(new LocalTime[] {start, end});
            } else {
                out.add(new LocalTime[] {start, breakStart});
                out.add(new LocalTime[] {breakEnd, end});
            }
            return out;
        }

        long minutesPerDay() {
            return intervals().stream().mapToLong(i -> Duration.between(i[0], i[1]).toMinutes()).sum();
        }
    }

    /** At most this many days are walked (ten years), so a bad calendar can never loop forever. */
    static final int MAX_DAYS = 3660;

    private final ZoneId zone;
    private final Function<LocalDate, Hours> hours;
    private final Predicate<LocalDate> holiday;

    WorkingTime(ZoneId zone, Function<LocalDate, Hours> hours, Predicate<LocalDate> holiday) {
        this.zone = zone;
        this.hours = hours;
        this.holiday = holiday;
    }

    boolean workingDay(LocalDate d) {
        var h = hours.apply(d);
        return h != null && h.days().contains(d.getDayOfWeek()) && !holiday.test(d);
    }

    /** The instant that lies {@code minutes} working minutes after {@code from}. */
    Instant plus(Instant from, long minutes) {
        if (minutes <= 0) {
            return from;
        }
        var cursor = ZonedDateTime.ofInstant(from, zone);
        long remaining = minutes;
        var date = cursor.toLocalDate();
        var time = cursor.toLocalTime();
        for (int n = 0; n < MAX_DAYS; n++, date = date.plusDays(1), time = LocalTime.MIDNIGHT) {
            if (!workingDay(date)) {
                continue;
            }
            for (var i : hours.apply(date).intervals()) {
                var s = time.isAfter(i[0]) ? time : i[0];
                if (!s.isBefore(i[1])) {
                    continue;
                }
                long available = Duration.between(s, i[1]).toMinutes();
                if (remaining <= available) {
                    return date.atTime(s.plusMinutes(remaining)).atZone(zone).toInstant();
                }
                remaining -= available;
            }
        }
        throw new IllegalStateException("No working time in the calendar for " + MAX_DAYS + " days");
    }

    /** Working minutes between two instants (zero when {@code to} is not after {@code from}). */
    long minutesBetween(Instant from, Instant to) {
        if (!to.isAfter(from)) {
            return 0;
        }
        var a = ZonedDateTime.ofInstant(from, zone);
        var b = ZonedDateTime.ofInstant(to, zone);
        long total = 0;
        var date = a.toLocalDate();
        for (int n = 0; n < MAX_DAYS && !date.isAfter(b.toLocalDate()); n++, date = date.plusDays(1)) {
            if (!workingDay(date)) {
                continue;
            }
            var lo = date.equals(a.toLocalDate()) ? a.toLocalTime() : LocalTime.MIDNIGHT;
            var hi = date.equals(b.toLocalDate()) ? b.toLocalTime() : LocalTime.MAX;
            for (var i : hours.apply(date).intervals()) {
                var s = lo.isAfter(i[0]) ? lo : i[0];
                var e = hi.isBefore(i[1]) ? hi : i[1];
                if (e.isAfter(s)) {
                    total += Duration.between(s, e).toMinutes();
                }
            }
        }
        return total;
    }
}
