package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Accounting uploads plugged into the standard import pipeline (TOR 1.19, 4.8, 27.5.7-27.5.9). */
final class AccountingImports {
    private AccountingImports() {
    }

    static boolean yes(String v) {
        return "Y".equalsIgnoreCase(v) || "YES".equalsIgnoreCase(v) || "TRUE".equalsIgnoreCase(v) || "1".equals(v);
    }

    static boolean yesNo(String v) {
        return v.isEmpty() || yes(v) || "N".equalsIgnoreCase(v) || "NO".equalsIgnoreCase(v) || "FALSE".equalsIgnoreCase(v)
                || "0".equals(v);
    }
}

/**
 * Journal upload (TOR 4.8): one row per line, grouped into journals by {@code journal_ref}. Every journal in the file
 * must balance, per fund, or the whole file is rejected. Approval of the upload is the approval of its journals: on
 * approval each journal is posted with the uploader as preparer and the approver as approver.
 */
@Component
class JournalImport implements ImportType {

    static final String SOURCE = "imports";

    private final ChartService chart;
    private final OrgDirectory org;
    private final PostingService posting;
    private final JournalRepository journals;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final AccessGuard access;

    JournalImport(ChartService chart, OrgDirectory org, PostingService posting, JournalRepository journals,
            BusinessClock clock, AuditTrail audit, AccessGuard access) {
        this.access = access;
        this.chart = chart;
        this.org = org;
        this.posting = posting;
        this.journals = journals;
        this.clock = clock;
        this.audit = audit;
    }

    @Override
    public String code() {
        return "JOURNALS";
    }

    @Override
    public String name() {
        return "Journal entries";
    }

