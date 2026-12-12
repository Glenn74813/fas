package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Ad hoc reports (MP-5.6-21; TOR 6.2, 6.11, 13.8(5), 25.1.15(3)): a user picks one module's records (posted journal
 * lines, disbursement vouchers, receivables …), the fields to show or summarise, filters, grouping and sort, and runs
 * it for a period. A report needs {@code rpt:adhoc:run} and the records' own read permission. Definitions can be saved,
 * changed by their owner (each save is kept as a version) and shared; a shared report shows only to users who may read
 * its records. Exports are recorded in the audit trail.
 */
@Service
class AdHocReportService {

    static final String RUN = "rpt:adhoc:run";
    static final String SHARE = "rpt:adhoc:share";
    static final int ROW_LIMIT = 5_000;
    static final int EXPORT_LIMIT = 50_000;
    /** PCSO may raise the export limit, e.g. for COA's computer-assisted audit, up to {@value #EXPORT_MAX} rows. */
    static final String EXPORT_LIMIT_KEY = "rpt.export-row-limit";
    static final int EXPORT_MAX = 1_000_000;

    private final List<AdHocDataset> datasets;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;

    private final ph.gov.pcso.fas.systemconfiguration.ConfigLookup config;

    AdHocReportService(List<AdHocDataset> datasets, JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit, ObjectMapper json, ph.gov.pcso.fas.systemconfiguration.ConfigLookup config) {
        this.config = config;
        this.datasets = datasets.stream().sorted(Comparator.comparing(AdHocDataset::name)).toList();
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
    }

    // --- datasets ---

    record FieldView(String key, String label, String kind, List<String> choices, List<String> operators) {
    }

    record DatasetView(String code, String name, String description, String periodField, List<FieldView> fields, List<String> defaultFields) {
    }

    /** The records this user may report on, with their fields and the filters each field takes. */
    public List<DatasetView> datasets() {
        access.require(RUN);
        return datasets.stream().filter(this::readable).map(d -> new DatasetView(d.code(), d.name(), d.description(), d.periodField(),
                d.fields().stream().map(f -> new FieldView(f.key(), f.label(), f.kind().name(), f.choices(),
                        AdHocQuery.OPERATORS.get(f.kind()).stream().sorted().toList())).toList(), d.defaultFields())).toList();
    }

    // --- running ---

    record RunRequest(AdHocQuery.Definition definition, LocalDate from, LocalDate to) {
    }

    record Result(String dataset, String datasetName, LocalDate from, LocalDate to, List<AdHocQuery.Header> columns, List<List<Object>> rows,
            List<Object> totals, boolean grouped, boolean truncated, int limit) {
    }

    @Transactional(readOnly = true)
    public Result run(RunRequest in) {
        return execute(in, ROW_LIMIT);
    }

    record Csv(String fileName, String content, boolean truncated) {
    }

