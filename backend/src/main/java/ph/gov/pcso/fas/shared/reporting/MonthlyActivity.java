package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One module's part of the Monthly Accomplishment Report (TOR 10.1.14(1)): what was done in a period (journals posted,
 * checks released, purchase orders issued …). Each module implements it over its own records; the report gathers every
 * implementation, so a module adds its lines without the report depending on it.
 */
public interface MonthlyActivity {

    /** One figure: {@code count} of documents and, where it has one, their {@code amount}. */
    record Line(String item, long count, BigDecimal amount) {
        public static Line of(String item, long count) {
            return new Line(item, count, null);
        }
    }

    /** The section of the report (e.g. "Journal entries"). */
    String area();

    /** Where the section sits in the report, lowest first. */
    int order();

    /** What was done between the dates; {@code fundCode} null for all funds (sections without funds ignore it). */
    List<Line> activity(LocalDate from, LocalDate to, String fundCode);

    /** The UTC instant a Manila business day starts, for comparing with timestamp columns (kept in UTC). */
    static java.time.LocalDateTime utc(LocalDate day) {
        return day.atStartOfDay(java.time.ZoneId.of("Asia/Manila")).withZoneSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime();
    }
}
