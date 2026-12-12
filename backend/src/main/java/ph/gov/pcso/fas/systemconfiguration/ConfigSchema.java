package ph.gov.pcso.fas.systemconfiguration;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

/**
 * The form of a structured (JSON) setting (Increment 161): its fields, their types, whether they are required, their
 * ranges, choices and pickers, and the tables of rows it holds. The Settings screen draws an editor from it instead of a
 * raw-JSON box; the module's {@link ConfigValueValidator} still decides whether a value is acceptable. A module
 * contributes the forms of its settings through a {@link ConfigSchemaContributor} kept next to its validator.
 *
 * @param key        the setting
 * @param group      the module group it is listed under on Settings
 * @param title      a plain name ("Write-off policy"), shown instead of the key
 * @param help       what the setting controls, in plain words
 * @param legalBasis the law, circular or standard the setting follows, or the placeholder note when PCSO has not decided
 * @param example    a complete valid value (JSON), offered when nothing is approved yet and used by the round-trip test
 * @param root       the value's form
 */
public record ConfigSchema(String key, Group group, String title, String help, String legalBasis, String example, Field root) {

    /** The module groups of the Settings screen. */
    public enum Group {
        GL("General ledger and closing"), AR("AR and write-offs"), AP("AP and tax"), CASH("Cash and checks"), BILLING("Billing"),
        BUDGET("Budget"), REVENUE("Revenue allocation"), NOTIFICATIONS("Notifications"), INTEGRATIONS("Integrations"), SYSTEM("System");

        private final String label;

        Group(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * What a field holds. LIST is a list of single values ({@code item}); TABLE a list of rows ({@code fields}); OBJECT a
     * group of fields; MAP a two-column table whose first column ({@code key}) names the entry and second ({@code item})
     * holds its value; PICK a code chosen from the records named by {@code picker}.
     */
    public enum Kind {
        TEXT, LONG_TEXT, NUMBER, INTEGER, BOOLEAN, DATE, ENUM, PICK, LIST, TABLE, OBJECT, MAP
    }

    /** The records a PICK field chooses from. */
    public enum Picker {
        ACCOUNT, ACCOUNT_PREFIX, FUND, GAME, OFFICE, OFFICE_TYPE, BANK_ACCOUNT, DOCUMENT_KIND, USER, ROLE, SERIES, SUPPLIER, COLLECTION_NATURE,
        TAX_CODE
    }

    public record Option(String value, String label) {
    }

    /**
     * One field. {@code unit} is fraction (0.05 = 5%), percent, pesos, days, months, hours or years; {@code unique} (set with {@link #distinct()}) means no
     * two rows of a table (or entries of a list) may repeat it.
     */
    public record Field(String name, String label, Kind kind, boolean required, BigDecimal min, BigDecimal max, String unit, String help,
            List<Option> options, Picker picker, List<Field> fields, Field item, Field key, Integer maxLength, String pattern, boolean unique) {

        public Field req() {
            return new Field(name, label, kind, true, min, max, unit, help, options, picker, fields, item, key, maxLength, pattern, unique);
        }

        public Field range(Number lo, Number hi) {
            return new Field(name, label, kind, required, lo == null ? null : new BigDecimal(lo.toString()), hi == null ? null : new BigDecimal(hi.toString()),
                    unit, help, options, picker, fields, item, key, maxLength, pattern, unique);
        }

        public Field unit(String u) {
            return new Field(name, label, kind, required, min, max, u, help, options, picker, fields, item, key, maxLength, pattern, unique);
        }

        public Field help(String h) {
            return new Field(name, label, kind, required, min, max, unit, h, options, picker, fields, item, key, maxLength, pattern, unique);
        }

        public Field maxLength(int n) {
            return new Field(name, label, kind, required, min, max, unit, help, options, picker, fields, item, key, n, pattern, unique);
        }

        public Field pattern(String p) {
            return new Field(name, label, kind, required, min, max, unit, help, options, picker, fields, item, key, maxLength, p, unique);
        }

        public Field distinct() {
            return new Field(name, label, kind, required, min, max, unit, help, options, picker, fields, item, key, maxLength, pattern, true);
        }

        /** A fraction between 0 and 1 (0.05 = 5%). */
        public Field fraction() {
            return unit("fraction").range(0, 1);
        }
    }

    // --- builders, so a module's forms read like a list of fields ---

    private static Field f(String name, String label, Kind kind) {
        return new Field(name, label, kind, false, null, null, null, null, List.of(), null, List.of(), null, null, null, null, false);
    }

    public static Field text(String name, String label) {
        return f(name, label, Kind.TEXT);
    }

    public static Field longText(String name, String label) {
        return f(name, label, Kind.LONG_TEXT);
    }

    public static Field number(String name, String label) {
        return f(name, label, Kind.NUMBER);
    }

    public static Field integer(String name, String label) {
        return f(name, label, Kind.INTEGER);
    }

    public static Field bool(String name, String label) {
        return f(name, label, Kind.BOOLEAN);
    }

    public static Field date(String name, String label) {
        return f(name, label, Kind.DATE);
    }

    /** A choice; each option is written {@code "VALUE=Label"} (or just {@code "VALUE"} when the value reads well). */
    public static Field choice(String name, String label, String... options) {
        var opts = Arrays.stream(options).map(o -> {
            var i = o.indexOf('=');
            return i < 0 ? new Option(o, o) : new Option(o.substring(0, i), o.substring(i + 1));
        }).toList();
        return new Field(name, label, Kind.ENUM, false, null, null, null, null, opts, null, List.of(), null, null, null, null, false);
    }

    public static Field pick(String name, String label, Picker picker) {
        return new Field(name, label, Kind.PICK, false, null, null, null, null, List.of(), picker, List.of(), null, null, null, null, false);
    }

    public static Field list(String name, String label, Field item) {
        return new Field(name, label, Kind.LIST, false, null, null, null, null, List.of(), null, List.of(), item, null, null, null, false);
    }

    public static Field table(String name, String label, Field... columns) {
        return new Field(name, label, Kind.TABLE, false, null, null, null, null, List.of(), null, List.of(columns), null, null, null, null, false);
    }

    public static Field object(String name, String label, Field... fields) {
        return new Field(name, label, Kind.OBJECT, false, null, null, null, null, List.of(), null, List.of(fields), null, null, null, null, false);
    }

    /** The whole value as a group of fields. */
    public static Field object(Field... fields) {
        return object("", "", fields);
    }

    public static Field map(String name, String label, Field key, Field value) {
        return new Field(name, label, Kind.MAP, false, null, null, null, null, List.of(), null, List.of(), value, key, null, null, false);
    }
}
