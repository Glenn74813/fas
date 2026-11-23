package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One figure a module shows on the role dashboards of the home page (MP-21-01), e.g. vouchers approved but not yet
 * paid. A user sees the figures whose permission they hold, so each role gets its own dashboard.
 */
public interface DashboardFigure {

    enum Kind { COUNT, AMOUNT }

    /** {@code attention}: the figure asks for action (shown in the warning colour) when not zero. */
    record Value(BigDecimal value, Kind kind, String note, boolean attention) {
        public static Value count(long n, boolean attention) {
            return new Value(BigDecimal.valueOf(n), Kind.COUNT, null, attention && n > 0);
        }

        /** "1 voucher", "3 vouchers": the note under an amount. */
        public static String countOf(long n, String singular, String plural) {
            return String.format("%,d %s", n, n == 1 ? singular : plural);
        }

        public static Value amount(BigDecimal amount, String note) {
            return new Value(amount == null ? BigDecimal.ZERO : amount, Kind.AMOUNT, note, false);
        }
    }

    /** A stable code, e.g. {@code AP_UNPAID}. */
    String code();

    /** The dashboard section, matching a menu section, e.g. "Payables". */
    String area();

    String label();

    String permission();

    /** Where the figure leads, e.g. {@code /payables}. */
    String link();

    /** Shown in this order within its area. */
    default int order() {
        return 100;
    }

    Value value(LocalDate today);

    /** A figure computed by {@code value}; the module writes its fixed query there, never from a request. */
    static DashboardFigure of(String code, String area, String label, String permission, String link, int order,
            java.util.function.Function<LocalDate, Value> value) {
        return new DashboardFigure() {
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

            public int order() {
                return order;
            }

            public Value value(LocalDate today) {
                return value.apply(today);
            }
        };
    }
}
