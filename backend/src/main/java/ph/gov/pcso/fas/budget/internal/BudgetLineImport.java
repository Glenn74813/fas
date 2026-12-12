package ph.gov.pcso.fas.budget.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.ImportType;

/**
 * The approved budget (original appropriations/allotments, TOR 21.1) loaded per fiscal year, fund, org unit and
 * account. Approval of the upload is approval of the budget; later changes go through amendments.
 */
@Component
class BudgetLineImport implements ImportType {

    private ph.gov.pcso.fas.accounting.ChartApi chartNames;
    private ph.gov.pcso.fas.organization.OrgDirectory orgNames;

    @org.springframework.beans.factory.annotation.Autowired
    void setNameSources(ph.gov.pcso.fas.accounting.ChartApi chartNames, ph.gov.pcso.fas.organization.OrgDirectory orgNames) {
        this.chartNames = chartNames;
        this.orgNames = orgNames;
    }

    /** The names beside the codes in the preview (TOR 2.1.10). */
    @Override
    public List<Map<String, String>> describe(List<Map<String, String>> rows) {
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Manila"));
        var accounts = new java.util.HashMap<String, String>();
        var offices = new java.util.HashMap<String, String>();
        return ImportType.describeColumns(rows, Map.of("account_code", v -> accounts.computeIfAbsent(v.toUpperCase(java.util.Locale.ROOT), c -> chartNames.account(c, today).map(ph.gov.pcso.fas.accounting.ChartApi.AccountRef::name).orElse("")),
                "org_unit_code", v -> offices.computeIfAbsent(v, c -> orgNames.unitByCodeOn(c, today).map(ph.gov.pcso.fas.organization.OrgDirectory.UnitRef::name).orElse(""))));
    }

    private final BudgetService budget;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    BudgetLineImport(BudgetService budget, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.budget = budget;
        this.jdbc = jdbc;
    }

    /** What the upload wrote, read back after commit (TOR 1.19). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM bud.budget_ledger_entry WHERE source_type = 'IMPORT_JOB' AND source_ref = :j AND entry_type = 'ORIGINAL'").param("j", jobId).query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public String code() {
        return "BUDGET_LINES";
    }

    @Override
    public String name() {
        return "Approved budget";
    }

    @Override
    public String requiredPermission() {
        return BudgetService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("year", true, ColumnType.INTEGER, 4, "Fiscal year"),
                new Column("fund_code", true, ColumnType.CODE, 30, "Fund, e.g. OPERATING"),
                new Column("org_unit_code", true, ColumnType.CODE, 30, "Org unit (responsibility center)"),
                new Column("account_code", true, ColumnType.TEXT, 50, "Account, active (a summary account covers its detail accounts)"),
                new Column("amount", true, ColumnType.DECIMAL, 20, "Approved amount (PHP)"));
    }

    private BudgetService.Key key(Map<String, String> row, List<String> errors) {
        return budget.key(Integer.parseInt(row.get("year")), row.get("fund_code"), null, row.get("org_unit_code"),
                row.get("account_code"), errors);
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        key(row, errors);
        var amount = new BigDecimal(row.get("amount"));
        if (amount.signum() < 0) {
            errors.add("amount cannot be negative");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            errors.add("amount has more than 2 decimal places");
        }
        errors.addAll(budget.userRules(Integer.parseInt(row.get("year")), "EXPENSE", "UPLOAD", row.get("fund_code"), null, row.get("org_unit_code"),
                row.get("account_code"), amount));
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("year") + "|" + row.get("fund_code") + "|" + row.get("org_unit_code") + "|"
                + row.get("account_code").trim().toUpperCase();
    }

    @Override
    public boolean alreadyCommitted(String key) {
        var p = key.split("\\|", -1);
        var errors = new ArrayList<String>();
        var k = budget.key(Integer.parseInt(p[0]), p[1], null, p[2], p[3], errors);
        return k != null && budget.lineExists(k);
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("amount");
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var row : rows) {
            var errors = new ArrayList<String>();
            var k = key(row, errors);
            if (k == null) {
                throw new IllegalStateException("Row no longer valid: " + errors);
            }
            budget.createOriginal(k, new BigDecimal(row.get("amount")), ctx.jobId());
        }
    }
}
