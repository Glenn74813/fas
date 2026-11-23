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

    private final BudgetService budget;

    BudgetLineImport(BudgetService budget) {
        this.budget = budget;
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
                new Column("account_code", true, ColumnType.TEXT, 50, "Account (a summary account covers its detail accounts)"),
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
