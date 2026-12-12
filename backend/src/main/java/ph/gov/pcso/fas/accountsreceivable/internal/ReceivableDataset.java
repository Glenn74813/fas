package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/** Agents' receivables for the AR ad hoc report builder (TOR 25.1.15(3)). */
@Component
class ReceivableDataset implements AdHocDataset {

    @Override
    public String code() {
        return "AR_RECEIVABLES";
    }

    @Override
    public String name() {
        return "Accounts receivable: agents' receivables";
    }

    @Override
    public String description() {
        return "One amount an agent owes for a business day, fund and category, with what is still open.";
    }

    @Override
    public String readPermission() {
        return AgentService.READ;
    }

    @Override
    public String from() {
        return """
                ar.receivable r
                JOIN ar.agent g ON g.id = r.agent_id
                JOIN org.v_unit u ON u.id = g.branch_unit_id""";
    }

    @Override
    public String where() {
        return null;
    }

    @Override
    public String periodField() {
        return "businessDate";
    }

    @Override
    public List<Field> fields() {
        var out = new java.util.ArrayList<Field>(List.of(
                Field.date("businessDate", "Business date", "r.business_date"),
                Field.text("agentCode", "Agent code", "g.agency_code"),
                Field.text("agentName", "Agent", "g.agency_name"),
                Field.text("agentType", "Agent type", "g.agent_type"),
                Field.text("branchCode", "Branch code", "u.code"),
                Field.text("branchName", "Branch", "u.name"),
                Field.text("game", "Game", "r.game_code"),
                Field.text("fund", "Fund", "r.fund_code"),
                Field.text("category", "Category", "r.category"),
                Field.text("sourceType", "Source", "r.source_type"),
                Field.text("sourceRef", "Source reference", "r.source_ref"),
                Field.choice("status", "Status", "r.status", List.of("OPEN", "PAID", "WRITTEN_OFF")),
                Field.amount("amount", "Amount", "r.amount"),
                Field.amount("open", "Open amount", "r.open_amount"),
                Field.amount("settled", "Settled amount", "(r.amount - r.open_amount)")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("businessDate", "agentCode", "agentName", "fund", "category", "amount", "open");
    }
}
