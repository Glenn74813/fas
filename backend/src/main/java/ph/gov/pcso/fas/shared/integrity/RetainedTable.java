package ph.gov.pcso.fas.shared.integrity;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A {@link RetainedRecords} over one table of the module that declares it: the module names its own table and the
 * expressions (on alias {@code t}) for the number, dates, amount, party and the settled condition, and the query runs
 * with the module's own connection. Expressions are the module's fixed SQL, never user input; criteria are bound.
 *
 * <pre>
 * RetainedTable.of(jdbc, "VOUCHERS", "Disbursement vouchers", "ap.disbursement_voucher").module("Accounts payable")
 *         .number("t.dv_no").date("t.dv_date").amount("t.net_amount").party("t.payee_name")
 *         .settled("t.status IN ('PAID', 'CANCELLED')", "paid or cancelled").filter("t.dv_no IS NOT NULL")
 *         .child("lines", "ap.dv_line", "dv_id");
 * </pre>
 */
public final class RetainedTable implements RetainedRecords {

    private final JdbcClient jdbc;
    private final String family;
    private final String name;
    private final String table;
    private String module = "";
    private String key = "t.public_id";
    private boolean uuidKey = true;
    private String number = "CAST(t.id AS NVARCHAR(100))";
    private String date = "NULL";
    private String clock;
    private String amount = "NULL";
    private String party = "NULL";
    private String settled = "1 = 1";
    private String settledRule = "always";
    private String clockRule = "the record's date";
    private String filter = "1 = 1";
    private final Map<String, String[]> children = new LinkedHashMap<>();

    private RetainedTable(JdbcClient jdbc, String family, String name, String table) {
        this.jdbc = jdbc;
        this.family = family;
        this.name = name;
        this.table = table;
    }

    public static RetainedTable of(JdbcClient jdbc, String family, String name, String table) {
        return new RetainedTable(jdbc, family, name, table);
    }

    public RetainedTable module(String v) {
        module = v;
        return this;
    }

    /** A numeric key column (for tables without a public ID), e.g. {@code t.id}. */
    public RetainedTable longKey(String column) {
        key = column;
        uuidKey = false;
        return this;
    }

    public RetainedTable number(String expr) {
        number = expr;
        return this;
    }

    /** The business date (a DATE expression), shown and searched. */
    public RetainedTable date(String expr) {
        date = expr;
        return this;
    }

    /** When the retention clock starts, if not the business date (null while it has not started), and in words. */
    public RetainedTable clock(String expr, String rule) {
        clock = expr;
        clockRule = rule;
        return this;
    }

    public RetainedTable clockRule(String rule) {
        clockRule = rule;
        return this;
    }

    public RetainedTable amount(String expr) {
        amount = expr;
        return this;
    }

    public RetainedTable party(String expr) {
        party = expr;
        return this;
    }

    /** The condition (on {@code t}) under which a record is finally settled, and the same in words. */
    public RetainedTable settled(String condition, String rule) {
        settled = condition;
        settledRule = rule;
        return this;
    }

    /** Which rows are records at all (e.g. numbered, not drafts). */
    public RetainedTable filter(String condition) {
        filter = condition;
        return this;
    }

    /** Lines kept with the record in its archive copy: {@code childTable.fkColumn = t.id}. */
    public RetainedTable child(String label, String childTable, String fkColumn) {
        return child(label, childTable, fkColumn, "id");
    }

    /** Lines kept with the record, in the order of {@code orderColumn} (for line tables without an ID). */
    public RetainedTable child(String label, String childTable, String fkColumn, String orderColumn) {
        children.put(label, new String[] {childTable, fkColumn, orderColumn});
        return this;
    }

