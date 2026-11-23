package ph.gov.pcso.fas.suppliers.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.ImportType;

/** Initial load and bulk addition of suppliers; approval of the upload is approval of each new supplier. */
@Component
class SupplierImport implements ImportType {

    private final SupplierService suppliers;
    private final SupplierRepository repository;

    SupplierImport(SupplierService suppliers, SupplierRepository repository) {
        this.suppliers = suppliers;
        this.repository = repository;
    }

    @Override
    public String code() {
        return "SUPPLIERS";
    }

    @Override
    public String name() {
        return "Suppliers";
    }

    @Override
    public String requiredPermission() {
        return SupplierService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("code", true, ColumnType.CODE, 30, "Supplier code"),
                new Column("name", true, ColumnType.TEXT, 300, "Registered name"),
                new Column("trade_name", false, ColumnType.TEXT, 300, "Trade / business name"),
                new Column("supplier_type", true, ColumnType.CODE, 20, String.join(", ", SupplierService.TYPES)),
                new Column("tin", false, ColumnType.TEXT, 20, "TIN with branch code, e.g. 123-456-789-00000 (required unless FOREIGN)"),
                new Column("vat_status", true, ColumnType.CODE, 10, "VAT, NON_VAT or EXEMPT"),
                new Column("address", true, ColumnType.TEXT, 500, "Registered address"),
                new Column("email", true, ColumnType.TEXT, 254, "Email"),
                new Column("phone", false, ColumnType.TEXT, 40, "Phone (phone or fax required)"),
                new Column("fax", false, ColumnType.TEXT, 40, "Fax"),
                new Column("contact_person", true, ColumnType.TEXT, 200, "Contact person"),
                new Column("payment_terms_days", true, ColumnType.INTEGER, 3, "Payment terms in days"),
                new Column("account_group", true, ColumnType.CODE, 10, "REGULAR or ONE_TIME"),
                new Column("tax_category", false, ColumnType.CODE, 30, "Tax category (PCSO/BIR setting used by AP)"),
                new Column("reconciliation_account", false, ColumnType.TEXT, 50, "GL control account for the supplier subledger"),
                new Column("philgeps_no", false, ColumnType.TEXT, 40, "PhilGEPS registration number"));
    }

    private static SupplierService.Details details(Map<String, String> r) {
        return SupplierService.normalize(new SupplierService.Details(r.get("name"), r.get("trade_name"), r.get("supplier_type"),
                r.get("tin"), r.get("vat_status"), r.get("address"), r.get("email"), r.get("phone"), r.get("philgeps_no"),
                r.get("contact_person"), r.get("fax"), r.get("payment_terms_days").isEmpty() ? null : Integer.valueOf(r.get("payment_terms_days")),
                r.get("account_group"), r.get("tax_category"), r.get("reconciliation_account")));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        suppliers.validate(details(row), null).forEach(v -> errors.add(v.message()));
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("code");
    }

    @Override
    public boolean alreadyCommitted(String code) {
        return repository.findByCode(code).isPresent();
    }

    @Override
    public List<String> validateFile(List<Map<String, String>> rows) {
        var seen = new java.util.HashMap<String, String>();
        var errors = new ArrayList<String>();
        for (var r : rows) {
            var tin = SupplierService.tinDigits(r.get("tin"));
            if (tin != null && seen.putIfAbsent(tin, r.get("code")) != null) {
                errors.add("Suppliers " + seen.get(tin) + " and " + r.get("code") + " have the same TIN and branch code");
            }
        }
        return errors;
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var r : rows) {
            suppliers.apply(r.get("code"), SupplierChange.Kind.CREATE, new SupplierService.Payload(details(r), null, null),
                    "Imported (upload " + ctx.jobId() + ")", ctx.approverUserId());
        }
    }
}