    @Override
    public String requiredPermission() {
        return JournalService.CREATE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("journal_ref", true, ColumnType.CODE, 40, "Groups lines into one journal; unique per journal across uploads"),
                new Column("posting_date", true, ColumnType.DATE, 10, "Posting date (yyyy-mm-dd); same for all lines of a journal"),
                new Column("document_date", false, ColumnType.DATE, 10, "Document date; defaults to the posting date"),
                new Column("adjustment", false, ColumnType.TEXT, 5, "Y to post to the adjustment period"),
                new Column("description", true, ColumnType.TEXT, 2000, "Journal description; same for all lines of a journal"),
                new Column("line_no", true, ColumnType.INTEGER, 4, "Line number within the journal"),
                new Column("account_code", true, ColumnType.TEXT, 50, "Detail (postable) account code"),
                new Column("fund_code", true, ColumnType.CODE, 30, "Fund, e.g. OPERATING, CHARITY, PRIZE"),
                new Column("org_unit_code", true, ColumnType.CODE, 30, "Org unit code (responsibility center)"),
                new Column("line_description", false, ColumnType.TEXT, 1000, "Line particulars"),
                new Column("debit", false, ColumnType.DECIMAL, 20, "Debit amount (PHP)"),
                new Column("credit", false, ColumnType.DECIMAL, 20, "Credit amount (PHP)"),
                new Column("subledger_type", false, ColumnType.CODE, 30, "Subledger type for control accounts"),
                new Column("subledger_ref", false, ColumnType.TEXT, 100, "Subledger reference (supplier, agent, employee …)"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        var date = LocalDate.parse(row.get("posting_date"));
        var account = chart.resolve(ChartService.normalizeCode(row.get("account_code")), date);
        if (account.isEmpty()) {
            errors.add("Account " + row.get("account_code") + " does not exist on " + date);
        } else {
            var s = account.get().state();
            if (!s.active()) {
                errors.add("Account " + s.code() + " is inactive");
            }
            if (!s.postable()) {
                errors.add("Account " + s.code() + " is a summary account");
            }
            if (s.control() && row.get("subledger_ref").isEmpty()) {
                errors.add("Account " + s.code() + " is a control account; subledger_ref is required");
            }
            if (s.control() && !access.can(JournalService.MANUAL_CONTROL, AccessGuard.Scope.ANY)) {
                errors.add("Account " + s.code() + " is a control account kept by its subledger; uploading to it needs "
                        + JournalService.MANUAL_CONTROL);
            }
        }
        if (!org.fundIsActive(row.get("fund_code"))) {
            errors.add("Unknown or inactive fund " + row.get("fund_code"));
        }
        if (org.unitByCodeOn(row.get("org_unit_code"), date).isEmpty()) {
            errors.add("Org unit " + row.get("org_unit_code") + " does not exist on " + date);
        }
        if (!AccountingImports.yesNo(row.get("adjustment"))) {
            errors.add("adjustment must be Y or N");
        }
        var d = amount(row.get("debit"));
        var c = amount(row.get("credit"));
        if (d.signum() < 0 || c.signum() < 0) {
            errors.add("Amounts cannot be negative");
        } else if ((d.signum() > 0) == (c.signum() > 0)) {
            errors.add("Enter either a debit or a credit");
        }
        if (d.stripTrailingZeros().scale() > JournalRules.SCALE || c.stripTrailingZeros().scale() > JournalRules.SCALE) {
            errors.add("At most " + JournalRules.SCALE + " decimal places");
        }
        return errors;
    }

    @Override
    public List<String> validateFile(List<Map<String, String>> rows) {
        var errors = new ArrayList<String>();
        for (var e : group(rows).entrySet()) {
            var lines = e.getValue();
            var first = lines.get(0);
            if (lines.size() < 2) {
                errors.add("Journal " + e.getKey() + " has only one line");
            }
            for (var l : lines) {
                if (!l.get("posting_date").equals(first.get("posting_date")) || !l.get("description").equals(first.get("description"))
                        || !l.get("adjustment").equalsIgnoreCase(first.get("adjustment"))
                        || !l.get("document_date").equals(first.get("document_date"))) {
                    errors.add("Journal " + e.getKey() + ": posting_date, document_date, adjustment and description must be the same on every line");
                    break;
                }
            }
            var perFund = new LinkedHashMap<String, BigDecimal>();
            var net = BigDecimal.ZERO;
            for (var l : lines) {
                var diff = amount(l.get("debit")).subtract(amount(l.get("credit")));
                net = net.add(diff);
                perFund.merge(l.get("fund_code"), diff, BigDecimal::add);
            }
            if (net.signum() != 0) {
                errors.add("Journal " + e.getKey() + " does not balance (debits - credits = " + net.toPlainString() + ")");
            } else {
                perFund.forEach((fund, d) -> {
                    if (d.signum() != 0) {
                        errors.add("Journal " + e.getKey() + ": fund " + fund + " does not balance (" + d.toPlainString() + ")");
                    }
                });
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("journal_ref") + "#" + row.get("line_no");
    }

    @Override
    public boolean alreadyCommitted(String key) {
        var ref = key.substring(0, key.lastIndexOf('#'));
        return journals.existsBySourceModuleAndSourceRefAndStatusIn(SOURCE, ref,
                Set.of(Journal.Status.POSTED, Journal.Status.REVERSED, Journal.Status.PENDING_APPROVAL, Journal.Status.DRAFT));
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("debit");
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var e : group(rows).entrySet()) {
            var first = e.getValue().get(0);
            var date = LocalDate.parse(first.get("posting_date"));
            var docDate = first.get("document_date").isEmpty() ? date : LocalDate.parse(first.get("document_date"));
            var j = new Journal(Journal.Type.IMPORTED, SOURCE, e.getKey(), docDate, date, AccountingImports.yes(first.get("adjustment")),
                    first.get("description"), ctx.uploaderUserId(), clock.now(), "import:" + ctx.jobId() + ":" + e.getKey());
            for (var l : e.getValue()) {
                var account = chart.resolve(ChartService.normalizeCode(l.get("account_code")), date).orElseThrow();
                var unit = org.unitByCodeOn(l.get("org_unit_code"), date).orElseThrow();
                j.addLine(new JournalLine(Integer.parseInt(l.get("line_no")), account.accountId(), l.get("fund_code"), unit.id(),
                        l.get("line_description").isEmpty() ? null : l.get("line_description"), amount(l.get("debit")),
                        amount(l.get("credit")), l.get("subledger_type").isEmpty() ? null : l.get("subledger_type"),
                        l.get("subledger_ref").isEmpty() ? null : l.get("subledger_ref")));
            }
            posting.validate(j);
            journals.save(j);
            posting.postJournal(j, ctx.approverUserId());
            audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_IMPORTED").object("Journal", j.getJournalNo())
                    .transactionRef("import:" + ctx.jobId()).build());
        }
    }

    private static Map<String, List<Map<String, String>>> group(List<Map<String, String>> rows) {
        var out = new LinkedHashMap<String, List<Map<String, String>>>();
        rows.forEach(r -> out.computeIfAbsent(r.get("journal_ref"), k -> new ArrayList<>()).add(r));
        return out;
    }

    private static BigDecimal amount(String v) {
        return v == null || v.isEmpty() ? BigDecimal.ZERO : new BigDecimal(v);
    }
}

/** Chart of accounts upload (initial load and bulk additions, TOR 3.x, 27.5.7). Parents may be earlier rows. */
@Component
class AccountImport implements ImportType {

    private final ChartService chart;

    AccountImport(ChartService chart) {
        this.chart = chart;
    }

    @Override
    public String code() {
        return "ACCOUNTS";
    }

    @Override
    public String name() {
        return "Chart of accounts";
    }

    @Override
    public String requiredPermission() {
        return ChartService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("code", true, ColumnType.TEXT, 50, "Account code: A-Z, 0-9, '.' and '-'"),
                new Column("type", true, ColumnType.CODE, 10, "ASSET, LIABILITY, EQUITY, INCOME or EXPENSE"),
                new Column("name", true, ColumnType.TEXT, 1000, "Account title / description"),
                new Column("parent_code", false, ColumnType.TEXT, 50, "Parent summary account (existing or an earlier row)"),
                new Column("postable", true, ColumnType.TEXT, 5, "Y for a detail account that takes entries, N for a summary account"),
                new Column("control_account", false, ColumnType.TEXT, 5, "Y if entries need a subledger reference"),
                new Column("subledger_type", false, ColumnType.CODE, 30, "Subledger type of a control account"),
                new Column("effective_from", true, ColumnType.DATE, 10, "Date the account exists from (yyyy-mm-dd)"),
                new Column("reason", true, ColumnType.TEXT, 500, "Reason or authority"),
                new Column("contra", false, ColumnType.TEXT, 5, "Y for a contra account (accumulated depreciation, allowance…), whose normal balance is the opposite of its type's"));
    }

