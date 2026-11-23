package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset.Field;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset.Kind;

/**
 * Turns an ad hoc report definition into one SQL statement over a dataset (MP-5.6-21). Every column, filter and sort
 * names a field by key and is looked up in the dataset, so the SQL text holds only the module's own expressions, fixed
 * keywords and numbered parameters; every value a user typed is bound. Pure, so it is tested without a database.
 */
final class AdHocQuery {

    static final int MAX_COLUMNS = 40; // enough for every field of a dataset, as an auditor extracts them (COA Financial Audit Manual)
    static final int MAX_FILTERS = 20;
    static final int MAX_VALUES = 100;
    static final int MAX_SORT = 3;

    static final Set<String> AGGREGATES = Set.of("SUM", "AVG", "MIN", "MAX", "COUNT");
    static final Set<String> BUCKETS = Set.of("DAY", "MONTH", "QUARTER", "YEAR");
    static final Map<Kind, Set<String>> OPERATORS = Map.of(
            Kind.TEXT, Set.of("EQ", "NE", "IN", "NOT_IN", "CONTAINS", "STARTS_WITH", "BLANK", "NOT_BLANK"),
            Kind.DATE, Set.of("EQ", "ON_OR_AFTER", "ON_OR_BEFORE", "BETWEEN", "BLANK", "NOT_BLANK"),
            Kind.AMOUNT, Set.of("EQ", "NE", "GT", "GTE", "LT", "LTE", "BETWEEN"));

    /** One output column: a field as it is, bucketed (dates), or summarised. COUNT without a field counts records. */
    record Column(String field, String aggregate, String bucket) {
    }

    record Filter(String field, String op, List<String> values) {
    }

    /** Sort by the column at {@code column} (0-based), ASC or DESC. */
    record Sort(int column, String direction) {
    }

    record Definition(String dataset, List<Column> columns, List<Filter> filters, List<Sort> sort) {
    }

    /** What a result column holds: TEXT, DATE, AMOUNT or COUNT (a whole number). */
    record Header(String label, String kind, boolean total) {
    }

    /** The statement, its parameters, the result columns, and the totals statement (null when nothing is totalled). */
    record Compiled(String sql, String totalsSql, Map<String, Object> params, List<Header> headers, boolean grouped) {
    }

    private AdHocQuery() {
    }

    static Compiled compile(AdHocDataset ds, Definition d, LocalDate from, LocalDate to, int limit) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        var years = Math.max(1, ds.maxYears());
        if (from.plusYears(years).isBefore(to)) {
            throw new Errors.RuleViolation("RANGE_TOO_LONG", "Ask for at most " + years + " years at a time");
        }
        var columns = d.columns() == null ? List.<Column>of() : d.columns();
        var filters = d.filters() == null ? List.<Filter>of() : d.filters();
        var sorts = d.sort() == null ? List.<Sort>of() : d.sort();
        if (columns.isEmpty() || columns.size() > MAX_COLUMNS) {
            throw new Errors.RuleViolation("ADHOC_COLUMNS", "Choose 1 to " + MAX_COLUMNS + " columns");
        }
        if (filters.size() > MAX_FILTERS) {
            throw new Errors.RuleViolation("ADHOC_FILTERS", "Use at most " + MAX_FILTERS + " filters");
        }
        if (sorts.size() > MAX_SORT) {
            throw new Errors.RuleViolation("ADHOC_SORT", "Sort by at most " + MAX_SORT + " columns");
        }
        var fields = ds.fields().stream().collect(Collectors.toMap(Field::key, f -> f));
        var params = new HashMap<String, Object>();
        var where = new ArrayList<String>();
        if (ds.where() != null) {
            where.add("(" + ds.where() + ")");
        }
        var period = fields.get(ds.periodField());
        where.add(period.sql() + " BETWEEN :p_from AND :p_to");
        params.put("p_from", from);
        params.put("p_to", to);
        for (var f : filters) {
            where.add(condition(field(fields, f.field()), f, params));
        }

