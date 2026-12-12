package ph.gov.pcso.fas.budget.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/**
 * One movement of a budget line (the original budget, an amendment, or an amount moving into or out of a stage:
 * pre-commitment, commitment, actual, disbursed), for the ad hoc report builder and COA's computer-assisted audit (data
 * extraction): which document moved it, when, and whether it went beyond what was available.
 */
@Component
class BudgetDataset implements AdHocDataset {

    @Override
    public String code() {
        return "BUDGET_MOVEMENTS";
    }

    @Override
    public String name() {
        return "Budget: movements of budget lines";
    }

    @Override
    public String description() {
        return "One movement of a budget line: original budget, amendment, or an amount moving between pre-commitment, commitment, actual and disbursed.";
    }

    @Override
    public String readPermission() {
        return BudgetService.READ;
    }

    @Override
    public String from() {
        return """
                bud.budget_ledger_entry e
                JOIN bud.budget_line l ON l.id = e.budget_line_id
                JOIN org.v_unit u ON u.id = l.org_unit_id
                JOIN acct.v_account a ON a.id = l.account_id
                LEFT JOIN iam.v_user c ON c.id = e.created_by""";
    }

    @Override
    public String where() {
        return "1 = 1";
    }

    @Override
    public String periodField() {
        return "date";
    }

    @Override
    public List<Field> fields() {
        var out = new java.util.ArrayList<Field>(List.of(
                Field.date("date", "Date", "e.entry_date"),
                Field.text("year", "Budget year", "CAST(l.year_no AS NVARCHAR(4))"),
                Field.text("fund", "Fund", "l.fund_code"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("accountCode", "Account code", "a.code"),
                Field.text("accountName", "Account", "a.name"),
                Field.choice("entryType", "Kind of movement", "e.entry_type", List.of("ORIGINAL", "AMENDMENT", "MOVEMENT")),
                Field.choice("fromStage", "From stage", "e.from_stage", List.of("PRE_COMMITMENT", "COMMITMENT", "ACTUAL", "DISBURSED")),
                Field.choice("toStage", "To stage", "e.to_stage", List.of("PRE_COMMITMENT", "COMMITMENT", "ACTUAL", "DISBURSED")),
                Field.amount("amount", "Amount", "e.amount"),
                Field.text("sourceModule", "Module", "e.source_module"),
                Field.text("sourceType", "Document type", "e.source_type"),
                Field.text("sourceRef", "Document", "e.source_ref"),
                Field.text("event", "Event", "e.event"),
                Field.choice("exceeded", "Went beyond the available budget", "CASE WHEN e.exceeded = 1 THEN 'YES' ELSE 'NO' END", List.of("YES", "NO")),
                Field.text("acknowledgement", "Warning acknowledged with", "e.acknowledgement"),
                Field.text("recordedBy", "Recorded by", "c.display_name"),
                Field.text("recordedAt", "Recorded at (Manila time)", "CONVERT(NVARCHAR(19), DATEADD(HOUR, 8, e.created_at), 120)"),
                Field.amount("lineBudget", "Line: original budget", "l.original_amount"),
                Field.amount("lineAmendments", "Line: amendments", "l.amendments")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("date", "officeCode", "accountCode", "entryType", "toStage", "amount", "sourceRef");
    }
}
