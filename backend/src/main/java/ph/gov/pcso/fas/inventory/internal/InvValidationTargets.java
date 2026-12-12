package ph.gov.pcso.fas.inventory.internal;

import java.util.ArrayList;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget.Field;

/**
 * The inventory documents that user-defined validation rules may test (TOR 1.11, 1.12): inspection and acceptance
 * reports (receiving) and requisition and issue slips.
 */
@Configuration
class InvValidationTargets {

    static final String RECEIVING = "RECEIVING_REPORT";
    static final String ISSUE = "INVENTORY_ISSUE";

    @Bean
    ValidationTarget receivingReportValidationTarget() {
        return ValidationTarget.of(RECEIVING, "Inspection and acceptance reports (receiving)", "when the report is submitted",
                Field.text("poNo", "Purchase order number"), Field.text("fund", "Fund"), Field.text("warehouseCode", "Warehouse code"),
                Field.date("deliveryDate", "Delivery date"), Field.text("drNo", "Delivery receipt number"), Field.text("siNo", "Sales invoice number"),
                Field.text("inspectionRemarks", "Inspection remarks"), Field.amount("acceptedAmount", "Amount accepted"),
                Field.text("description", "Item description").onLines(), Field.text("unit", "Unit of measure").onLines(),
                Field.amount("qtyDelivered", "Quantity delivered").onLines(), Field.amount("qtyAccepted", "Quantity accepted").onLines(),
                Field.amount("unitCost", "Unit cost").onLines(), Field.text("batchNo", "Batch number").onLines(),
                Field.date("expiryDate", "Expiry date").onLines());
    }

    @Bean
    ValidationTarget inventoryIssueValidationTarget() {
        return ValidationTarget.of(ISSUE, "Requisition and issue slips", "when the requisition is submitted",
                Field.text("officeCode", "Requesting office code"), Field.text("warehouseCode", "Warehouse code"), Field.text("fund", "Fund"),
                Field.text("purpose", "Purpose"), Field.date("risDate", "Requisition date"),
                Field.text("itemCode", "Item code").onLines(), Field.text("itemName", "Item name").onLines(),
                Field.amount("qtyRequested", "Quantity requested").onLines());
    }

    static DataValidation.Subject receiving(Iar iar, String warehouseCode) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : iar.getLines()) {
            lines.add(DataValidation.values("description", l.getDescription(), "unit", l.getUnit(), "qtyDelivered", l.getQtyDelivered(),
                    "qtyAccepted", l.getQtyAccepted(), "unitCost", l.getUnitCost(), "batchNo", l.getBatchNo(), "expiryDate", l.getExpiryDate()));
        }
        return new DataValidation.Subject(DataValidation.values("poNo", iar.getPoNo(), "fund", iar.getFundCode(), "warehouseCode", warehouseCode,
                "deliveryDate", iar.getDeliveryDate(), "drNo", iar.getDrNo(), "siNo", iar.getSiNo(), "inspectionRemarks", iar.getInspectionRemarks(),
                "acceptedAmount", iar.acceptedAmount()), lines);
    }

    static DataValidation.Subject issue(Ris ris, String officeCode, String warehouseCode, ItemRepository items) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : ris.getLines()) {
            var item = items.findById(l.getItemId());
            lines.add(DataValidation.values("itemCode", item.map(Item::getItemCode).orElse(null), "itemName", item.map(Item::getName).orElse(null),
                    "qtyRequested", l.getQtyRequested()));
        }
        return new DataValidation.Subject(DataValidation.values("officeCode", officeCode, "warehouseCode", warehouseCode, "fund", ris.getFundCode(),
                "purpose", ris.getPurpose(), "risDate", ris.getRisDate()), lines);
    }
}
