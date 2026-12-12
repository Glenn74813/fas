package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;

/**
 * Upload of allocation statistic figures (TOR 1.15, 2.1.15): the figure of each office for a month (headcount, floor
 * area, number of transactions …) from a CSV or Excel file, through the standard pipeline: column and reference checks,
 * duplicates within the file and against approved figures, preview, then approval by someone other than the uploader
 * ({@code IMPORT_ALLOC_STATISTICS}, step permission {@code acct:alloc:approve}). On that approval the figures take effect;
 * a row for an office and month that already has a different approved figure is its correction and supersedes it.
 */
@Component
class AllocationStatisticImport implements ImportType {

    private final AllocationStatistics statistics;
    private final OrgDirectory org;
    private final JdbcClient jdbc;

    AllocationStatisticImport(AllocationStatistics statistics, OrgDirectory org, JdbcClient jdbc) {
        this.statistics = statistics;
        this.org = org;
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "ALLOC_STATISTICS";
    }

    @Override
    public String name() {
        return "Allocation statistics (figures per office and month)";
    }

    @Override
    public String requiredPermission() {
        return CostAllocationService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("statistic", true, ColumnType.CODE, 30, "Code of an approved allocation statistic, e.g. HEADCOUNT"),
                new Column("office", true, ColumnType.CODE, 30, "Code of the office the figure is for"),
                new Column("month", true, ColumnType.DATE, 10, "Any date in the month the figure is for (yyyy-mm-dd)"),
                new Column("value", true, ColumnType.DECIMAL, 20, "The figure: zero or more, up to 4 decimal places"),
                new Column("note", false, ColumnType.TEXT, 200, "Where the figure comes from, e.g. the HR plantilla report"));
    }

    private static LocalDate month(Map<String, String> row) {
        return LocalDate.parse(row.get("month")).withDayOfMonth(1);
    }

    private static String code(Map<String, String> row, String column) {
        return row.get(column).trim().toUpperCase(Locale.ROOT);
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        var month = month(row);
        var stat = statistics.approvedByCode(row.get("statistic"));
        if (stat.isEmpty()) {
            errors.add("Statistic " + code(row, "statistic") + " is not an approved allocation statistic");
        }
        var unit = org.unitByCodeOn(code(row, "office"), month.plusMonths(1).minusDays(1));
        if (unit.isEmpty()) {
            errors.add("Office " + code(row, "office") + " does not exist in that month");
        }
        try {
            AllocationStatistics.checkValue(new BigDecimal(row.get("value")), "The figure");
        } catch (DomainException e) {
            errors.add(e.getMessage());
        }
        if (errors.isEmpty() && statistics.pendingFor(stat.get().id(), month)) {
            errors.add("Figures of " + stat.get().code() + " for " + month.getYear() + "-" + String.format("%02d", month.getMonthValue())
                    + " are already waiting for approval; decide those first");
        }
        return errors;
    }

    @Override
    public List<String> validateFile(List<Map<String, String>> rows) {
        var seen = new HashSet<String>();
        var errors = new ArrayList<String>();
        for (var r : rows) {
            if (!seen.add(code(r, "statistic") + "#" + code(r, "office") + "#" + month(r))) {
                errors.add("Two figures of " + code(r, "statistic") + " for " + code(r, "office") + " in the month of " + month(r));
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return code(row, "statistic") + "#" + code(row, "office") + "#" + month(row) + "#" + new BigDecimal(row.get("value")).stripTrailingZeros().toPlainString();
    }

    /** The same figure is already approved for that statistic, office and month. */
    @Override
    public boolean alreadyCommitted(String key) {
        var p = key.split("#");
        var stat = statistics.approvedByCode(p[0]);
        var month = LocalDate.parse(p[2]);
        var unit = org.unitByCodeOn(p[1], month.plusMonths(1).minusDays(1));
        return stat.isPresent() && unit.isPresent() && statistics.approvedFigure(stat.get().id(), unit.get().id(), month)
                .filter(v -> v.compareTo(new BigDecimal(p[3])) == 0).isPresent();
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("value");
    }

    /** Counts and measures, not money: the control total is optional. */
    @Override
    public boolean financial() {
        return false;
    }

    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(jdbc.sql("""
                SELECT COUNT(*), COALESCE(SUM(v.value), 0) FROM acct.allocation_stat_value v JOIN acct.allocation_stat_batch b ON b.id = v.batch_id
                WHERE b.import_job_id = :j AND v.status = 'APPROVED'""").param("j", UUID.fromString(jobId))
                .query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        // one approved set of figures per statistic and month, in file order
        var groups = new LinkedHashMap<String, Map<Long, BigDecimal>>();
        var notes = new LinkedHashMap<String, String>();
        for (var r : rows) {
            var key = code(r, "statistic") + "#" + month(r);
            var unit = org.unitByCodeOn(code(r, "office"), month(r).plusMonths(1).minusDays(1)).orElseThrow();
            groups.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(unit.id(), new BigDecimal(r.get("value")));
            var note = r.get("note");
            if (note != null && !note.isBlank()) {
                notes.putIfAbsent(key, note.trim());
            }
        }
        for (var g : groups.entrySet()) {
            var p = g.getKey().split("#");
            var stat = statistics.approvedByCode(p[0]).orElseThrow();
            statistics.importApproved(stat.id(), LocalDate.parse(p[1]), g.getValue(), notes.getOrDefault(g.getKey(), "Uploaded"), ctx.uploaderUserId(),
                    ctx.approverUserId(), ctx.jobId());
        }
    }
}
