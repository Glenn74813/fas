package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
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

    private final JdbcClient jdbc;
    private final CoaSegmentService segments;

    JournalImport(ChartService chart, OrgDirectory org, PostingService posting, JournalRepository journals,
            BusinessClock clock, AuditTrail audit, AccessGuard access, JdbcClient jdbc, CoaSegmentService segments) {
        this.segments = segments;
        this.jdbc = jdbc;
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
                new Column("account_code", true, ColumnType.TEXT, 1000,
                        "Detail (postable) account code, or the account's exact name when it names one active account only"),
                new Column("fund_code", true, ColumnType.CODE, 30, "Fund, e.g. OPERATING, CHARITY, PRIZE"),
                new Column("org_unit_code", true, ColumnType.CODE, 30, "Financial unit code (responsibility center)"),
                new Column("line_description", false, ColumnType.TEXT, 1000, "Line particulars"),
                new Column("debit", false, ColumnType.DECIMAL, 20, "Debit amount (PHP)"),
                new Column("credit", false, ColumnType.DECIMAL, 20, "Credit amount (PHP)"),
                new Column("subledger_type", false, ColumnType.CODE, 30, "Trans Code (subledger type) for control accounts"),
                new Column("subledger_ref", false, ColumnType.TEXT, 100, "Trans Party (supplier, agent, employee …)"),
                new Column("segments", false, ColumnType.TEXT, 500, "Account segment values, e.g. PAP=100000100001000; GAME=LOTTO (each from the segment's list)"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        var date = LocalDate.parse(row.get("posting_date"));
        var account = account(row.get("account_code"), date);
        if (account.isEmpty()) {
            var named = codesNamed(row.get("account_code"), date);
            errors.add(named.size() > 1 ? "Account name " + row.get("account_code") + " fits more than one account (" + String.join(", ", named)
                    + "); give the code" : "Account " + row.get("account_code") + " does not exist on " + date);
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
            var kept = account.get().version().getSubledgerType();
            if (s.control() && kept != null && !row.get("subledger_type").isEmpty() && !row.get("subledger_type").equalsIgnoreCase(kept)) {
                errors.add("Account " + s.code() + " is kept in the " + JournalService.readable(kept) + " subsidiary ledger, not "
                        + JournalService.readable(row.get("subledger_type")));
            }
            if (s.control() && !access.can(JournalService.MANUAL_CONTROL, AccessGuard.Scope.ANY)) {
                errors.add("Account " + s.code() + " is a control account kept by its subledger; uploading to it needs "
                        + JournalService.MANUAL_CONTROL);
            }
            // segment values from their lists, and the account's segment rules (TOR 3.6)
            var values = CoaSegmentService.parse(row.get("segments"), errors);
            segments.check(date, true, List.of(new CoaSegmentService.LineToCheck(row.get("line_no").matches("\\d{1,4}") ? Integer.parseInt(row.get("line_no")) : 0, account.get().accountId(),
                    s.code(), values))).forEach(v -> errors.add(v.message()));
        }
        if (!org.fundIsActive(row.get("fund_code"))) {
            errors.add("Unknown or inactive fund " + row.get("fund_code"));
        }
        if (org.unitByCodeOn(row.get("org_unit_code"), date).isEmpty()) {
            errors.add("Financial unit " + row.get("org_unit_code") + " does not exist on " + date);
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
            entryProblems(e.getKey(), lines, errors);
        }
        return errors;
    }

    private JournalService entries;
    private ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    @org.springframework.beans.factory.annotation.Autowired
    void setEntryChecks(JournalService entries, ph.gov.pcso.fas.systemconfiguration.DataValidation validation) {
        this.entries = entries;
        this.validation = validation;
    }

    /**
     * The checks a journal typed on screen gets (TOR 4.2, 4.8: one validation engine): a period open on its date, and
     * the user-defined rules for journals ({@link JournalValidationTarget}), each reason named by journal and line.
     */
    private void entryProblems(String ref, List<Map<String, String>> lines, List<String> errors) {
        var first = lines.get(0);
        LocalDate date;
        try {
            date = LocalDate.parse(first.get("posting_date"));
        } catch (RuntimeException ex) {
            return; // the row check has said so
        }
        var adjustment = AccountingImports.yes(first.get("adjustment"));
        entries.periodProblems(date, adjustment).forEach(v -> errors.add("Journal " + ref + ": " + v.message()));
        var values = new java.util.HashMap<String, Object>();
        values.put("description", first.get("description"));
        values.put("documentDate", first.get("document_date").isEmpty() ? date : LocalDate.parse(first.get("document_date")));
        values.put("postingDate", date);
        values.put("totalDebit", lines.stream().map(l -> amount(l.get("debit"))).reduce(BigDecimal.ZERO, BigDecimal::add));
        var subjectLines = new ArrayList<Map<String, Object>>();
        for (var l : lines) {
            var line = new java.util.HashMap<String, Object>();
            line.put("accountCode", ChartService.normalizeCode(l.get("account_code")));
            line.put("fund", l.get("fund_code"));
            line.put("officeCode", l.get("org_unit_code"));
            line.put("particulars", l.get("line_description").isEmpty() ? null : l.get("line_description"));
            line.put("debit", amount(l.get("debit")));
            line.put("credit", amount(l.get("credit")));
            line.put("subledgerType", l.get("subledger_type").isEmpty() ? null : l.get("subledger_type"));
            line.put("subledgerRef", l.get("subledger_ref").isEmpty() ? null : l.get("subledger_ref"));
            subjectLines.add(line);
        }
        // the journal as it will be posted, when every account and office resolves: the rules then see the account types,
        // groups and reporting dimensions too (TOR 2.1.11, 2.1.12)
        var subject = transientJournal(ref, lines, date).map(ruleSubjects::subject)
                .orElseGet(() -> new ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject(values, subjectLines));
        validation.check(JournalValidationTarget.CODE, date, subject).forEach(v -> errors.add("Journal " + ref + ": " + v.message()));
    }

    private JournalRuleSubjects ruleSubjects;

    @org.springframework.beans.factory.annotation.Autowired
    void setRuleSubjects(JournalRuleSubjects ruleSubjects) {
        this.ruleSubjects = ruleSubjects;
    }

    /** The uploaded journal built (not saved) for the rules; empty when a line's account, office or amount does not resolve. */
    private Optional<Journal> transientJournal(String ref, List<Map<String, String>> lines, LocalDate date) {
        try {
            var first = lines.get(0);
            var docDate = first.get("document_date").isEmpty() ? date : LocalDate.parse(first.get("document_date"));
            var j = new Journal(Journal.Type.IMPORTED, SOURCE, ref, docDate, date, AccountingImports.yes(first.get("adjustment")),
                    first.get("description"), null, clock.now(), null);
            for (var l : lines) {
                var account = account(l.get("account_code"), date);
                var unit = org.unitByCodeOn(l.get("org_unit_code"), date);
                if (account.isEmpty() || unit.isEmpty()) {
                    return Optional.empty();
                }
                j.addLine(new JournalLine(Integer.parseInt(l.get("line_no")), account.get().accountId(), l.get("fund_code"), unit.get().id(),
                        l.get("line_description").isEmpty() ? null : l.get("line_description"), amount(l.get("debit")), amount(l.get("credit")),
                        l.get("subledger_type").isEmpty() ? null : l.get("subledger_type"), l.get("subledger_ref").isEmpty() ? null : l.get("subledger_ref")));
            }
            return Optional.of(j);
        } catch (RuntimeException ex) {
            return Optional.empty(); // the row checks say what is wrong
        }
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

    /** The journal lines posted from the upload and their debits, read back from the ledger. */
    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(jdbc.sql("""
                SELECT COUNT(*), COALESCE(SUM(l.debit), 0) FROM acct.journal j JOIN acct.journal_line l ON l.journal_id = j.id
                WHERE j.idempotency_key LIKE :k AND j.status IN ('POSTED', 'REVERSED')""").param("k", "import:" + jobId + ":%")
                .query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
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
                var account = account(l.get("account_code"), date).orElseThrow();
                var unit = org.unitByCodeOn(l.get("org_unit_code"), date).orElseThrow();
                j.addLine(new JournalLine(Integer.parseInt(l.get("line_no")), account.accountId(), l.get("fund_code"), unit.id(),
                        l.get("line_description").isEmpty() ? null : l.get("line_description"), amount(l.get("debit")),
                        amount(l.get("credit")), l.get("subledger_type").isEmpty() ? null : l.get("subledger_type"),
                        l.get("subledger_ref").isEmpty() ? null : l.get("subledger_ref"))
                        .segments(CoaSegmentService.parse(l.get("segments"), new ArrayList<>())));
            }
            // the user-defined journal rules, as on the screen (TOR 2.1.11, 2.1.12): the rules in force at approval decide
            validation.enforce(JournalValidationTarget.CODE, date, ruleSubjects.subject(j), "uploaded journal " + e.getKey());
            posting.validate(j);
            journals.save(j);
            posting.postJournal(j, ctx.approverUserId());
            audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_IMPORTED").object("Journal", j.getJournalNo())
                    .transactionRef("import:" + ctx.jobId()).build());
        }
    }

    /**
     * The account a cell names on {@code date} (TOR 2.1.10): its code, or else its exact name (any letter case) when that is
     * the name of exactly one active account.
     */
    private Optional<ChartService.Resolved> account(String cell, LocalDate date) {
        var code = ChartService.normalizeCode(cell);
        var byCode = code == null || code.length() > 50 ? Optional.<ChartService.Resolved>empty() : chart.resolve(code, date);
        if (byCode.isPresent()) {
            return byCode;
        }
        var named = codesNamed(cell, date);
        return named.size() == 1 ? chart.resolve(named.get(0), date) : Optional.empty();
    }

    /** The codes of the active accounts whose name on {@code date} is {@code name}. */
    private List<String> codesNamed(String name, LocalDate date) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT a.code FROM acct.account a
                CROSS APPLY (SELECT TOP 1 av.name, av.active FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :d
                             ORDER BY av.valid_from DESC) v
                WHERE v.active = 1 AND UPPER(LTRIM(RTRIM(v.name))) = UPPER(:name)
                ORDER BY a.code""").param("d", date).param("name", name.trim()).query(String.class).list();
    }

    /** The account's name beside its code, the code beside a name, and the office's name (the preview, TOR 2.1.10). */
    @Override
    public List<Map<String, String>> describe(List<Map<String, String>> rows) {
        var names = new java.util.HashMap<String, String>();
        jdbc.sql("""
                SELECT a.code, v.name FROM acct.account a
                CROSS APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id ORDER BY av.valid_from DESC) v""")
                .query((rs, n) -> names.put(rs.getString(1), rs.getString(2))).list();
        var byName = new java.util.HashMap<String, List<String>>();
        names.forEach((code, name) -> byName.computeIfAbsent(name.trim().toUpperCase(java.util.Locale.ROOT), k -> new ArrayList<>()).add(code));
        var today = clock.today();
        var offices = new java.util.HashMap<String, String>();
        return ImportType.describeColumns(rows, Map.of(
                "account_code", v -> {
                    var code = ChartService.normalizeCode(v);
                    if (names.containsKey(code)) {
                        return names.get(code);
                    }
                    var codes = byName.getOrDefault(v.trim().toUpperCase(java.util.Locale.ROOT), List.of());
                    return codes.size() == 1 ? "Account " + codes.get(0) : null;
                },
                "org_unit_code", v -> offices.computeIfAbsent(v, c -> org.unitByCodeOn(c, today).map(OrgDirectory.UnitRef::name).orElse(""))));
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
    private final JdbcClient jdbc;

    AccountImport(ChartService chart, JdbcClient jdbc) {
        this.chart = chart;
        this.jdbc = jdbc;
    }

    /** Account versions created by the upload (their reason names it). */
    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(new Reconciliation(jdbc.sql("SELECT COUNT(*) FROM acct.account_version WHERE change_reason LIKE :r")
                .param("r", "%(import " + jobId + ")").query(Long.class).single(), null));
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
    private final JdbcClient jdbc;

    AccountChangeImport(ChartService chart, JdbcClient jdbc) {
        this.chart = chart;
        this.jdbc = jdbc;
    }

    /** Account versions written by the upload's changes (their reason names it). */
    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(new Reconciliation(jdbc.sql("SELECT COUNT(DISTINCT account_id) FROM acct.account_version WHERE change_reason LIKE :r")
                .param("r", "%(import " + jobId + ")").query(Long.class).single(), null));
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

    /**
     * The account as it now stands, in the upload's columns: the upload screen shows each row's before and after, and
     * the before values are kept with the upload (TOR 3.7: a revision of the chart is reviewed as a difference).
     */
    @Override
    public Optional<Map<String, String>> onFile(Map<String, String> row) {
        return chart.latest(ChartService.normalizeCode(row.get("code"))).map(n -> {
            var m = new LinkedHashMap<String, String>();
            m.put("code", n.code());
            m.put("name", n.name());
            m.put("parent_code", n.parentCode() == null ? "" : n.parentCode());
            m.put("postable", n.postable() ? "Y" : "N");
            m.put("active", n.active() ? "Y" : "N");
            m.put("effective_from", n.validFrom().toString());
            m.put("reason", "");
            return m;
        });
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
