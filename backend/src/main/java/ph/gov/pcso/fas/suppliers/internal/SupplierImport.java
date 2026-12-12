package ph.gov.pcso.fas.suppliers.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.ImportType;

/** Initial load and bulk addition of suppliers; approval of the upload is approval of each new supplier. */
@Component
class SupplierImport implements ImportType {

    private ph.gov.pcso.fas.accounting.ChartApi chartNames;
    private ph.gov.pcso.fas.organization.OrgDirectory orgNames;

    @org.springframework.beans.factory.annotation.Autowired
    void setNameSources(ph.gov.pcso.fas.accounting.ChartApi chartNames, ph.gov.pcso.fas.organization.OrgDirectory orgNames) {
        this.chartNames = chartNames;
        this.orgNames = orgNames;
    }

    /** The names beside the codes in the preview (TOR 2.1.10). */
    @Override
    public List<Map<String, String>> describe(List<Map<String, String>> rows) {
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Manila"));
        var accounts = new java.util.HashMap<String, String>();
        var offices = new java.util.HashMap<String, String>();
        return ImportType.describeColumns(rows, Map.of("reconciliation_account", v -> accounts.computeIfAbsent(v.toUpperCase(java.util.Locale.ROOT), c -> chartNames.account(c, today).map(ph.gov.pcso.fas.accounting.ChartApi.AccountRef::name).orElse(""))));
    }

    private final SupplierService suppliers;
    private final SupplierRepository repository;

    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    SupplierImport(SupplierService suppliers, SupplierRepository repository, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.suppliers = suppliers;
        this.repository = repository;
        this.jdbc = jdbc;
    }

    /** Suppliers created by the upload (their first status entry names it). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(new Reconciliation(jdbc.sql("SELECT COUNT(DISTINCT supplier_id) FROM sup.supplier_status_history WHERE reason = :r")
                .param("r", "Imported (upload " + jobId + ")").query(Long.class).single(), null));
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
                new Column("address", false, ColumnType.TEXT, 500, "Registered address (required by most account groups)"),
                new Column("email", false, ColumnType.TEXT, 254, "Email (required for regular suppliers)"),
                new Column("phone", false, ColumnType.TEXT, 40, "Phone (phone or fax required)"),
                new Column("fax", false, ColumnType.TEXT, 40, "Fax"),
                new Column("contact_person", false, ColumnType.TEXT, 200, "Contact person (required for regular suppliers)"),
                new Column("payment_terms_days", false, ColumnType.INTEGER, 3, "Payment terms in days (required for regular suppliers)"),
                new Column("account_group", true, ColumnType.CODE, 20, "Account group, e.g. REGULAR, ONE_TIME or CLAIMANT; it decides the mandatory fields (TOR 12.2, 12.4)"),
                new Column("tax_category", false, ColumnType.CODE, 30, "Tax category (PCSO/BIR setting used by AP)"),
                new Column("reconciliation_account", false, ColumnType.TEXT, 50, "GL control account for the supplier subledger"),
                new Column("philgeps_no", false, ColumnType.TEXT, 40, "PhilGEPS registration number"));
    }

    private static SupplierService.Details details(Map<String, String> r) {
        return SupplierService.normalize(new SupplierService.Details(r.get("name"), r.get("trade_name"), r.get("supplier_type"),
                r.get("tin"), r.get("vat_status"), r.get("address"), r.get("email"), r.get("phone"), r.get("philgeps_no"),
                r.get("contact_person"), r.get("fax"), r.get("payment_terms_days") == null || r.get("payment_terms_days").isBlank() ? null : Integer.valueOf(r.get("payment_terms_days")),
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
