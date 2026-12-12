package ph.gov.pcso.fas.shared.reporting;

import java.util.List;

/**
 * A set of records a module offers to the ad hoc report builder (MP-5.6-21, TOR 6.2, 6.11, 13.8(5), 25.1.15(3)): posted
 * journal lines, disbursement vouchers, receivables … The module describes its records and their fields; the builder
 * lets a user choose fields, filters, grouping and sort, and writes the query from these descriptions only. Nothing a
 * user sends becomes SQL: field keys are looked up here and every value is a bound parameter.
 */
public interface AdHocDataset {

    /** How a field can be filtered, grouped and summed. */
    enum Kind {
        /** Codes, names and descriptions. */
        TEXT,
        /** Calendar dates; grouping can bucket them by month or year. */
        DATE,
        /** Peso amounts: summed, averaged, smallest or largest. */
        AMOUNT
    }

    /**
     * One field. {@code sql} is a fixed expression over {@link #from()}'s aliases, written by the module (never from a
     * request); {@code choices} lists the values a TEXT field takes, for a pick list (empty: typed in).
     */
    record Field(String key, String label, Kind kind, String sql, List<String> choices) {
        public static Field text(String key, String label, String sql) {
            return new Field(key, label, Kind.TEXT, sql, List.of());
        }

        public static Field choice(String key, String label, String sql, List<String> choices) {
            return new Field(key, label, Kind.TEXT, sql, List.copyOf(choices));
        }

        public static Field date(String key, String label, String sql) {
            return new Field(key, label, Kind.DATE, sql, List.of());
        }

        public static Field amount(String key, String label, String sql) {
            return new Field(key, label, Kind.AMOUNT, sql, List.of());
        }
    }

    /**
     * The reporting dimensions of the office a record belongs to (TOR 1.2): its sector, department, division, area,
     * region and branch, from {@code org.v_unit} joined as {@code alias}.
     */
    static List<Field> dimensionFields(String alias) {
        return List.of(Field.text("sector", "Sector", alias + ".sector_name"), Field.text("department", "Department", alias + ".department_name"),
                Field.text("division", "Division", alias + ".division_name"), Field.text("area", "Area", alias + ".area_name"),
                Field.text("region", "Region", alias + ".region_name"), Field.text("branch", "Branch", alias + ".branch_name"));
    }

    /** A stable code, e.g. {@code GL_LINES}. */
    String code();

    /** The name shown to users, e.g. "Posted journal lines". */
    String name();

    /** What one record is, e.g. "one line of a posted journal". */
    String description();

    /** The permission a user needs to report on these records. */
    String readPermission();

    /** The fixed FROM clause with its joins, e.g. {@code acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id}. */
    String from();

    /** A fixed condition every report on these records keeps (e.g. posted journals only); null for none. */
    String where();

    /** The key of the DATE field a report's period applies to. */
    String periodField();

    /** The longest period one report may cover. Registers (e.g. property by acquisition date) may allow more. */
    default int maxYears() {
        return 5;
    }

    /** The fields, in the order offered. */
    List<Field> fields();

    /** The fields shown when a user starts a new report. */
    List<String> defaultFields();
}
