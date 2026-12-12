package ph.gov.pcso.fas.procurement.internal;

import java.util.ArrayList;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget.Field;

/** The procurement documents that user-defined validation rules may test (TOR 1.11, 1.12): purchase requests and orders. */
@Configuration
class ProcValidationTargets {

    static final String REQUEST = "PURCHASE_REQUEST";
    static final String ORDER = "PURCHASE_ORDER";

    @Bean
    ValidationTarget purchaseRequestValidationTarget() {
        return ValidationTarget.of(REQUEST, "Purchase requests", "when the purchase request is submitted",
                Field.text("fund", "Fund"), Field.text("officeCode", "Requesting office code"), Field.text("category", "Category"),
                Field.text("purpose", "Purpose"), Field.date("prDate", "Request date"), Field.date("requiredBy", "Date needed"),
                Field.amount("total", "Estimated total"), Field.text("chargedOfficeCode", "Charged office code").onLines(),
                Field.text("accountCode", "Account code").onLines(), Field.text("itemCode", "Item code").onLines(),
                Field.text("description", "Item description").onLines(), Field.text("unit", "Unit of measure").onLines(),
                Field.amount("quantity", "Quantity").onLines(), Field.amount("unitCost", "Estimated unit cost").onLines(),
                Field.amount("amount", "Line amount").onLines());
    }

    @Bean
    ValidationTarget purchaseOrderValidationTarget() {
        return ValidationTarget.of(ORDER, "Purchase orders", "when the purchase order is submitted",
                Field.text("supplierCode", "Supplier code"), Field.text("supplierName", "Supplier name"), Field.text("fund", "Fund"),
                Field.text("officeCode", "Procuring office code"), Field.date("poDate", "Order date"), Field.date("expectedDelivery", "Expected delivery"),
                Field.text("deliveryPlace", "Place of delivery"), Field.text("paymentTerms", "Payment terms"), Field.amount("total", "Total amount"),
                Field.text("description", "Item description").onLines(), Field.text("unit", "Unit of measure").onLines(),
                Field.amount("quantity", "Quantity").onLines(), Field.amount("unitPrice", "Unit price").onLines(),
                Field.amount("amount", "Line amount").onLines());
    }

    static DataValidation.Subject request(PurchaseRequest pr, OrgDirectory org) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : pr.getLines()) {
            lines.add(DataValidation.values("chargedOfficeCode", org.unit(l.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null),
                    "accountCode", l.getAccountCode(), "itemCode", l.getItemCode(), "description", l.getDescription(), "unit", l.getUnit(),
                    "quantity", l.getQuantity(), "unitCost", l.getUnitCost(), "amount", l.getAmount()));
        }
        return new DataValidation.Subject(DataValidation.values("fund", pr.getFundCode(), "officeCode", org.unit(pr.getOrgUnitId())
                .map(OrgDirectory.UnitRef::code).orElse(null), "category", pr.getCategory(), "purpose", pr.getPurpose(), "prDate", pr.getPrDate(),
                "requiredBy", pr.getRequiredBy(), "total", pr.total()), lines);
    }

    static DataValidation.Subject order(PurchaseOrder po, SupplierDirectory.SupplierRef supplier, OrgDirectory org) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : po.getLines()) {
            lines.add(DataValidation.values("description", l.getDescription(), "unit", l.getUnit(), "quantity", l.getQuantity(), "unitPrice",
                    l.getUnitPrice(), "amount", l.getAmount()));
        }
        return new DataValidation.Subject(DataValidation.values("supplierCode", supplier.code(), "supplierName", supplier.name(), "fund",
                po.getFundCode(), "officeCode", org.unit(po.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), "poDate", po.getPoDate(),
                "expectedDelivery", po.getExpectedDelivery(), "deliveryPlace", po.getDeliveryPlace(), "paymentTerms", po.getPaymentTerms(),
                "total", po.getTotalAmount()), lines);
    }
}
