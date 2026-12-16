package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Uploads owned by accounts receivable. Templates are proposed formats until PCSO's and the banks' files are known (CL-069). */
final class ArImports {

    private ArImports() {
    }

    static BigDecimal amount(String v) {
        return v == null || v.isEmpty() ? null : new BigDecimal(v);
    }

    static LocalDate date(String v) {
        return v == null || v.isEmpty() ? null : LocalDate.parse(v);
    }

    static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

/**
 * Agent master file from the systems provider / BOS (TOR 25.1.2): new agencies are added, known ones updated. Changes
 * apply prospectively (increment 181): a row's {@code effective_date} (blank: today) may not be in the past; a change
 * dated later is kept as scheduled and applied on its date. Every change is kept in the agent's history.
 */
@Component
class AgentMasterImport implements ImportType {

    private final AgentService agents;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final AgentMasterHistory history;
    private final BusinessClock clock;

    AgentMasterImport(AgentService agents, org.springframework.jdbc.core.simple.JdbcClient jdbc, AgentMasterHistory history, BusinessClock clock) {
        this.agents = agents;
        this.jdbc = jdbc;
        this.history = history;
        this.clock = clock;
    }

    /**
     * The agency as it is on file: a row with the same values is a duplicate (nothing to change), one that differs is
     * an update whose before values are kept with the upload (TOR 1.19). A blank status keeps the agent's status.
     */
    @Override
    public Optional<Map<String, String>> onFile(Map<String, String> row) {
        return agents.templateValues(row.get("agency_code")).map(m -> {
            if (row.getOrDefault("status", "").isEmpty()) {
                m.put("status", "");
            }
            m.put("effective_date", row.getOrDefault("effective_date", "")); // when, not what: not a change in itself
            return m;
        });
    }

    /** The changes the upload recorded (applied now or scheduled for their date), read back after commit. */
    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(new Reconciliation(history.countForJob(jobId), null));
    }

    @Override
    public String code() {
        return "AGENT_MASTER";
    }

    @Override
    public String name() {
        return "Agent master file";
    }

