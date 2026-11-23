package ph.gov.pcso.fas.suppliers.internal;

import java.util.HashMap;
import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** The supplier details that user-defined validation rules may test (TOR 1.12). */
@Component
class SupplierValidationTarget implements ValidationTarget {

    static final String CODE = "SUPPLIER";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Suppliers";
    }

    @Override
    public String appliedWhen() {
        return "when a new supplier or a change is requested, imported, and again at approval";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("name", "Registered name"),
                Field.text("tradeName", "Trade name"),
                Field.text("supplierType", "Supplier type"),
                Field.text("tin", "TIN"),
                Field.text("vatStatus", "VAT status"),
                Field.text("address", "Address"),
                Field.text("email", "Email"),
                Field.text("phone", "Phone"),
                Field.text("philgepsNo", "PhilGEPS number"),
                Field.text("contactPerson", "Contact person"),
                Field.amount("paymentTermsDays", "Payment terms (days)"),
                Field.text("accountGroup", "Account group"),
                Field.text("taxCategory", "Tax category"));
    }

    static DataValidation.Subject subject(SupplierService.Details d) {
        var v = new HashMap<String, Object>();
        v.put("name", d.name());
        v.put("tradeName", d.tradeName());
        v.put("supplierType", d.supplierType());
        v.put("tin", d.tin());
        v.put("vatStatus", d.vatStatus());
        v.put("address", d.address());
        v.put("email", d.email());
        v.put("phone", d.phone());
        v.put("philgepsNo", d.philgepsNo());
        v.put("contactPerson", d.contactPerson());
        v.put("paymentTermsDays", d.paymentTermsDays());
        v.put("accountGroup", d.accountGroup());
        v.put("taxCategory", d.taxCategory());
        return DataValidation.Subject.of(v);
    }
}
