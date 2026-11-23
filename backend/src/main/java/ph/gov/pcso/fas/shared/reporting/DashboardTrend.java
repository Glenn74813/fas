package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

/**
 * A monthly series a module draws on the home page charts (MP-21-01), e.g. collections per month. Like a
 * {@link DashboardFigure}, a user sees the series whose permission they hold.
 */
public interface DashboardTrend {

    /** A stable code, e.g. {@code CASH_COLLECTED}. */
    String code();

    /** The dashboard section, matching a menu section, e.g. "Treasury". */
    String area();

    String label();

    String permission();

    /** Where the chart leads, e.g. {@code /cash}. */
    String link();

    DashboardFigure.Kind kind();

    /** Shown in this order. */
    default int order() {
        return 100;
    }

    /** The total of each month from {@code from} (a first day of a month) to {@code to}; months without activity may be left out. */
    Map<YearMonth, BigDecimal> monthly(LocalDate from, LocalDate to);

    /** A series computed by {@code monthly}; the module writes its fixed query there, never from a request. */
    static DashboardTrend of(String code, String area, String label, String permission, String link, DashboardFigure.Kind kind, int order,
            java.util.function.BiFunction<LocalDate, LocalDate, Map<YearMonth, BigDecimal>> monthly) {
        return new DashboardTrend() {
            public String code() {
                return code;
            }

            public String area() {
                return area;
            }

            public String label() {
                return label;
            }

            public String permission() {
                return permission;
            }

            public String link() {
                return link;
            }

            public DashboardFigure.Kind kind() {
                return kind;
            }

            public int order() {
                return order;
            }

            public Map<YearMonth, BigDecimal> monthly(LocalDate from, LocalDate to) {
                return monthly.apply(from, to);
            }
        };
    }

    /** Reads rows of (year, month, total) into the map {@link #monthly} returns. */
    static Map<YearMonth, BigDecimal> byMonth(java.util.List<Object[]> rows) {
        var m = new java.util.TreeMap<YearMonth, BigDecimal>();
        for (var r : rows) {
            m.put(YearMonth.of(((Number) r[0]).intValue(), ((Number) r[1]).intValue()), (BigDecimal) r[2]);
        }
        return m;
    }
}