        var grouped = columns.stream().anyMatch(c -> c.aggregate() != null && !c.aggregate().isBlank());
        var select = new ArrayList<String>();
        var group = new ArrayList<String>();
        var totals = new ArrayList<String>();
        var headers = new ArrayList<Header>();
        for (int i = 0; i < columns.size(); i++) {
            var c = columns.get(i);
            var agg = c.aggregate() == null || c.aggregate().isBlank() ? null : c.aggregate().trim().toUpperCase(Locale.ROOT);
            var alias = " AS c" + i;
            if (agg != null) {
                if (!AGGREGATES.contains(agg)) {
                    throw new Errors.RuleViolation("ADHOC_AGGREGATE", "Unknown summary " + c.aggregate());
                }
                if ("COUNT".equals(agg)) {
                    var f = c.field() == null || c.field().isBlank() ? null : field(fields, c.field());
                    var expr = f == null ? "COUNT(*)" : "COUNT(" + f.sql() + ")";
                    select.add(expr + alias);
                    totals.add(expr);
                    headers.add(new Header(f == null ? "Number of records" : "Count of " + lower(f.label()), "COUNT", true));
                    continue;
                }
                var f = field(fields, c.field());
                var numeric = f.kind() == Kind.AMOUNT;
                if (!numeric && !(f.kind() == Kind.DATE && (agg.equals("MIN") || agg.equals("MAX")))) {
                    throw new Errors.RuleViolation("ADHOC_AGGREGATE", f.label() + " cannot be summarised with " + agg.toLowerCase(Locale.ROOT));
                }
                select.add(agg + "(" + f.sql() + ")" + alias);
                var summed = agg.equals("SUM");
                totals.add(summed ? "SUM(" + f.sql() + ")" : "NULL");
                headers.add(new Header(summaryLabel(agg, f.label(), numeric), numeric ? "AMOUNT" : "DATE", summed));
                continue;
            }
            var f = field(fields, c.field());
            var expr = f.sql();
            var kind = f.kind().name();
            var label = f.label();
            if (c.bucket() != null && !c.bucket().isBlank()) {
                var bucket = c.bucket().trim().toUpperCase(Locale.ROOT);
                if (f.kind() != Kind.DATE || !BUCKETS.contains(bucket)) {
                    throw new Errors.RuleViolation("ADHOC_BUCKET", "Only dates are grouped by day, month, quarter or year");
                }
                switch (bucket) {
                    case "MONTH" -> { expr = "CONVERT(CHAR(7), " + f.sql() + ", 126)"; kind = "TEXT"; label = label + " (month)"; }
                    case "QUARTER" -> { expr = "CONCAT(YEAR(" + f.sql() + "), '-Q', DATEPART(QUARTER, " + f.sql() + "))"; kind = "TEXT"; label = label + " (quarter)"; }
                    case "YEAR" -> { expr = "CAST(YEAR(" + f.sql() + ") AS CHAR(4))"; kind = "TEXT"; label = label + " (year)"; }
                    default -> { }
                }
            }
            select.add(expr + alias);
            group.add(expr);
            var listedAmount = !grouped && f.kind() == Kind.AMOUNT;
            totals.add(listedAmount ? "SUM(" + expr + ")" : "NULL");
            headers.add(new Header(label, kind, listedAmount));
        }

