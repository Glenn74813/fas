package ph.gov.pcso.fas.inventory.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/** One line of a stock card: a receipt, issue, transfer, adjustment, return or revaluation of an item, for the ad hoc report builder and COA's computer-assisted audit (data extraction). */
@Component
class MovementDataset implements AdHocDataset {

    @Override
    public String code() {
        return "STOCK_MOVEMENTS";
    }

    @Override
    public String name() {
        return "Inventory: stock movements";
    }

    @Override
    public String description() {
        return "One line of a stock card: a receipt, issue, transfer, adjustment, return or revaluation of an item.";
    }

    @Override
    public String readPermission() {
        return "inv:read";
    }

    @Override
    public String from() {
        return """
                inv.stock_movement m
                JOIN inv.item i ON i.id = m.item_id
                JOIN inv.warehouse w ON w.id = m.warehouse_id
                LEFT JOIN org.v_unit u ON u.id = COALESCE(m.org_unit_id, w.org_unit_id)""";
    }

    @Override
    public String where() {
        return "1 = 1";
    }

    @Override
    public String periodField() {
        return "movementDate";
    }

    @Override
    public List<Field> fields() {
        // a movement is reported under the requesting office of an issue, else the office that keeps the warehouse (TOR 1.2)
        var out = new java.util.ArrayList<Field>(List.of(
                Field.date("movementDate", "Date", "m.movement_date"),
                Field.choice("type", "Movement", "m.movement_type", List.of("RECEIPT", "ISSUE", "TRANSFER", "ADJUST", "RETURN", "REVALUE")),
                Field.text("docType", "Document type", "m.doc_type"),
                Field.text("docNo", "Document number", "m.doc_no"),
                Field.text("itemCode", "Item code", "i.item_code"),
                Field.text("itemName", "Item", "i.name"),
                Field.text("warehouse", "Warehouse", "w.code"),
                Field.text("fund", "Fund", "m.fund_code"),
                Field.amount("quantity", "Quantity", "m.quantity"),
                Field.amount("unitCost", "Unit cost", "m.unit_cost"),
                Field.amount("totalCost", "Total cost", "m.total_cost"),
                Field.amount("balanceQty", "Balance quantity", "m.balance_qty"),
                Field.amount("balanceCost", "Balance cost", "m.balance_cost"),
                Field.text("createdAt", "Recorded at (Manila time)", "CONVERT(NVARCHAR(19), DATEADD(HOUR, 8, m.created_at), 120)"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("officeName", "Office", "u.name")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("movementDate", "type", "docNo", "itemCode", "warehouse", "quantity", "totalCost");
    }
}