    @Override
    public String family() {
        return family;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String module() {
        return module;
    }

    @Override
    public String table() {
        return table;
    }

    @Override
    public String clockRule() {
        return clockRule;
    }

    @Override
    public String settledRule() {
        return settledRule;
    }

    @Override
    public boolean itemised() {
        return true;
    }

    private String clockExpr() {
        return clock == null ? date : clock;
    }

    @Override
    public List<YearCount> byYear() {
        return jdbc.sql("SELECT YEAR(" + date + "), COUNT_BIG(*) FROM " + table + " t WHERE " + filter + " AND " + date + " IS NOT NULL GROUP BY YEAR(" + date
                + ") ORDER BY 1").query((rs, n) -> new YearCount(rs.getInt(1), rs.getLong(2))).list();
    }

    private String select() {
        return "SELECT " + key + ", " + number + ", " + date + ", " + clockExpr() + ", " + amount + ", " + party + ", CASE WHEN " + settled
                + " THEN 1 ELSE 0 END FROM " + table + " t WHERE " + filter;
    }

    @Override
    public List<Item> items(Query q) {
        var sql = new StringBuilder(select());
        var params = new LinkedHashMap<String, Object>();
        if (q.clockOnOrBefore() != null) {
            sql.append(" AND ").append(clockExpr()).append(" <= :clock");
            params.put("clock", q.clockOnOrBefore());
        }
        if (q.number() != null && !q.number().isBlank()) {
            sql.append(" AND ").append(number).append(" LIKE :number");
            params.put("number", "%" + like(q.number().trim()) + "%");
        }
        if (q.from() != null) {
            sql.append(" AND ").append(date).append(" >= :from");
            params.put("from", q.from());
        }
        if (q.to() != null) {
            sql.append(" AND ").append(date).append(" <= :to");
            params.put("to", q.to());
        }
        if (q.party() != null && !q.party().isBlank()) {
            sql.append(" AND ").append(party).append(" LIKE :party");
            params.put("party", "%" + like(q.party().trim()) + "%");
        }
        if (q.settledOnly()) {
            sql.append(" AND (").append(settled).append(")");
        }
        sql.append(" ORDER BY ").append(clockExpr()).append(", ").append(key).append(" OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY");
        params.put("offset", Math.max(0, q.offset()));
        params.put("limit", Math.max(1, Math.min(q.limit(), 5000)));
        var spec = jdbc.sql(sql.toString());
        for (var e : params.entrySet()) {
            spec = spec.param(e.getKey(), e.getValue());
        }
        return spec.query((rs, n) -> item(rs)).list();
    }

    @Override
    public Optional<Item> item(String ref) {
        var k = keyValue(ref);
        return k == null ? Optional.empty() : jdbc.sql(select() + " AND " + key + " = :ref").param("ref", k).query((rs, n) -> item(rs)).optional();
    }

    @Override
    public Optional<String> content(String ref) {
        var k = keyValue(ref);
        if (k == null) {
            return Optional.empty();
        }
        var lines = new StringBuilder();
        children.forEach((label, c) -> lines.append(", (SELECT c.* FROM ").append(c[0]).append(" c WHERE c.").append(c[1])
                .append(" = t.id ORDER BY c.").append(c[2]).append(" FOR JSON PATH, INCLUDE_NULL_VALUES) AS [").append(label).append("]"));
        return jdbc.sql("SELECT (SELECT t.*" + lines + " FROM " + table + " t WHERE " + key + " = :ref FOR JSON PATH, WITHOUT_ARRAY_WRAPPER, INCLUDE_NULL_VALUES)")
                .param("ref", k).query(String.class).optional();
    }

    private Object keyValue(String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        try {
            return uuidKey ? UUID.fromString(ref.trim()) : Long.valueOf(ref.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Item item(ResultSet rs) throws SQLException {
        var k = rs.getObject(1);
        var ref = k == null ? "" : uuidKey ? k.toString().toLowerCase(java.util.Locale.ROOT) : k.toString();
        return new Item(ref, rs.getString(2), rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class), rs.getObject(5, BigDecimal.class),
                rs.getString(6), rs.getInt(7) == 1);
    }

    private static String like(String s) {
        return s.replace("[", "[[]").replace("%", "[%]").replace("_", "[_]");
    }

    /** The children's labels, for tests. */
    public List<String> childLabels() {
        return new ArrayList<>(children.keySet());
    }
}
