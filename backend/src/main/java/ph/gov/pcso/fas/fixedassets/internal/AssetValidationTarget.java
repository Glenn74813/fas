package ph.gov.pcso.fas.fixedassets.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** The fields of a property record that user-defined validation rules may test (TOR 1.11, 1.12). */
@Component
class AssetValidationTarget implements ValidationTarget {

    static final String CODE = "FIXED_ASSET";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Property, plant and equipment records";
    }

    @Override
    public String appliedWhen() {
        return "when property is registered (from an inspection report or as opening, donated, transferred-in or built property) and when its details change";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("classCode", "Class code"),
                Field.text("description", "Description"),
                Field.text("model", "Model"),
                Field.text("serialNo", "Serial number"),
                Field.text("unit", "Unit of measure"),
                Field.text("location", "Location"),
                Field.amount("cost", "Acquisition cost"),
                Field.date("acquisitionDate", "Acquisition date"),
                Field.text("fund", "Fund"),
                Field.text("officeCode", "Accountable office code"),
                Field.text("source", "How acquired (IAR, OPENING, DONATION, TRANSFER_IN, CONSTRUCTION)"),
                Field.text("reference", "Invoice or reference number"),
                Field.date("warrantyUntil", "Warranty until"),
                Field.text("insurancePolicyNo", "Insurance policy number"));
    }

    static DataValidation.Subject subject(Asset a, String classCode, String officeCode) {
        return DataValidation.Subject.of(DataValidation.values("classCode", classCode, "description", a.getDescription(), "model", a.getModel(),
                "serialNo", a.getSerialNo(), "unit", a.getUnit(), "location", a.getLocation(), "cost", a.getAcquisitionCost(), "acquisitionDate",
                a.getAcquisitionDate(), "fund", a.getFundCode(), "officeCode", officeCode, "source", a.getSource() == null ? null : a.getSource().name(),
                "reference", a.getInvoiceNo(), "warrantyUntil", a.getWarrantyUntil(), "insurancePolicyNo", a.getInsurancePolicyNo()));
    }
}