        var order = new ArrayList<String>();
        for (var s : sorts) {
            if (s.column() < 0 || s.column() >= columns.size()) {
                throw new Errors.RuleViolation("ADHOC_SORT", "Sort by one of the report's columns");
            }
            var dir = s.direction() == null ? "ASC" : s.direction().trim().toUpperCase(Locale.ROOT);
            if (!dir.equals("ASC") && !dir.equals("DESC")) {
                throw new Errors.RuleViolation("ADHOC_SORT", "Sort ascending or descending");
            }
            order.add("c" + s.column() + " " + dir);
        }
        if (order.isEmpty()) {
            order.add(grouped ? (group.isEmpty() ? "c0" : "c" + firstGroupColumn(columns)) : period.sql());
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit");
        }
        var whereSql = String.join("\n  AND ", where);
        var sql = "SELECT TOP (" + limit + ") " + String.join(", ", select) + "\nFROM " + ds.from() + "\nWHERE " + whereSql
                + (grouped && !group.isEmpty() ? "\nGROUP BY " + String.join(", ", group) : "")
                + "\nORDER BY " + String.join(", ", order);
        var totalsSql = headers.stream().anyMatch(Header::total)
                ? "SELECT " + String.join(", ", totals) + "\nFROM " + ds.from() + "\nWHERE " + whereSql
                : null;
        return new Compiled(sql, totalsSql, params, headers, grouped);
    }

    private static int firstGroupColumn(List<Column> columns) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).aggregate() == null || columns.get(i).aggregate().isBlank()) {
                return i;
            }
        }
        return 0;
    }

    private static Field field(Map<String, Field> fields, String key) {
        var f = key == null ? null : fields.get(key);
        if (f == null) {
            throw new Errors.RuleViolation("ADHOC_FIELD", "Unknown field " + key);
        }
        return f;
    }

    private static String condition(Field f, Filter filter, Map<String, Object> params) {
        var op = filter.op() == null ? "" : filter.op().trim().toUpperCase(Locale.ROOT);
        if (!OPERATORS.get(f.kind()).contains(op)) {
            throw new Errors.RuleViolation("ADHOC_OPERATOR", f.label() + " cannot be filtered with " + filter.op());
        }
        var values = filter.values() == null ? List.<String>of() : filter.values().stream().map(v -> v == null ? "" : v.trim()).toList();
        if (values.size() > MAX_VALUES) {
            throw new Errors.RuleViolation("ADHOC_VALUES", "Give at most " + MAX_VALUES + " values in one filter");
        }
        var e = f.sql();
        switch (op) {
            case "BLANK":
                return f.kind() == Kind.TEXT ? "(" + e + " IS NULL OR " + e + " = '')" : e + " IS NULL";
            case "NOT_BLANK":
                return f.kind() == Kind.TEXT ? "(" + e + " IS NOT NULL AND " + e + " <> '')" : e + " IS NOT NULL";
            case "IN":
            case "NOT_IN": {
                var names = new ArrayList<String>();
                for (var v : nonEmpty(values, f)) {
                    names.add(":" + bind(params, v));
                }
                return e + (op.equals("IN") ? " IN (" : " NOT IN (") + String.join(", ", names) + ")";
            }
            case "BETWEEN": {
                if (values.size() != 2 || values.get(0).isEmpty() || values.get(1).isEmpty()) {
                    throw new Errors.RuleViolation("ADHOC_VALUES", f.label() + ": give a lower and an upper value");
                }
                return e + " BETWEEN :" + bind(params, value(f, values.get(0))) + " AND :" + bind(params, value(f, values.get(1)));
            }
            default: {
                if (values.size() != 1 || values.get(0).isEmpty()) {
                    throw new Errors.RuleViolation("ADHOC_VALUES", f.label() + ": give one value");
                }
                var v = values.get(0);
                return switch (op) {
                    case "CONTAINS" -> e + " LIKE :" + bind(params, "%" + likeEscape(v) + "%") + " ESCAPE '\\'";
                    case "STARTS_WITH" -> e + " LIKE :" + bind(params, likeEscape(v) + "%") + " ESCAPE '\\'";
                    case "EQ" -> e + " = :" + bind(params, value(f, v));
                    case "NE" -> e + " <> :" + bind(params, value(f, v));
                    case "GT" -> e + " > :" + bind(params, value(f, v));
                    case "GTE" -> e + " >= :" + bind(params, value(f, v));
                    case "LT" -> e + " < :" + bind(params, value(f, v));
                    case "LTE" -> e + " <= :" + bind(params, value(f, v));
                    case "ON_OR_AFTER" -> e + " >= :" + bind(params, value(f, v));
                    case "ON_OR_BEFORE" -> e + " <= :" + bind(params, value(f, v));
                    default -> throw new IllegalStateException(op);
                };
            }
        }
    }

    private static List<Object> nonEmpty(List<String> values, Field f) {
        var out = values.stream().filter(v -> !v.isEmpty()).map(v -> value(f, v)).toList();
        if (out.isEmpty()) {
            throw new Errors.RuleViolation("ADHOC_VALUES", f.label() + ": give at least one value");
        }
        return out;
    }

    private static Object value(Field f, String v) {
        try {
            return switch (f.kind()) {
                case TEXT -> v;
                case DATE -> LocalDate.parse(v);
                case AMOUNT -> new BigDecimal(v.replace(",", ""));
            };
        } catch (DateTimeParseException | NumberFormatException ex) {
            throw new Errors.RuleViolation("ADHOC_VALUES", f.label() + ": " + v + " is not a " + (f.kind() == Kind.DATE ? "date (YYYY-MM-DD)" : "number"));
        }
    }

    private static String bind(Map<String, Object> params, Object value) {
        var name = "v" + params.size();
        params.put(name, value);
        return name;
    }

    static String likeEscape(String v) {
        return v.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("[", "\\[");
    }

    private static String summaryLabel(String agg, String label, boolean amount) {
        return switch (agg) {
            case "SUM" -> "Total " + lower(label);
            case "AVG" -> "Average " + lower(label);
            case "MIN" -> (amount ? "Lowest " : "Earliest ") + lower(label);
            case "MAX" -> (amount ? "Highest " : "Latest ") + lower(label);
            default -> label;
        };
    }

    private static String lower(String label) {
        return label.isEmpty() ? label : Character.toLowerCase(label.charAt(0)) + label.substring(1);
    }
}
