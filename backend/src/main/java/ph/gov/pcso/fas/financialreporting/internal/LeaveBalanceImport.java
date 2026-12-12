package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The leave credits from the HRIS for the accrued leave liability (PAS 19; TOR 1.19): uploaded through the import
 * pipeline (validation, control totals, approval {@code IMPORT_LEAVE_BALANCES}, reconciliation) instead of a direct
 * load. A balance already on file for the same date and employee is updated, with its earlier values kept on the row.
 */
@Component
class LeaveBalanceImport implements ImportType {

    private final JdbcClient jdbc;
    private final EmployeeDirectory employees;
    private final BusinessClock clock;
    private final AuditTrail audit;

    LeaveBalanceImport(JdbcClient jdbc, EmployeeDirectory employees, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.employees = employees;
        this.clock = clock;
        this.audit = audit;
    }

    @Override
    public String code() {
        return "LEAVE_BALANCES";
    }

    @Override
    public String name() {
        return "Leave credits (HRIS) for the leave liability";
    }

    @Override
    public String requiredPermission() {
        return StatementService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("as_of", true, ColumnType.DATE, 10, "Date of the balances"),
                new Column("employee_no", true, ColumnType.CODE, 30, "Employee number"),
                new Column("vacation_days", true, ColumnType.DECIMAL, 12, "Vacation leave credits, in days"),
                new Column("sick_days", true, ColumnType.DECIMAL, 12, "Sick leave credits, in days"),
                new Column("monthly_salary", true, ColumnType.DECIMAL, 20, "Monthly salary used for the daily rate (x 0.0481927, CSC)"),
                new Column("source", true, ColumnType.TEXT, 200, "Where the balances come from, e.g. the HRIS report and its date"));
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("monthly_salary");
    }

    private Map<String, Long> activeEmployees() {
        var byNo = new HashMap<String, Long>();
        employees.active().forEach(e -> byNo.put(e.employeeNo(), e.id()));
        return byNo;
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        if (LocalDate.parse(row.get("as_of")).isAfter(ctx.today())) {
            errors.add("The balances are dated today or earlier");
        }
        if (employees.active().stream().noneMatch(e -> e.employeeNo().equals(row.get("employee_no")))) {
            errors.add("No active employee " + row.get("employee_no"));
        }
        for (var c : List.of("vacation_days", "sick_days", "monthly_salary")) {
            if (new BigDecimal(row.get(c)).signum() < 0) {
                errors.add(c.replace('_', ' ') + " is zero or more");
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("as_of") + "|" + row.get("employee_no");
    }

    /** A balance on file is updated (with its earlier values kept), never refused as already loaded. */
    @Override
    public boolean alreadyCommitted(String key) {
        return false;
    }

    @Override
    public Optional<Map<String, String>> onFile(Map<String, String> row) {
        var emp = activeEmployees().get(row.get("employee_no"));
        if (emp == null) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT vacation_days, sick_days, monthly_salary, source FROM rpt.leave_balance WHERE as_of = :d AND employee_id = :e")
                .param("d", LocalDate.parse(row.get("as_of"))).param("e", emp).query((rs, n) -> {
                    var m = new LinkedHashMap<String, String>();
                    m.put("as_of", row.get("as_of"));
                    m.put("employee_no", row.get("employee_no"));
                    m.put("vacation_days", plain(rs.getBigDecimal(1)));
                    m.put("sick_days", plain(rs.getBigDecimal(2)));
                    m.put("monthly_salary", plain(rs.getBigDecimal(3)));
                    m.put("source", rs.getString(4));
                    return (Map<String, String>) m;
                }).optional();
    }

    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(monthly_salary), 0) FROM rpt.leave_balance WHERE import_job = :j").param("j", jobId)
                .query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        var byNo = activeEmployees();
        var now = Timestamp.from(clock.now());
        for (var r : rows) {
            var emp = byNo.get(r.get("employee_no"));
            var salary = new BigDecimal(r.get("monthly_salary")).setScale(2, RoundingMode.HALF_UP);
            var rate = salary.multiply(LeaveAccrualService.CSC_FACTOR).setScale(2, RoundingMode.HALF_UP);
            var date = LocalDate.parse(r.get("as_of"));
            var updated = jdbc.sql("""
                    UPDATE rpt.leave_balance SET vacation_days = :vl, sick_days = :sl, monthly_salary = :salary, daily_rate = :rate, source = :src,
                        loaded_by = :by, loaded_at = :at, import_job = :j
                    WHERE as_of = :d AND employee_id = :e""").param("vl", new BigDecimal(r.get("vacation_days"))).param("sl", new BigDecimal(r.get("sick_days")))
                    .param("salary", salary).param("rate", rate).param("src", r.get("source")).param("by", ctx.uploaderUserId()).param("at", now)
                    .param("j", ctx.jobId()).param("d", date).param("e", emp).update();
            if (updated == 0) {
                jdbc.sql("""
                        INSERT INTO rpt.leave_balance (as_of, employee_id, vacation_days, sick_days, monthly_salary, daily_rate, source, loaded_by, loaded_at,
                            import_job)
                        VALUES (:d, :e, :vl, :sl, :salary, :rate, :src, :by, :at, :j)""").param("d", date).param("e", emp)
                        .param("vl", new BigDecimal(r.get("vacation_days"))).param("sl", new BigDecimal(r.get("sick_days"))).param("salary", salary)
                        .param("rate", rate).param("src", r.get("source")).param("by", ctx.uploaderUserId()).param("at", now).param("j", ctx.jobId()).update();
            }
        }
        audit.record(AuditEntry.of("financialreporting", "leave", "LEAVE_BALANCES_LOADED").object("ImportJob", ctx.jobId())
                .transactionRef("import:" + ctx.jobId()).after(Map.of("employees", rows.size())).build());
    }

    private static String plain(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }
}