    @Override
    public String requiredPermission() {
        return AgentService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("agency_code", true, ColumnType.CODE, 30, "Agency code"),
                new Column("agency_name", true, ColumnType.TEXT, 300, "Agency name"),
                new Column("branch_code", true, ColumnType.CODE, 30, "FAS org unit code of the agent's branch"),
                new Column("agent_type", true, ColumnType.CODE, 30, "e.g. INDIVIDUAL, CORPORATION"),
                new Column("bond_type", false, ColumnType.CODE, 10, "CASH or SURETY"),
                new Column("bond_amount", false, ColumnType.DECIMAL, 20, "Amount of cash or surety bond"),
                new Column("bond_expiry", false, ColumnType.DATE, 10, "Expiry of the surety bond"),
                new Column("insurance_claims_amount", false, ColumnType.DECIMAL, 20, "Insurance claims amount"),
                new Column("agreement_expiry", false, ColumnType.DATE, 10, "Expiry of the agency agreement"),
                new Column("address", false, ColumnType.TEXT, 500, "Address"),
                new Column("email", false, ColumnType.TEXT, 200, "Email"),
                new Column("contact_no", false, ColumnType.TEXT, 50, "Contact number"),
                new Column("status", false, ColumnType.CODE, 10, "ACTIVE (default) or INACTIVE"),
                new Column("effective_date", false, ColumnType.DATE, 10,
                        "Date the change takes effect: today (blank) or later, never earlier; a later date is applied on that date"));
    }

    static AgentService.AgentInput input(Map<String, String> r) {
        var status = r.getOrDefault("status", "");
        return new AgentService.AgentInput(r.get("agency_code"), r.get("agency_name"), r.get("branch_code"), r.get("agent_type"),
                ArImports.blank(r.get("bond_type")), ArImports.amount(r.get("bond_amount")), ArImports.date(r.get("bond_expiry")),
                ArImports.amount(r.get("insurance_claims_amount")), ArImports.date(r.get("agreement_expiry")), r.get("address"),
                r.get("email"), r.get("contact_no"), status.isEmpty() ? null : !"INACTIVE".equalsIgnoreCase(status));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<>(agents.problems(input(row)));
        var status = row.getOrDefault("status", "");
        if (!status.isEmpty() && !status.equalsIgnoreCase("ACTIVE") && !status.equalsIgnoreCase("INACTIVE")) {
            errors.add("Status is ACTIVE or INACTIVE");
        }
        var effective = ArImports.date(row.get("effective_date"));
        if (effective != null && effective.isBefore(ctx.today())) {
            errors.add("The effective date " + effective + " is in the past: master file changes apply from today or a later date");
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("agency_code").toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * The master file updates known agencies, so a code already on file is not by itself a duplicate: {@link #onFile}
     * finds the rows that would change nothing. One twice in the same file is a duplicate.
     */
    @Override
    public boolean alreadyCommitted(String key) {
        return false;
    }

    /**
     * Applies each row dated today or earlier now and schedules the later ones; either way the row is kept in the history,
     * and a change still scheduled for the agency is superseded.
     */
    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        var today = clock.today();
        for (var r : rows) {
            var code = r.get("agency_code").trim().toUpperCase(java.util.Locale.ROOT);
            var effective = ArImports.date(r.get("effective_date"));
            var before = agents.templateValues(code).orElse(null);
            history.supersedeScheduled(code);
            if (effective == null || !effective.isAfter(today)) {
                agents.upsert(input(r), ctx.jobId());
                history.record(code, effective == null ? today : effective, agents.templateValues(code).orElseThrow(), before, "UPLOAD", ctx.jobId(),
                        AgentMasterHistory.APPLIED);
            } else {
                var after = new java.util.LinkedHashMap<>(r);
                after.remove("effective_date");
                after.put("agency_code", code);
                var status = after.getOrDefault("status", "").toUpperCase(java.util.Locale.ROOT);
                after.put("status", status.isEmpty() ? before == null ? "ACTIVE" : before.get("status") : status);
                history.record(code, effective, after, before, "UPLOAD", ctx.jobId(), AgentMasterHistory.SCHEDULED);
            }
        }
    }
}

/**
 * Remittances from the depository banks' e-payment and ONCOLL reports (TOR 25.1.3). A row for an agency not in the
 * master file is still loaded, as an exception to resolve, because the money is in the bank (TOR 25.1.16).
 */
@Component
class RemittanceImport implements ImportType {

    private final BankAccountDirectory banks;
    private final RemittanceRepository remittances;
    private final RemittanceService service;
    private final BusinessClock clock;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    RemittanceImport(BankAccountDirectory banks, RemittanceRepository remittances, RemittanceService service, BusinessClock clock,
            ph.gov.pcso.fas.systemconfiguration.DataValidation validation, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.validation = validation;
        this.banks = banks;
        this.remittances = remittances;
        this.service = service;
        this.clock = clock;
    }


    /** What the upload wrote, read back after commit (TOR 1.19). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM ar.remittance WHERE import_job = :j").param("j", jobId).query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public String code() {
        return "REMITTANCE";
    }

    @Override
    public String name() {
        return "Agent remittances (e-payment / ONCOLL)";
    }

    @Override
    public String requiredPermission() {
        return RemittanceService.UPLOAD;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("bank_account_code", true, ColumnType.CODE, 30, "FAS code of the collecting bank account"),
                new Column("remittance_date", true, ColumnType.DATE, 10, "Date the bank received the remittance"),
                new Column("bank_ref", true, ColumnType.TEXT, 100, "The bank's unique reference for the remittance"),
                new Column("agency_code", true, ColumnType.CODE, 30, "Agency code"),
                new Column("agency_name", false, ColumnType.TEXT, 300, "Agency name as reported by the bank"),
                new Column("branch_code", false, ColumnType.CODE, 30, "Branch code as reported by the bank"),
                new Column("payment_mode", true, ColumnType.CODE, 30, "Mode of payment, e.g. ONCOLL, EPAY"),
                new Column("amount", true, ColumnType.DECIMAL, 20, "Amount of remittance"),
                new Column("sales_date_to", false, ColumnType.DATE, 10, "Last sales date the remittance covers (e.g. PWAR week end)"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        Optional<BankAccountDirectory.BankAccountRef> bank = banks.findByCode(row.get("bank_account_code"));
        if (bank.isEmpty() || !bank.get().active()) {
            errors.add("Unknown or closed bank account " + row.get("bank_account_code"));
        }
        if (new BigDecimal(row.get("amount")).signum() <= 0) {
            errors.add("The amount must be positive");
        }
        var d = LocalDate.parse(row.get("remittance_date"));
        if (d.isAfter(clock.today())) {
            errors.add("The remittance date is in the future");
        }
        var to = ArImports.date(row.get("sales_date_to"));
        if (to != null && to.isAfter(d)) {
            errors.add("sales_date_to is after the remittance date");
        }
        // TOR 1.11, 1.12: the user-defined rules for remittances
        validation.check(ArValidationTargets.REMITTANCE, d, ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject.of(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("bankAccount", row.get("bank_account_code"),
                "remittanceDate", d, "bankRef", row.get("bank_ref"), "agencyCode", row.get("agency_code"), "agencyName", ArImports.blank(row.get("agency_name")),
                "branchCode", ArImports.blank(row.get("branch_code")), "paymentMode", row.get("payment_mode"), "amount", new BigDecimal(row.get("amount")),
                "salesDateTo", to))).forEach(v -> errors.add(v.message()));
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("bank_account_code") + "|" + row.get("bank_ref");
    }

    @Override
    public boolean alreadyCommitted(String key) {
        var i = key.indexOf('|');
        return banks.findByCode(key.substring(0, i)).map(b -> remittances.existsByBankAccountIdAndBankRef(b.id(), key.substring(i + 1)))
                .orElse(false);
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("amount");
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var row : rows) {
            var bank = banks.findByCode(row.get("bank_account_code")).orElseThrow();
            var r = remittances.saveAndFlush(new Remittance(ctx.jobId(), bank.id(), row.get("bank_ref"), LocalDate.parse(row.get("remittance_date")),
                    row.get("agency_code"), ArImports.blank(row.get("agency_name")), ArImports.blank(row.get("branch_code")),
                    row.get("payment_mode").toUpperCase(java.util.Locale.ROOT), new BigDecimal(row.get("amount")),
                    ArImports.date(row.get("sales_date_to")), clock.now()));
            service.process(r);
        }
    }
}
