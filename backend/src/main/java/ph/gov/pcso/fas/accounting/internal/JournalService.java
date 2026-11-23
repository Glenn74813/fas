package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Manual journal entries (TOR 4.1-4.8): prepare a draft, submit it for approval ({@value #WORKFLOW}), and post on
 * approval. A returned journal goes back to draft for correction. Posted journals are never edited: they are
 * reversed ({@value #REVERSAL_WORKFLOW}) and, if needed, re-entered, for which a journal can be copied (TOR 4.5).
 * Accruals can be given an auto-reversal date (TOR 4.7).
 */
@Service
class JournalService {

    static final String READ = "acct:journal:read";
    static final String CREATE = "acct:journal:create";
    static final String REVERSE = "acct:journal:reverse";
    static final String WORKFLOW = "ACCT_JOURNAL";
    static final String REVERSAL_WORKFLOW = "ACCT_JOURNAL_REVERSAL";
    static final String MODULE = "accounting";
    private static final int SEARCH_LIMIT = 500;

    private final JournalRepository journals;
    private final PostingService posting;
    private final ChartService chart;
    private final PeriodService periods;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;
    private final ExchangeRateService rates;
    private final DataValidation validation;

    JournalService(JournalRepository journals, PostingService posting, ChartService chart, PeriodService periods,
            OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit, JdbcClient jdbc, ExchangeRateService rates, DataValidation validation) {
        this.rates = rates;
        this.validation = validation;
        this.journals = journals;
        this.posting = posting;
        this.chart = chart;
        this.periods = periods;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /**
     * A line; in a foreign currency ({@code currency} other than PHP) give {@code foreignDebit} or {@code foreignCredit}
     * and the PHP debit/credit is computed from the approved rate in effect on the posting date (TOR 2.1.14).
     */
    record LineInput(String accountCode, String fundCode, UUID orgUnitId, String description, BigDecimal debit,
            BigDecimal credit, String subledgerType, String subledgerRef, String currency, BigDecimal foreignDebit,
            BigDecimal foreignCredit) {

        LineInput(String accountCode, String fundCode, UUID orgUnitId, String description, BigDecimal debit,
                BigDecimal credit, String subledgerType, String subledgerRef) {
            this(accountCode, fundCode, orgUnitId, description, debit, credit, subledgerType, subledgerRef, null, null, null);
        }
    }

    record JournalInput(LocalDate documentDate, LocalDate postingDate, Boolean adjustment, String description,
            LocalDate autoReverseOn, List<LineInput> lines) {
    }

    record LineView(int lineNo, String accountCode, String accountName, String fundCode, UUID orgUnitId,
            String orgUnitCode, String description, BigDecimal debit, BigDecimal credit, String subledgerType,
            String subledgerRef, String currency, BigDecimal foreignDebit, BigDecimal foreignCredit, BigDecimal rate) {
    }

    record SourceLink(String sourceType, String sourceRef, String event) {
    }

    record JournalView(UUID id, String journalNo, String type, String status, String sourceModule, String sourceRef,
            LocalDate documentDate, LocalDate postingDate, boolean adjustment, String periodName, String description,
            String currency, BigDecimal totalDebit, BigDecimal totalCredit, String preparedBy, Instant preparedAt,
            String approvedBy, Instant postedAt, UUID reversalOf, String reversalOfNo, UUID reversedBy,
            String reversedByNo, LocalDate autoReverseOn, String decisionReason, boolean preparedByMe, List<LineView> lines,
            List<SourceLink> sources, List<DomainException.Violation> problems) {
    }

    record JournalSummary(UUID id, String journalNo, String type, String status, String sourceModule,
            LocalDate postingDate, String description, BigDecimal totalDebit, Instant preparedAt) {
    }

    record SearchFilter(String status, String type, String sourceModule, LocalDate from, LocalDate to, String text,
            String accountCode) {
    }

    // --- drafts ---

    @Transactional
    public JournalView create(JournalInput in) {
        access.require(CREATE);
        var j = new Journal(Journal.Type.MANUAL, MODULE, null, in.documentDate(), in.postingDate(),
                Boolean.TRUE.equals(in.adjustment()), "", currentUser.requireId(), clock.now(), null);
        apply(j, in);
        journals.save(j);
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_DRAFTED").object("Journal", j.getPublicId())
                .after(Map.of("totalDebit", j.getTotalDebit().toPlainString(), "lines", j.getLines().size())).build());
        return view(j);
    }

    @Transactional
    public JournalView update(UUID id, JournalInput in) {
        var j = ownDraft(id);
        apply(j, in);
        journals.save(j);
        return view(j);
    }

    /** TOR 4.5: a new draft with the same lines, for recurring entries or re-entry after a reversal. */
    @Transactional
    public JournalView copy(UUID id) {
        access.require(CREATE);
        var src = load(id);
        var today = clock.today();
        var j = new Journal(Journal.Type.MANUAL, MODULE, null, today, today, false,
                abbreviate("Copy of " + (src.getJournalNo() == null ? "draft" : src.getJournalNo()) + ": " + src.getDescription()),
                currentUser.requireId(), clock.now(), null);
        for (var l : src.getLines()) {
            j.addLine(new JournalLine(l.getLineNo(), l.getAccountId(), l.getFundCode(), l.getOrgUnitId(), l.getDescription(),
                    l.getDebit(), l.getCredit(), l.getSubledgerType(), l.getSubledgerRef()).foreignFrom(l, false));
        }
        requireUnitScopes(j);
        journals.save(j);
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_COPIED").object("Journal", j.getPublicId())
                .transactionRef(src.getJournalNo()).build());
        return view(j);
    }

    @Transactional
    public JournalView submit(UUID id) {
        var j = ownDraft(id);
        var problems = submissionProblems(j);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The journal cannot be submitted", problems);
        }
        j.submitted();
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, j.getPublicId().toString(),
                "Journal: " + abbreviate80(j.getDescription()), j.getTotalDebit(), j.getCurrency(), singleFund(j),
                singleUnit(j), Set.of()));
        j.setWorkflowInstanceId(instance);
        journals.save(j);
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_SUBMITTED").object("Journal", j.getPublicId()).build());
        return view(j);
    }

    /** Withdraws a draft, or a pending journal (its approval is cancelled). */
    @Transactional
    public JournalView cancel(UUID id, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var j = journals.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Journal"));
        if (j.getPreparedBy() == null || j.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("journal preparer");
        }
        if (j.getStatus() == Journal.Status.PENDING_APPROVAL && j.getWorkflowInstanceId() != null) {
            workflow.cancel(j.getWorkflowInstanceId(), reason); // the listener marks it cancelled
        } else {
            j.cancel(reason);
            journals.save(j);
            audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_CANCELLED").object("Journal", j.getPublicId())
                    .reason(reason).build());
        }
        return view(journals.findByPublicId(id).orElseThrow());
    }

    // --- reversal ---

    @Transactional
    public JournalView requestReversal(UUID id, LocalDate date, String reason) {
        access.require(REVERSE);
        var original = journals.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Journal"));
        if (original.getType() == Journal.Type.SYSTEM) {
            throw new Errors.RuleViolation("REVERSE_AT_SOURCE", "This journal was posted by " + original.getSourceModule()
                    + "; reverse it by cancelling its source document there, so the subledger stays in step");
        }
        var rev = posting.newReversal(original, date, reason, MODULE, currentUser.requireId());
        var problems = JournalRules.check(posting.ruleLines(rev));
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The reversal cannot be posted on " + rev.getPostingDate(), problems);
        }
        journals.save(rev);
        rev.submitted();
        var instance = workflow.start(new WorkflowApi.StartRequest(REVERSAL_WORKFLOW, rev.getPublicId().toString(),
                "Reverse " + original.getJournalNo() + ": " + abbreviate80(reason), rev.getTotalDebit(), rev.getCurrency(),
                singleFund(rev), singleUnit(rev), Set.of()));
        rev.setWorkflowInstanceId(instance);
        journals.save(rev);
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_REVERSAL_REQUESTED").object("Journal", original.getJournalNo())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).build());
        return view(rev);
    }

    // --- workflow outcome (approver's transaction) ---

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var j = journals.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                if (j.getType() == Journal.Type.REVERSAL) {
                    var original = journals.findById(j.getReversalOfId()).orElseThrow();
                    posting.postReversal(j, original, e.actorUserId());
                } else {
                    posting.postJournal(j, e.actorUserId());
                }
            }
            case REJECTED -> {
                j.rejected(e.reason());
                journals.save(j);
            }
            case RETURNED -> {
                if (j.getType() == Journal.Type.REVERSAL) {
                    j.rejected("Returned: " + e.reason()); // a reversal has nothing to correct; request again
                } else {
                    j.returned(e.reason());
                    j.setWorkflowInstanceId(null);
                }
                journals.save(j);
            }
            case CANCELLED -> {
                j.cancel(e.reason());
                journals.save(j);
            }
        }
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_" + e.outcome().name()).object("Journal", j.getPublicId())
                .transactionRef(j.getJournalNo()).reason(e.reason()).build());
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public JournalView get(UUID id) {
        access.require(READ);
        var j = load(id);
        var v = view(j);
        if (j.getStatus() == Journal.Status.DRAFT) {
            return withProblems(v, submissionProblems(j)); // live check while preparing (TOR 4.4)
        }
        return v;
    }

    @Transactional(readOnly = true)
    public List<JournalSummary> search(SearchFilter f) {
        access.require(READ);
        var params = new HashMap<String, Object>();
        var where = where(f, params);
        return jdbc.sql("""
                SELECT TOP (%d) j.public_id, j.journal_no, j.journal_type, j.status, j.source_module, j.posting_date,
                       j.description, j.total_debit, j.prepared_at
                FROM acct.journal j WHERE 1 = 1
                """.formatted(SEARCH_LIMIT) + where + " ORDER BY j.posting_date DESC, j.id DESC").params(params).query(this::summary).list();
    }

    /** Sort keys of {@link #searchPage} and their columns. */
    static final Map<String, String> SORTABLE = Map.of("postingDate", "j.posting_date", "journalNo", "j.journal_no", "amount", "j.total_debit",
            "status", "j.status", "type", "j.journal_type", "preparedAt", "j.prepared_at");

    /** One page of the search, sorted in the database (MP 17-03). */
    @Transactional(readOnly = true)
    public ph.gov.pcso.fas.shared.web.PageView<JournalSummary> searchPage(SearchFilter f, ph.gov.pcso.fas.shared.web.PageView.Request page) {
        access.require(READ);
        var params = new HashMap<String, Object>();
        var where = where(f, params);
        var total = jdbc.sql("SELECT COUNT(*) FROM acct.journal j WHERE 1 = 1" + where).params(params).query(Long.class).single();
        params.put("offset", page.offset());
        params.put("size", page.size());
        var rows = jdbc.sql("""
                SELECT j.public_id, j.journal_no, j.journal_type, j.status, j.source_module, j.posting_date,
                       j.description, j.total_debit, j.prepared_at
                FROM acct.journal j WHERE 1 = 1
                """ + where + " ORDER BY " + page.column() + (page.descending() ? " DESC" : " ASC") + ", j.id" + (page.descending() ? " DESC" : " ASC")
                + " OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY").params(params).query(this::summary).list();
        return page.of(rows, total);
    }

    private JournalSummary summary(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new JournalSummary(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getObject(6, LocalDate.class), rs.getString(7), rs.getBigDecimal(8), rs.getTimestamp(9).toInstant());
    }

    private static String where(SearchFilter f, Map<String, Object> params) {
        var sql = new StringBuilder();
        if (f.status() != null && !f.status().isBlank()) {
            sql.append(" AND j.status = :status");
            params.put("status", f.status());
        }
        if (f.type() != null && !f.type().isBlank()) {
            sql.append(" AND j.journal_type = :type");
            params.put("type", f.type());
        }
        if (f.sourceModule() != null && !f.sourceModule().isBlank()) {
            sql.append(" AND j.source_module = :module");
            params.put("module", f.sourceModule());
        }
        if (f.from() != null) {
            sql.append(" AND j.posting_date >= :from");
            params.put("from", f.from());
        }
        if (f.to() != null) {
            sql.append(" AND j.posting_date <= :to");
            params.put("to", f.to());
        }
        if (f.text() != null && !f.text().isBlank()) {
            sql.append(" AND (j.journal_no LIKE :text ESCAPE '\\' OR j.description LIKE :text ESCAPE '\\' OR j.source_ref LIKE :text ESCAPE '\\')");
            params.put("text", "%" + likeEscape(f.text().trim()) + "%");
        }
        if (f.accountCode() != null && !f.accountCode().isBlank()) {
            sql.append(" AND EXISTS (SELECT 1 FROM acct.journal_line l JOIN acct.account a ON a.id = l.account_id"
                    + " WHERE l.journal_id = j.id AND a.code = :account)");
            params.put("account", f.accountCode().trim().toUpperCase());
        }
        return sql.toString();
    }

    // --- helpers ---

    private Journal load(UUID id) {
        return journals.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Journal"));
    }

    private Journal ownDraft(UUID id) {
        access.require(CREATE);
        var j = journals.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Journal"));
        if (j.getPreparedBy() == null || j.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("journal preparer");
        }
        if (j.getStatus() != Journal.Status.DRAFT) {
            throw new Errors.Conflict("JOURNAL_STATUS", "Only a draft can be changed; this journal is " + j.getStatus());
        }
        return j;
    }

    /** Header checks plus line resolution for storing a draft; full posting rules run on submit. */
    private void apply(Journal j, JournalInput in) {
        var problems = new ArrayList<DomainException.Violation>();
        if (in.postingDate() == null) {
            problems.add(new DomainException.Violation("postingDate", "REQUIRED", "A posting date is required"));
        }
        if (in.description() == null || in.description().isBlank() || in.description().length() > 2000) {
            problems.add(new DomainException.Violation("description", "REQUIRED", "A description of up to 2,000 characters is required"));
        }
        if (in.autoReverseOn() != null && in.postingDate() != null && !in.autoReverseOn().isAfter(in.postingDate())) {
            problems.add(new DomainException.Violation("autoReverseOn", "INVALID_DATE", "The auto-reversal date must be after the posting date"));
        }
        var date = in.postingDate() == null ? clock.today() : in.postingDate();
        var lines = resolveLines(date, in.lines(), problems);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The journal has errors", problems);
        }
        if (j.getId() != null && !j.getLines().isEmpty()) {
            j.clearLines();
            journals.saveAndFlush(j); // Hibernate inserts before it deletes; free the line numbers first
        }
        j.editDraft(in.documentDate() == null ? in.postingDate() : in.documentDate(), in.postingDate(),
                Boolean.TRUE.equals(in.adjustment()), in.description().trim(), in.autoReverseOn(), lines);
        requireUnitScopes(j);
    }

    /** Line checks of a draft, for templates (recurring journals) that will become drafts later. */
    void validateLines(LocalDate date, List<LineInput> input) {
        var problems = new ArrayList<DomainException.Violation>();
        var lines = resolveLines(date, input, problems);
        if (problems.isEmpty() && lines.size() < 2) {
            problems.add(new DomainException.Violation("lines", "MIN_LINES", "A journal needs at least two lines"));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The lines have errors", problems);
        }
    }

    private List<JournalLine> resolveLines(LocalDate date, List<LineInput> given, List<DomainException.Violation> problems) {
        var lines = new ArrayList<JournalLine>();
        var input = given == null ? List.<LineInput>of() : given;
        if (input.size() > 9_999) {
            problems.add(new DomainException.Violation("lines", "TOO_MANY_LINES", "At most 9,999 lines per journal"));
        }
        for (int i = 0; i < input.size() && i < 9_999; i++) {
            var l = input.get(i);
            var at = "lines[" + i + "]";
            var code = ChartService.normalizeCode(l.accountCode());
            var account = code == null ? java.util.Optional.<ChartService.Resolved>empty() : chart.resolve(code, date);
            var unit = l.orgUnitId() == null ? java.util.Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(l.orgUnitId(), date);
            var fund = l.fundCode() == null ? null : l.fundCode().trim().toUpperCase();
            if (account.isEmpty()) {
                problems.add(new DomainException.Violation(at + ".accountCode", "UNKNOWN_ACCOUNT", "Line " + (i + 1) + ": account "
                        + l.accountCode() + " does not exist on " + date));
            }
            if (unit.isEmpty()) {
                problems.add(new DomainException.Violation(at + ".orgUnitId", "UNKNOWN_ORG_UNIT", "Line " + (i + 1)
                        + ": choose an org unit that exists on " + date));
            }
            if (fund == null || !org.fundIsActive(fund)) {
                problems.add(new DomainException.Violation(at + ".fundCode", "UNKNOWN_FUND", "Line " + (i + 1) + ": unknown or inactive fund"));
            }
            var currency = l.currency() == null || l.currency().isBlank() ? null : l.currency().trim().toUpperCase(java.util.Locale.ROOT);
            var debit = l.debit() == null ? BigDecimal.ZERO : l.debit();
            var credit = l.credit() == null ? BigDecimal.ZERO : l.credit();
            ExchangeRateService.Rate rate = null;
            if (currency != null && !currency.equals(ExchangeRateService.FUNCTIONAL)) {
                var c = rates.currency(currency).filter(ExchangeRateService.Currency::active);
                var fd = l.foreignDebit() == null ? BigDecimal.ZERO : l.foreignDebit();
                var fc = l.foreignCredit() == null ? BigDecimal.ZERO : l.foreignCredit();
                rate = rates.effective(currency, date).orElse(null);
                if (c.isEmpty()) {
                    problems.add(new DomainException.Violation(at + ".currency", "UNKNOWN_CURRENCY", "Line " + (i + 1) + ": unknown or inactive currency " + currency));
                    continue;
                } else if (fd.signum() < 0 || fc.signum() < 0 || (fd.signum() > 0) == (fc.signum() > 0)
                        || fd.stripTrailingZeros().scale() > c.get().minorUnits() || fc.stripTrailingZeros().scale() > c.get().minorUnits()) {
                    problems.add(new DomainException.Violation(at + ".foreignDebit", "INVALID_FOREIGN_AMOUNT", "Line " + (i + 1)
                            + ": give a foreign debit or a foreign credit in " + currency + " (up to " + c.get().minorUnits() + " decimal places)"));
                    continue;
                } else if (rate == null) {
                    problems.add(new DomainException.Violation(at + ".currency", "NO_EXCHANGE_RATE", "Line " + (i + 1) + ": no approved "
                            + currency + " rate on or before " + date));
                    continue;
                }
                debit = fd.multiply(rate.rate()).setScale(2, java.math.RoundingMode.HALF_UP);
                credit = fc.multiply(rate.rate()).setScale(2, java.math.RoundingMode.HALF_UP);
                if (debit.signum() == 0 && credit.signum() == 0) {
                    problems.add(new DomainException.Violation(at + ".foreignDebit", "INVALID_FOREIGN_AMOUNT", "Line " + (i + 1)
                            + ": the amount is less than one centavo at the rate of " + rate.rate().toPlainString()));
                    continue;
                }
                debit = fd.signum() > 0 ? debit : BigDecimal.ZERO;
                credit = fc.signum() > 0 ? credit : BigDecimal.ZERO;
            }
            if (account.isPresent() && unit.isPresent() && fund != null) {
                var line = new JournalLine(i + 1, account.get().accountId(), fund, unit.get().id(), blankToNull(l.description()),
                        debit, credit, blankToNull(l.subledgerType()), blankToNull(l.subledgerRef()));
                if (rate != null) {
                    line.foreign(currency, l.foreignDebit() == null ? BigDecimal.ZERO : l.foreignDebit(),
                            l.foreignCredit() == null ? BigDecimal.ZERO : l.foreignCredit(), rate.rate());
                }
                lines.add(line);
            }
        }
        return lines;
    }

    /** The preparer must hold the create permission for every org unit the journal touches (F §2 data scope). */
    private void requireUnitScopes(Journal j) {
        j.getLines().stream().map(JournalLine::getOrgUnitId).distinct()
                .forEach(u -> access.require(CREATE, AccessGuard.Scope.orgUnit(u)));
    }

    static final String MANUAL_CONTROL = "acct:control_account:manual_adjust";

    /** Everything that would stop posting, checked now so the preparer can fix it before it reaches an approver. */
    private List<DomainException.Violation> submissionProblems(Journal j) {
        var ruleLines = posting.ruleLines(j);
        var problems = new ArrayList<>(JournalRules.check(ruleLines));
        // Control accounts are kept by their subledgers; a manual line there needs the adjustment permission (G §5).
        if (j.getType() == Journal.Type.MANUAL && !access.can(MANUAL_CONTROL, AccessGuard.Scope.ANY)) {
            ruleLines.stream().filter(l -> l.account() != null && l.account().control()).forEach(l -> problems.add(
                    new DomainException.Violation("lines", "CONTROL_ACCOUNT", "Line " + l.lineNo() + ": " + l.accountCode()
                            + " is a control account kept by its subledger; manual entries need " + MANUAL_CONTROL)));
        }
        var period = periods.target(j.getPostingDate(), j.isAdjustment());
        if (period.isEmpty()) {
            problems.add(new DomainException.Violation("postingDate", "NO_PERIOD", "No " + (j.isAdjustment() ? "adjustment " : "")
                    + "period covers " + j.getPostingDate()));
        } else if (period.get().getStatus() == AccountingPeriod.Status.HARD_CLOSED
                || period.get().getStatus() == AccountingPeriod.Status.FUTURE) {
            problems.add(new DomainException.Violation("postingDate", "PERIOD_NOT_OPEN", period.get().getName() + " is "
                    + period.get().getStatus()));
        }
        if (j.getType() == Journal.Type.MANUAL) {
            problems.addAll(validation.check(JournalValidationTarget.CODE, j.getPostingDate(), subject(j)));
        }
        return problems;
    }

    /** The journal as user-defined validation rules see it (TOR 1.12). */
    private DataValidation.Subject subject(Journal j) {
        var values = new HashMap<String, Object>();
        values.put("description", j.getDescription());
        values.put("documentDate", j.getDocumentDate());
        values.put("postingDate", j.getPostingDate());
        values.put("totalDebit", j.getTotalDebit());
        var codes = chart.codes(new HashSet<>(j.getLines().stream().map(JournalLine::getAccountId).toList()));
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : j.getLines()) {
            var line = new HashMap<String, Object>();
            line.put("accountCode", codes.get(l.getAccountId()));
            line.put("fund", l.getFundCode());
            line.put("officeCode", org.unit(l.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null));
            line.put("particulars", l.getDescription());
            line.put("debit", l.getDebit());
            line.put("credit", l.getCredit());
            line.put("subledgerType", l.getSubledgerType());
            line.put("subledgerRef", l.getSubledgerRef());
            lines.add(line);
        }
        return new DataValidation.Subject(values, lines);
    }

    private String singleFund(Journal j) {
        var funds = j.getLines().stream().map(JournalLine::getFundCode).collect(Collectors.toSet());
        return funds.size() == 1 ? funds.iterator().next() : null;
    }

    private Long singleUnit(Journal j) {
        var units = j.getLines().stream().map(JournalLine::getOrgUnitId).collect(Collectors.toSet());
        return units.size() == 1 ? units.iterator().next() : null;
    }

    JournalView view(Journal j) {
        var ids = new HashSet<Long>();
        j.getLines().forEach(l -> ids.add(l.getAccountId()));
        var codes = chart.codes(ids);
        var date = j.getPostingDate();
        var lines = j.getLines().stream().map(l -> {
            var name = chart.resolve(l.getAccountId(), date).map(r -> r.version().getName()).orElse(null);
            var unit = org.unit(l.getOrgUnitId());
            return new LineView(l.getLineNo(), codes.get(l.getAccountId()), name, l.getFundCode(),
                    unit.map(OrgDirectory.UnitRef::publicId).orElse(null), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                    l.getDescription(), l.getDebit(), l.getCredit(), l.getSubledgerType(), l.getSubledgerRef(), l.getFcCurrency(),
                    l.getFcDebit(), l.getFcCredit(), l.getFxRate() == null ? null : CostAllocationService.plain(l.getFxRate()));
        }).toList();
        var period = j.getPeriodId() == null ? null : periods.byId(j.getPeriodId()).map(AccountingPeriod::getName).orElse(null);
        var original = j.getReversalOfId() == null ? null : journals.findById(j.getReversalOfId()).orElse(null);
        var reversal = j.getReversedById() == null ? null : journals.findById(j.getReversedById()).orElse(null);
        List<SourceLink> sources = j.getId() == null ? List.of() : jdbc.sql(
                        "SELECT source_type, source_ref, event FROM acct.posting_link WHERE journal_id = :id ORDER BY id")
                .param("id", j.getId()).query((rs, n) -> new SourceLink(rs.getString(1), rs.getString(2), rs.getString(3))).list();
        return new JournalView(j.getPublicId(), j.getJournalNo(), j.getType().name(), j.getStatus().name(), j.getSourceModule(),
                j.getSourceRef(), j.getDocumentDate(), j.getPostingDate(), j.isAdjustment(), period, j.getDescription(),
                j.getCurrency(), j.getTotalDebit(), j.getTotalCredit(), name(j.getPreparedBy()), j.getPreparedAt(),
                name(j.getApprovedBy()), j.getPostedAt(), original == null ? null : original.getPublicId(),
                original == null ? null : original.getJournalNo(), reversal == null ? null : reversal.getPublicId(),
                reversal == null ? null : reversal.getJournalNo(), j.getAutoReverseOn(), j.getDecisionReason(),
                j.getPreparedBy() != null && j.getPreparedBy().equals(RequestContext.current().actorUserId()), lines,
                sources, List.of());
    }

    private static JournalView withProblems(JournalView v, List<DomainException.Violation> p) {
        return new JournalView(v.id(), v.journalNo(), v.type(), v.status(), v.sourceModule(), v.sourceRef(), v.documentDate(),
                v.postingDate(), v.adjustment(), v.periodName(), v.description(), v.currency(), v.totalDebit(), v.totalCredit(),
                v.preparedBy(), v.preparedAt(), v.approvedBy(), v.postedAt(), v.reversalOf(), v.reversalOfNo(), v.reversedBy(),
                v.reversedByNo(), v.autoReverseOn(), v.decisionReason(), v.preparedByMe(), v.lines(), v.sources(), p);
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String likeEscape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("[", "\\[");
    }

    private static String abbreviate(String s) {
        return s.length() <= 2000 ? s : s.substring(0, 1997) + "...";
    }

    private static String abbreviate80(String s) {
        return s == null ? "" : s.length() <= 80 ? s : s.substring(0, 77) + "...";
    }
}
