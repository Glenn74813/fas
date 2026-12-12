package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * The columns of a date-driven report (TOR 6.1, 6.3, 6.5, 6.10), pure: a date range split by a frequency (daily,
 * monthly, quarterly, semi-annual or yearly, on calendar boundaries and cut to the range), an optional total for the
 * range, and comparison columns as of other dates, each covering a range of the same shape ending on that date.
 */
final class ReportColumns {

    enum Frequency { NONE, DAILY, MONTHLY, QUARTERLY, SEMI_ANNUAL, YEARLY }

    /** {@code kind}: PERIOD (a column of the range), TOTAL (the whole range) or COMPARISON (as of another date). */
    record ReportColumn(String label, LocalDate from, LocalDate to, String kind) {
    }

    static final int MAX_COLUMNS = 62;
    static final int MAX_COMPARISONS = 4;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    private ReportColumns() {
    }

    static Frequency frequency(String s) {
        if (s == null || s.isBlank()) {
            return Frequency.NONE;
        }
        try {
            return Frequency.valueOf(s.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_FREQUENCY", "Frequency is NONE, DAILY, MONTHLY, QUARTERLY, SEMI_ANNUAL or YEARLY");
        }
    }

    static void checkRange(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        if (from.plusYears(10).isBefore(to)) {
            throw new Errors.RuleViolation("RANGE_TOO_LONG", "Ask for at most ten years at a time");
        }
    }

    /**
     * The columns: the range split by {@code frequency} (one column for NONE), then a TOTAL column for the range when it
     * was split in more than one and {@code total} is asked, then one COMPARISON per date.
     */
    static List<ReportColumn> columns(LocalDate from, LocalDate to, Frequency frequency, boolean total, List<LocalDate> compare) {
        checkRange(from, to);
        var out = new ArrayList<ReportColumn>();
        if (frequency == Frequency.NONE) {
            out.add(new ReportColumn(rangeLabel(from, to), from, to, "PERIOD"));
        } else {
            var start = from;
            while (!start.isAfter(to)) {
                var end = end(start, frequency);
                if (end.isAfter(to)) {
                    end = to;
                }
                out.add(new ReportColumn(label(start, end, frequency), start, end, "PERIOD"));
                if (out.size() > MAX_COLUMNS) {
                    throw new Errors.RuleViolation("TOO_MANY_COLUMNS", "At most " + MAX_COLUMNS + " columns: choose a longer frequency or a shorter range");
                }
                start = end.plusDays(1);
            }
            if (total && out.size() > 1) {
                out.add(new ReportColumn("Total, " + rangeLabel(from, to), from, to, "TOTAL"));
            }
        }
        var dates = compare == null ? List.<LocalDate>of() : compare.stream().filter(d -> d != null).distinct().toList();
        if (dates.size() > MAX_COMPARISONS) {
            throw new Errors.RuleViolation("INVALID_COMPARISON", "Compare with at most " + MAX_COMPARISONS + " dates");
        }
        for (var d : dates) {
            var start = comparableStart(from, to, d);
            out.add(new ReportColumn(rangeLabel(start, d), start, d, "COMPARISON"));
        }
        return out;
    }

    /**
     * The start of a range of the same shape as {@code from}–{@code to} ending on {@code asOf}: whole months when the
     * range is whole months (January 1–December 31 against December 31 of an earlier year is that whole year), else
     * the same number of days.
     */
    static LocalDate comparableStart(LocalDate from, LocalDate to, LocalDate asOf) {
        var wholeMonths = from.getDayOfMonth() == 1 && to.equals(to.withDayOfMonth(to.lengthOfMonth()));
        if (wholeMonths && asOf.equals(asOf.withDayOfMonth(asOf.lengthOfMonth()))) {
            var months = ChronoUnit.MONTHS.between(from, to.plusDays(1));
            return asOf.plusDays(1).minusMonths(months);
        }
        return asOf.minusDays(ChronoUnit.DAYS.between(from, to));
    }

    private static LocalDate end(LocalDate start, Frequency f) {
        return switch (f) {
            case DAILY -> start;
            case MONTHLY -> start.withDayOfMonth(start.lengthOfMonth());
            case QUARTERLY -> {
                var lastMonth = ((start.getMonthValue() - 1) / 3) * 3 + 3;
                var d = start.withMonth(lastMonth);
                yield d.withDayOfMonth(d.lengthOfMonth());
            }
            case SEMI_ANNUAL -> start.getMonthValue() <= 6 ? LocalDate.of(start.getYear(), 6, 30) : LocalDate.of(start.getYear(), 12, 31);
            case YEARLY -> LocalDate.of(start.getYear(), 12, 31);
            case NONE -> start;
        };
    }

    private static String label(LocalDate start, LocalDate end, Frequency f) {
        var whole = switch (f) {
            case DAILY -> true;
            case MONTHLY -> start.getDayOfMonth() == 1 && end.equals(start.withDayOfMonth(start.lengthOfMonth()));
            case QUARTERLY -> start.equals(LocalDate.of(start.getYear(), ((start.getMonthValue() - 1) / 3) * 3 + 1, 1)) && end.equals(end(start, f));
            case SEMI_ANNUAL -> (start.getDayOfYear() == 1 || start.equals(LocalDate.of(start.getYear(), 7, 1))) && end.equals(end(start, f));
            case YEARLY -> start.getDayOfYear() == 1 && end.equals(LocalDate.of(start.getYear(), 12, 31));
            case NONE -> false;
        };
        if (!whole) {
            return rangeLabel(start, end);
        }
        return switch (f) {
            case DAILY -> DAY.format(start);
            case MONTHLY -> MONTH.format(start);
            case QUARTERLY -> "Q" + ((start.getMonthValue() - 1) / 3 + 1) + " " + start.getYear();
            case SEMI_ANNUAL -> (start.getMonthValue() <= 6 ? "1st half " : "2nd half ") + start.getYear();
            case YEARLY -> "Year " + start.getYear();
            case NONE -> rangeLabel(start, end);
        };
    }

    static String rangeLabel(LocalDate from, LocalDate to) {
        return from.equals(to) ? DAY.format(to) : DAY.format(from) + " to " + DAY.format(to);
    }

    /** {@code current - earlier}. */
    static BigDecimal variance(BigDecimal current, BigDecimal earlier) {
        return nz(current).subtract(nz(earlier));
    }

    /** The variance as a percentage of the earlier amount (of its absolute value), to two places; null when it is nil. */
    static BigDecimal percent(BigDecimal current, BigDecimal earlier) {
        if (earlier == null || earlier.signum() == 0) {
            return null;
        }
        return variance(current, earlier).multiply(BigDecimal.valueOf(100)).divide(earlier.abs(), 2, RoundingMode.HALF_UP);
    }

    static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
