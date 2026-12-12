package ph.gov.pcso.fas.fixedassets.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/**
 * The property register for the ad hoc report builder (TOR 22.3.4): management chooses the columns, filters and
 * grouping, views the report, downloads it as CSV, prints it, and saves and shares it. The period is the acquisition
 * date, and a report may span the whole register (up to 100 years).
 */
@Component
class PropertyDataset implements AdHocDataset {

    @Override
    public String code() {
        return "FA_ASSETS";
    }

    @Override
    public String name() {
        return "Property: the property register";
    }

    @Override
    public String description() {
        return "One registered piece of property (PPE or semi-expendable): its class, office, status, cost, depreciation and book value.";
    }

    @Override
    public String readPermission() {
        return Fa.READ;
    }

    @Override
    public String from() {
        return """
                fa.asset a
                JOIN fa.asset_class c ON c.id = a.class_id
                JOIN org.v_unit u ON u.id = a.org_unit_id""";
    }

    @Override
    public String where() {
        return "a.status NOT IN ('PENDING', 'REJECTED')";
    }

    @Override
    public String periodField() {
        return "acquisitionDate";
    }

    @Override
    public int maxYears() {
        return 100;
    }

    @Override
    public List<Field> fields() {
        var out = new java.util.ArrayList<Field>(List.of(
                Field.date("acquisitionDate", "Acquisition date", "a.acquisition_date"),
                Field.text("propertyNo", "Property number", "a.property_no"),
                Field.text("description", "Description", "a.description"),
                Field.text("serialNo", "Serial number", "a.serial_no"),
                Field.text("classCode", "Class code", "c.code"),
                Field.text("className", "Class", "c.name"),
                Field.choice("kind", "Kind", "c.kind", List.of("PPE", "SEMI_EXPENDABLE", "INTANGIBLE")),
                Field.choice("status", "Status", "a.status", List.of("IN_STORAGE", "ISSUED", "FOR_REPAIR", "UNSERVICEABLE", "LOST", "STOLEN", "DAMAGED",
                        "DESTROYED", "DISPOSED")),
                Field.text("fund", "Fund", "a.fund_code"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("officeName", "Office", "u.name"),
                Field.text("location", "Location", "a.location"),
                Field.text("itemCode", "Item code", "a.item_code"),
                Field.text("iarNo", "IAR number", "a.iar_no"),
                Field.date("warrantyUntil", "Warranty until", "a.warranty_until"),
                Field.date("insuranceTo", "Insured until", "a.insurance_to"),
                Field.amount("cost", "Acquisition cost", "a.acquisition_cost"),
                Field.amount("accumulatedDepreciation", "Accumulated depreciation", "a.accumulated_depreciation"),
                Field.amount("impairment", "Accumulated impairment", "a.accumulated_impairment"),
                Field.amount("bookValue", "Book value", "a.acquisition_cost - a.accumulated_depreciation - a.accumulated_impairment")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("propertyNo", "description", "className", "officeName", "status", "acquisitionDate", "cost", "bookValue");
    }
}