    private ChartService.AccountSpec spec(Map<String, String> row) {
        return new ChartService.AccountSpec(ChartService.normalizeCode(row.get("code")), row.get("type"), row.get("name"),
                row.get("parent_code").isEmpty() ? null : ChartService.normalizeCode(row.get("parent_code")), false,
                AccountingImports.yes(row.get("postable")), AccountingImports.yes(row.get("control_account")),
                row.get("subledger_type").isEmpty() ? null : row.get("subledger_type"), true,
                LocalDate.parse(row.get("effective_from")), row.get("reason"), AccountingImports.yes(contra(row)));
    }

    private static String contra(Map<String, String> row) {
        var v = row.get("contra");
        return v == null || v.isEmpty() ? "N" : v;
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        if (!AccountingImports.yesNo(row.get("postable")) || !AccountingImports.yesNo(row.get("control_account")) || !AccountingImports.yesNo(contra(row))) {
            errors.add("postable, control_account and contra must be Y or N");
            return errors;
        }
        chart.validateCreate(spec(row), ctx.earlierKeys()).forEach(v -> errors.add(v.message()));
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return ChartService.normalizeCode(row.get("code"));
    }

    @Override
    public boolean alreadyCommitted(String code) {
        return chart.exists(code);
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var row : rows) {
            var s = spec(row);
            chart.createUnchecked(new ChartService.AccountSpec(s.code(), s.type(), s.name(), s.parentCode(), false, s.postable(),
                    s.controlAccount(), s.subledgerType(), true, s.effectiveFrom(), s.reason() + " (import " + ctx.jobId() + ")", s.contra()),
                    "COA_ACCOUNT_IMPORTED");
        }
    }
}

/**
 * Bulk changes to existing accounts (a COA revision): new titles, parents, postable flag or deactivation, each from
 * its date, as an approved import instead of one change request per account. Blank cells leave the value as it is.
 */
@Component
class AccountChangeImport implements ImportType {

    private final ChartService chart;

    AccountChangeImport(ChartService chart) {
        this.chart = chart;
    }

    @Override
    public String code() {
        return "ACCOUNT_CHANGES";
    }

    @Override
    public String name() {
        return "Chart of accounts changes";
    }

    @Override
    public String requiredPermission() {
        return ChartService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("code", true, ColumnType.TEXT, 50, "Existing account code"),
                new Column("name", false, ColumnType.TEXT, 1000, "New title; blank to keep it"),
                new Column("parent_code", false, ColumnType.TEXT, 50, "New parent summary account; blank to keep it"),
                new Column("postable", false, ColumnType.TEXT, 5, "Y or N; blank to keep it"),
                new Column("active", false, ColumnType.TEXT, 5, "N to deactivate, Y to reactivate; blank to keep it"),
                new Column("effective_from", true, ColumnType.DATE, 10, "Date the change takes effect (yyyy-mm-dd)"),
                new Column("reason", true, ColumnType.TEXT, 500, "Reason or authority, e.g. the COA circular"));
    }

    private static String cell(Map<String, String> row, String name) {
        var v = row.get(name);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static Boolean flag(Map<String, String> row, String name) {
        var v = cell(row, name);
        return v == null ? null : AccountingImports.yes(v);
    }

    private ChartService.AccountSpec spec(Map<String, String> row) {
        var parent = cell(row, "parent_code");
        return new ChartService.AccountSpec(ChartService.normalizeCode(row.get("code")), null, cell(row, "name"),
                parent == null ? null : ChartService.normalizeCode(parent), false, flag(row, "postable"), null, null, flag(row, "active"),
                LocalDate.parse(row.get("effective_from")), row.get("reason"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        for (var c : List.of("postable", "active")) {
            var v = cell(row, c);
            if (v != null && !AccountingImports.yesNo(v)) {
                errors.add(c + " must be Y, N or blank");
            }
        }
        if (!errors.isEmpty()) {
            return errors;
        }
        var s = spec(row);
        if (!chart.exists(s.code())) {
            errors.add("Account " + s.code() + " does not exist; add it with the chart of accounts import");
            return errors;
        }
        chart.validateChangeOf(s).forEach(v -> errors.add(v.message()));
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return ChartService.normalizeCode(row.get("code"));
    }

    @Override
    public boolean alreadyCommitted(String code) {
        return false;
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var row : rows) {
            var s = spec(row);
            chart.applyChangeUnchecked(new ChartService.AccountSpec(s.code(), null, s.name(), s.parentCode(), false, s.postable(), null, null, s.active(),
                    s.effectiveFrom(), s.reason() + " (import " + ctx.jobId() + ")"));
        }
    }
}