    /** The report as CSV (UTF-8 with a byte-order mark, so spreadsheets read the peso sign and accents). */
    @Transactional
    public Csv export(RunRequest in) {
        var limit = config.effective(EXPORT_LIMIT_KEY, clock.today()).map(v -> Math.min(EXPORT_MAX, Math.max(1, Integer.parseInt(v.value().trim()))))
                .orElse(EXPORT_LIMIT);
        var r = execute(in, limit);
        var out = new StringBuilder("﻿");
        out.append(String.join(",", r.columns().stream().map(h -> cell(h.label(), true)).toList())).append("\r\n");
        for (var row : r.rows()) {
            line(out, row, r.columns());
        }
        if (r.totals() != null) {
            var totals = new ArrayList<>(r.totals());
            if (!totals.isEmpty() && totals.get(0) == null) {
                totals.set(0, "Total");
            }
            line(out, totals, r.columns());
        }
        if (r.truncated()) {
            // say so in the file itself: a reader of the spreadsheet must not take part of the records for all of them
            out.append(cell("Only the first " + String.format("%,d", limit) + " rows are included; narrow the filters to export the rest", true))
                    .append("\r\n");
        }
        audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_REPORT_EXPORTED").object("AdHocDataset", r.dataset())
                .transactionRef(r.from() + " to " + r.to()).after(java.util.Map.of("rows", r.rows().size(), "truncated", r.truncated())).build());
        return new Csv("adhoc-" + r.dataset().toLowerCase(Locale.ROOT).replace('_', '-') + "-" + r.from() + "-to-" + r.to() + ".csv", out.toString(), r.truncated());
    }

    /**
     * The report as an Excel workbook (TOR 7.8; increment 82): amounts and counts as numbers, dates as dates and text
     * (codes) as text, with the same row limit, truncation note and audit record as the CSV.
     */
    @Transactional
    public TableExport.File exportXlsx(RunRequest in) {
        var limit = config.effective(EXPORT_LIMIT_KEY, clock.today()).map(v -> Math.min(EXPORT_MAX, Math.max(1, Integer.parseInt(v.value().trim()))))
                .orElse(EXPORT_LIMIT);
        var r = execute(in, limit);
        var columns = r.columns().stream().map(h -> new TableExport.Column(h.label(), h.kind())).toList();
        var rows = new ArrayList<List<Object>>(r.rows());
        if (r.totals() != null) {
            var totals = new ArrayList<>(r.totals());
            if (!totals.isEmpty() && totals.get(0) == null) {
                totals.set(0, "Total");
            }
            rows.add(totals);
        }
        var heading = new ArrayList<String>(List.of(r.datasetName(), r.from() + " to " + r.to()));
        if (r.truncated()) {
            heading.add("Only the first " + String.format("%,d", limit) + " rows are included; narrow the filters to export the rest");
        }
        var bytes = TableExport.xlsx(heading, List.of(new TableExport.Sheet(r.datasetName(), columns, rows)));
        audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_REPORT_EXPORTED").object("AdHocDataset", r.dataset())
                .transactionRef(r.from() + " to " + r.to()).after(java.util.Map.of("rows", r.rows().size(), "truncated", r.truncated(), "format", "xlsx")).build());
        return new TableExport.File("adhoc-" + r.dataset().toLowerCase(Locale.ROOT).replace('_', '-') + "-" + r.from() + "-to-" + r.to() + ".xlsx",
                TableExport.XLSX, bytes);
    }

    private Result execute(RunRequest in, int limit) {
        access.require(RUN);
        if (in == null || in.definition() == null) {
            throw new Errors.RuleViolation("ADHOC_DEFINITION", "Give the report to run");
        }
        var ds = dataset(in.definition().dataset());
        var q = AdHocQuery.compile(ds, in.definition(), in.from(), in.to(), limit + 1);
        var headers = q.headers();
        var rows = jdbc.sql(q.sql()).params(q.params()).query((rs, n) -> {
            var row = new ArrayList<Object>(headers.size());
            for (int i = 0; i < headers.size(); i++) {
                row.add(value(rs.getObject(i + 1), headers.get(i).kind()));
            }
            return (List<Object>) row;
        }).list();
        var truncated = rows.size() > limit;
        if (truncated) {
            rows = rows.subList(0, limit);
        }
        List<Object> totals = null;
        if (q.totalsSql() != null) {
            totals = jdbc.sql(q.totalsSql()).params(q.params()).query((rs, n) -> {
                var t = new ArrayList<Object>(headers.size());
                for (int i = 0; i < headers.size(); i++) {
                    t.add(headers.get(i).total() ? value(rs.getObject(i + 1), headers.get(i).kind()) : null);
                }
                return (List<Object>) t;
            }).single();
        }
        return new Result(ds.code(), ds.name(), in.from(), in.to(), headers, rows, totals, q.grouped(), truncated, limit);
    }

    private static Object value(Object v, String kind) {
        if (v == null) {
            return null;
        }
        return switch (kind) {
            case "AMOUNT" -> (v instanceof BigDecimal b ? b : new BigDecimal(v.toString())).setScale(2, RoundingMode.HALF_UP);
            case "COUNT" -> ((Number) v).longValue();
            case "DATE" -> v instanceof java.sql.Date d ? d.toLocalDate() : v instanceof java.sql.Timestamp t ? t.toLocalDateTime().toLocalDate() : v;
            default -> v.toString().strip();
        };
    }

    private static void line(StringBuilder out, List<Object> row, List<AdHocQuery.Header> headers) {
        var cells = new ArrayList<String>(row.size());
        for (int i = 0; i < row.size(); i++) {
            var v = row.get(i);
            cells.add(v == null ? "" : v instanceof BigDecimal b ? b.toPlainString() : cell(v.toString(), "TEXT".equals(headers.get(i).kind())));
        }
        out.append(String.join(",", cells)).append("\r\n");
    }

    /** A quoted CSV cell. Text that a spreadsheet would read as a formula is prefixed with an apostrophe. */
    static String cell(String v, boolean text) {
        var s = v;
        if (text && !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private AdHocDataset dataset(String code) {
        var ds = datasets.stream().filter(d -> d.code().equalsIgnoreCase(code == null ? "" : code.trim())).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Report records " + code));
        access.require(ds.readPermission());
        return ds;
    }

    private boolean readable(AdHocDataset d) {
        return access.can(d.readPermission(), AccessGuard.Scope.ANY);
    }

    // --- saved reports ---

    record SaveRequest(String name, boolean shared, AdHocQuery.Definition definition) {
    }

    record SavedView(UUID id, String name, String dataset, String datasetName, String owner, boolean mine, boolean shared, int versionNo,
            LocalDateTime updatedAt, AdHocQuery.Definition definition) {
    }

    record VersionView(int versionNo, String name, String savedBy, LocalDateTime savedAt, AdHocQuery.Definition definition) {
    }

    /** The user's own reports and those shared by others, for the records the user may read. */
    @Transactional(readOnly = true)
    public List<SavedView> saved() {
        access.require(RUN);
        var me = currentUser.requireId();
        var readable = datasets.stream().filter(this::readable).map(AdHocDataset::code).toList();
        if (readable.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT public_id, name, dataset_code, owner_id, shared, version_no, updated_at, definition_json
                FROM rpt.adhoc_report
                WHERE archived = 0 AND (owner_id = :me OR shared = 1) AND dataset_code IN (:codes)
                ORDER BY name
                """).param("me", me).param("codes", readable).query((rs, n) -> new SavedView(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), datasetName(rs.getString(3)), userName(rs.getLong(4)), rs.getLong(4) == me, rs.getBoolean(5), rs.getInt(6),
                rs.getObject(7, LocalDateTime.class), definition(rs.getString(8)))).list();
    }

    @Transactional
    public SavedView create(SaveRequest in) {
        var name = check(in);
        var me = currentUser.requireId();
        var id = UUID.randomUUID();
        var now = utc(clock.now());
        var body = write(in.definition());
        unique(me, name, null);
        jdbc.sql("""
                INSERT INTO rpt.adhoc_report (public_id, name, dataset_code, definition_json, owner_id, shared, version_no, archived, created_at,
                                              updated_at, row_version)
                VALUES (:id, :name, :ds, :body, :me, :shared, 1, 0, :now, :now, 0)
                """).param("id", id).param("name", name).param("ds", canonical(in.definition().dataset())).param("body", body).param("me", me)
                .param("shared", in.shared()).param("now", now).update();
        version(id, 1, name, body, me, now);
        audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_REPORT_SAVED").object("AdHocReport", id).transactionRef(name + " v1").build());
        return find(id);
    }

    @Transactional
    public SavedView update(UUID id, SaveRequest in) {
        var name = check(in);
        var me = currentUser.requireId();
        var row = owned(id, me);
        if (!row.dataset().equals(canonical(in.definition().dataset()))) {
            throw new Errors.RuleViolation("ADHOC_DATASET_FIXED", "A saved report keeps its records; save it as a new report instead");
        }
        unique(me, name, id);
        var next = row.versionNo() + 1;
        var now = utc(clock.now());
        var body = write(in.definition());
        jdbc.sql("""
                UPDATE rpt.adhoc_report SET name = :name, definition_json = :body, shared = :shared, version_no = :next, updated_at = :now,
                       row_version = row_version + 1
                WHERE public_id = :id
                """).param("name", name).param("body", body).param("shared", in.shared()).param("next", next).param("now", now).param("id", id).update();
        version(id, next, name, body, me, now);
        audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_REPORT_SAVED").object("AdHocReport", id).transactionRef(name + " v" + next).build());
        return find(id);
    }

    /** Removes a report from the lists; its versions stay on record. */
    @Transactional
    public void archive(UUID id) {
        access.require(RUN);
        owned(id, currentUser.requireId());
        jdbc.sql("UPDATE rpt.adhoc_report SET archived = 1, row_version = row_version + 1 WHERE public_id = :id").param("id", id).update();
        audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_REPORT_ARCHIVED").object("AdHocReport", id).build());
    }

    @Transactional(readOnly = true)
    public List<VersionView> versions(UUID id) {
        var r = find(id);
        return jdbc.sql("""
                SELECT v.version_no, v.name, v.saved_by, v.saved_at, v.definition_json
                FROM rpt.adhoc_report_version v JOIN rpt.adhoc_report r ON r.id = v.report_id
                WHERE r.public_id = :id ORDER BY v.version_no DESC
                """).param("id", r.id()).query((rs, n) -> new VersionView(rs.getInt(1), rs.getString(2), userName(rs.getLong(3)),
                rs.getObject(4, LocalDateTime.class), definition(rs.getString(5)))).list();
    }

    private SavedView find(UUID id) {
        return saved().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow(() -> new Errors.NotFound("Report " + id));
    }

    private SavedView owned(UUID id, long me) {
        var r = find(id);
        if (!r.mine()) {
            throw new Errors.Forbidden("owner of report " + r.name());
        }
        return r;
    }

    private String check(SaveRequest in) {
        access.require(RUN);
        if (in == null || in.definition() == null) {
            throw new Errors.RuleViolation("ADHOC_DEFINITION", "Give the report to save");
        }
        var name = in.name() == null ? "" : in.name().strip();
        if (name.isEmpty() || name.length() > 200) {
            throw new Errors.RuleViolation("ADHOC_NAME", "Name the report (up to 200 characters)");
        }
        if (in.shared()) {
            access.require(SHARE);
        }
        // compiling checks every field, filter and sort against the records' description
        var today = LocalDate.ofInstant(clock.now(), java.time.ZoneId.of("Asia/Manila"));
        AdHocQuery.compile(dataset(in.definition().dataset()), in.definition(), today, today, 1);
        return name;
    }

    private void unique(long me, String name, UUID except) {
        var clash = jdbc.sql("SELECT COUNT(*) FROM rpt.adhoc_report WHERE owner_id = :me AND name = :name AND archived = 0 AND (:id IS NULL OR public_id <> :id)")
                .param("me", me).param("name", name).param("id", new SqlParameterValue(Types.NVARCHAR, except == null ? null : except.toString())).query(Long.class).single();
        if (clash > 0) {
            throw new Errors.Conflict("ADHOC_NAME_TAKEN", "You already have a report named " + name);
        }
    }

    private void version(UUID id, int no, String name, String body, long by, LocalDateTime at) {
        jdbc.sql("""
                INSERT INTO rpt.adhoc_report_version (report_id, version_no, name, definition_json, saved_by, saved_at)
                SELECT id, :no, :name, :body, :by, :at FROM rpt.adhoc_report WHERE public_id = :id
                """).param("no", no).param("name", name).param("body", body).param("by", by).param("at", at).param("id", id).update();
    }

    private String canonical(String code) {
        return datasets.stream().map(AdHocDataset::code).filter(c -> c.equalsIgnoreCase(code == null ? "" : code.trim())).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Report records " + code));
    }

    private String datasetName(String code) {
        return datasets.stream().filter(d -> d.code().equals(code)).map(AdHocDataset::name).findFirst().orElse(code);
    }

    private String userName(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("#" + id);
    }

    private String write(AdHocQuery.Definition d) {
        try {
            return json.writeValueAsString(new AdHocQuery.Definition(canonical(d.dataset()), d.columns(), d.filters() == null ? List.of() : d.filters(),
                    d.sort() == null ? List.of() : d.sort()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private AdHocQuery.Definition definition(String body) {
        try {
            return json.readValue(body, AdHocQuery.Definition.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
