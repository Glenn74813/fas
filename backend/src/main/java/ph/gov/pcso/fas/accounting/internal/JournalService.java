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
import org.springframework.beans.factory.annotation.Autowired;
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
    private final JournalScope scope;

    JournalService(JournalRepository journals, PostingService posting, ChartService chart, PeriodService periods,
            OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit, JdbcClient jdbc, ExchangeRateService rates, DataValidation validation,
            JournalScope scope) {
        this.scope = scope;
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
            BigDecimal foreignCredit, Map<String, String> segments) {

        LineInput(String accountCode, String fundCode, UUID orgUnitId, String description, BigDecimal debit,
                BigDecimal credit, String subledgerType, String subledgerRef) {
            this(accountCode, fundCode, orgUnitId, description, debit, credit, subledgerType, subledgerRef, null, null, null, null);
        }

        LineInput(String accountCode, String fundCode, UUID orgUnitId, String description, BigDecimal debit,
                BigDecimal credit, String subledgerType, String subledgerRef, String currency, BigDecimal foreignDebit,
                BigDecimal foreignCredit) {
            this(accountCode, fundCode, orgUnitId, description, debit, credit, subledgerType, subledgerRef, currency, foreignDebit,
                    foreignCredit, null);
        }
    }

    /**
     * A draft. {@code autoReverseMode} says how an accrual's reversal on {@code autoReverseOn} is cleared (TOR 4.7):
     * {@code AUTO_POST} (the default: approved with the accrual and posted on the date) or {@code FOR_APPROVAL}
     * (prepared on the date and sent for approval).
     */
    record JournalInput(LocalDate documentDate, LocalDate postingDate, Boolean adjustment, String description,
            LocalDate autoReverseOn, List<LineInput> lines, String autoReverseMode) {

        JournalInput(LocalDate documentDate, LocalDate postingDate, Boolean adjustment, String description,
                LocalDate autoReverseOn, List<LineInput> lines) {
            this(documentDate, postingDate, adjustment, description, autoReverseOn, lines, null);
        }
    }

    static final Set<String> AUTO_REVERSE_MODES = Set.of("AUTO_POST", "FOR_APPROVAL");

    record LineView(int lineNo, String accountCode, String accountName, String fundCode, UUID orgUnitId,
            String orgUnitCode, String description, BigDecimal debit, BigDecimal credit, String subledgerType,
            String subledgerRef, String currency, BigDecimal foreignDebit, BigDecimal foreignCredit, BigDecimal rate,
            Map<String, String> segments) {
    }

    record SourceLink(String sourceType, String sourceRef, String event) {
    }

    record JournalView(UUID id, String journalNo, String type, String status, String sourceModule, String sourceRef,
            LocalDate documentDate, LocalDate postingDate, boolean adjustment, String periodName, String description,
            String currency, BigDecimal totalDebit, BigDecimal totalCredit, String preparedBy, Instant preparedAt,
            String approvedBy, Instant postedAt, UUID reversalOf, String reversalOfNo, UUID reversedBy,
            String reversedByNo, LocalDate autoReverseOn, String decisionReason, boolean preparedByMe, List<LineView> lines,
            List<SourceLink> sources, List<DomainException.Violation> problems, Instant approvedAt, String sourcePreparedBy,
            Instant sourcePreparedAt, String sourceApprovedBy, Instant sourceApprovedAt, String entryKind, String tag) {

        /** {@code entryKind}: REGULAR, ADJUSTING or CLOSING; {@code tag}: the journal's PAS 8 / audit tag, if any (TOR 2.1.1). */
        JournalView(UUID id, String journalNo, String type, String status, String sourceModule, String sourceRef,
                LocalDate documentDate, LocalDate postingDate, boolean adjustment, String periodName, String description,
                String currency, BigDecimal totalDebit, BigDecimal totalCredit, String preparedBy, Instant preparedAt,
                String approvedBy, Instant postedAt, UUID reversalOf, String reversalOfNo, UUID reversedBy,
                String reversedByNo, LocalDate autoReverseOn, String decisionReason, boolean preparedByMe, List<LineView> lines,
                List<SourceLink> sources, List<DomainException.Violation> problems, Instant approvedAt, String sourcePreparedBy,
                Instant sourcePreparedAt, String sourceApprovedBy, Instant sourceApprovedAt) {
            this(id, journalNo, type, status, sourceModule, sourceRef, documentDate, postingDate, adjustment, periodName, description, currency,
                    totalDebit, totalCredit, preparedBy, preparedAt, approvedBy, postedAt, reversalOf, reversalOfNo, reversedBy, reversedByNo,
                    autoReverseOn, decisionReason, preparedByMe, lines, sources, problems, approvedAt, sourcePreparedBy, sourcePreparedAt,
                    sourceApprovedBy, sourceApprovedAt, null, null);
        }
    }

    /**
     * A journal in the inquiry list with its trail (TOR 2.1.7, 2.1.8): document and posting dates, who prepared and
     * approved it and when, and when it was posted. For a journal posted from a module the preparer and approver are those
     * of its source document when they were recorded.
     */
    record JournalSummary(UUID id, String journalNo, String type, String status, String sourceModule,
            LocalDate postingDate, String description, BigDecimal totalDebit, Instant preparedAt, LocalDate documentDate,
            String preparedBy, String approvedBy, Instant approvedAt, Instant postedAt, String entryKind, String tag) {
    }

    /**
     * The inquiry's filters, each optional (TOR 2.1.2-2.1.8): posting and document date ranges, fund, one office, the
     * offices under a unit of a reporting dimension (on the basis {@code dimensionAsOf}: REPORT_DATE, as the structure
     * stood on {@code to}, or CURRENT), the source module, and the preparer or approver (part of a name).
     */
    record SearchFilter(String status, String type, String sourceModule, LocalDate from, LocalDate to, String text,
            String accountCode, String fundCode, UUID orgUnitId, UUID dimensionUnitId, String dimensionAsOf, String preparedBy,
            String approvedBy, LocalDate documentFrom, LocalDate documentTo, String entryKind, String tag) {

        /** Without the entry kind and tag filters (TOR 2.1.1). */
        SearchFilter(String status, String type, String sourceModule, LocalDate from, LocalDate to, String text,
                String accountCode, String fundCode, UUID orgUnitId, UUID dimensionUnitId, String dimensionAsOf, String preparedBy,
                String approvedBy, LocalDate documentFrom, LocalDate documentTo) {
            this(status, type, sourceModule, from, to, text, accountCode, fundCode, orgUnitId, dimensionUnitId, dimensionAsOf, preparedBy,
                    approvedBy, documentFrom, documentTo, null, null);
        }

        SearchFilter(String status, String type, String sourceModule, LocalDate from, LocalDate to, String text, String accountCode) {
            this(status, type, sourceModule, from, to, text, accountCode, null, null, null, null, null, null, null, null, null, null);
        }
    }

    private ph.gov.pcso.fas.organization.ReportingDimensions dimensions;

    @Autowired
    void setReportingDimensions(ph.gov.pcso.fas.organization.ReportingDimensions dimensions) {
        this.dimensions = dimensions;
    }

    /** The trail columns of the inquiry (see {@link JournalSummary}). */
    private static final String SUMMARY_COLUMNS = """
            j.public_id, j.journal_no, j.journal_type, j.status, j.source_module, j.posting_date,
            j.description, j.total_debit, j.prepared_at, j.document_date,
            COALESCE((SELECT su.display_name FROM iam.v_user su WHERE su.id = j.source_prepared_by),
                     (SELECT pu.display_name FROM iam.v_user pu WHERE pu.id = j.prepared_by)),
            COALESCE((SELECT au.display_name FROM iam.v_user au WHERE au.id = j.approved_by),
                     (SELECT sa.display_name FROM iam.v_user sa WHERE sa.id = j.source_approved_by)),
            CASE WHEN j.approved_by IS NULL AND j.source_approved_at IS NOT NULL THEN j.source_approved_at ELSE j.approved_at END,
            j.posted_at, j.entry_kind, (SELECT TOP 1 jt.kind FROM acct.journal_tag jt WHERE jt.journal_id = j.id)
            """;

    // --- drafts ---

    @Transactional
    public JournalView create(JournalInput in) {
        access.requireAny(CREATE);
        var j = new Journal(Journal.Type.MANUAL, MODULE, null, in.documentDate(), in.postingDate(),
                Boolean.TRUE.equals(in.adjustment()), "", currentUser.requireId(), clock.now(), null);
        apply(j, in);
        journals.save(j);
        if (in.autoReverseOn() != null) autoReverseMode(j, in);
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_DRAFTED").object("Journal", j.getPublicId())
                .after(Map.of("totalDebit", j.getTotalDebit().toPlainString(), "lines", j.getLines().size())).build());
        return view(j);
    }

    @Transactional
    public JournalView update(UUID id, JournalInput in) {
        var j = ownDraft(id);
        apply(j, in);
        journals.save(j);
        autoReverseMode(j, in);
        return view(j);
    }

    /** Keeps how the accrual's reversal is cleared (TOR 4.7): AUTO_POST unless FOR_APPROVAL is asked; none without a date. */
    private void autoReverseMode(Journal j, JournalInput in) {
        if (j.getId() == null) journals.flush(); // a new draft needs its row before the mode is written
        var mode = in.autoReverseOn() == null ? null : "FOR_APPROVAL".equals(in.autoReverseMode()) ? "FOR_APPROVAL" : "AUTO_POST";
        jdbc.sql("UPDATE acct.journal SET auto_reverse_mode = :m WHERE id = :id")
                .param("m", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, mode)).param("id", j.getId()).update();
    }

    /** How the accrual's reversal is cleared, or null when it has no auto-reversal date. */
    String autoReverseMode(long journalId) {
        return jdbc.sql("SELECT auto_reverse_mode FROM acct.journal WHERE id = :id").param("id", journalId)
                .query((rs, n) -> rs.getString(1)).optional().orElse(null);
    }

    /** TOR 4.5: a new draft with the same lines, for recurring entries or re-entry after a reversal. */
    @Transactional
    public JournalView copy(UUID id) {
        access.requireAny(CREATE);
        var src = load(id);
        scope.requireVisible(src, READ);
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
        recordCopy(j.getId(), null, src.getId(), null);
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_COPIED").object("Journal", j.getPublicId())
                .transactionRef(src.getJournalNo()).build());
        return view(j);
    }

    /** A line of an earlier journal, by the journal's ID and the line's number. */
    record LineRef(UUID journalId, int lineNo) {
    }

    /**
     * Line items to copy (TOR 4.5a): into a draft of mine ({@code intoDraft}), or into a new draft dated
     * {@code postingDate} (today if not given) with {@code description}.
     */
    record CopyLinesInput(UUID intoDraft, List<LineRef> lines, LocalDate postingDate, String description) {
    }

    /**
     * TOR 4.5a: copies chosen line items of one or more earlier journals into a draft (a new one, or one of the
     * preparer's own), keeping where each came from. The copy is a draft like any other: it is checked, submitted and
     * approved before it posts.
     */
    @Transactional
    public JournalView copyLines(CopyLinesInput in) {
        access.requireAny(CREATE);
        if (in == null || in.lines() == null || in.lines().isEmpty()) {
            throw new Errors.RuleViolation("LINES_REQUIRED", "Choose at least one line to copy");
        }
        if (in.lines().size() > 9_999) {
            throw new Errors.RuleViolation("TOO_MANY_LINES", "At most 9,999 lines per journal");
        }
        var sources = new java.util.LinkedHashMap<UUID, Journal>();
        for (var ref : in.lines()) {
            if (ref == null || ref.journalId() == null) {
                throw new Errors.RuleViolation("LINES_REQUIRED", "Say which journal each line comes from");
            }
            sources.computeIfAbsent(ref.journalId(), this::load);
        }
        Journal target;
        if (in.intoDraft() != null) {
            target = ownDraft(in.intoDraft());
        } else {
            var date = in.postingDate() == null ? clock.today() : in.postingDate();
            var numbers = sources.values().stream().map(s -> s.getJournalNo() == null ? "a draft" : s.getJournalNo()).distinct().toList();
            var description = in.description() == null || in.description().isBlank()
                    ? "Lines copied from " + String.join(", ", numbers) : in.description().trim();
            target = new Journal(Journal.Type.MANUAL, MODULE, null, date, date, false, abbreviate(description), currentUser.requireId(), clock.now(), null);
        }
        var next = target.getLines().stream().mapToInt(JournalLine::getLineNo).max().orElse(0) + 1;
        var copied = new ArrayList<int[]>();
        var copiedFrom = new ArrayList<Long>();
        for (var ref : in.lines()) {
            var src = sources.get(ref.journalId());
            var l = src.getLines().stream().filter(x -> x.getLineNo() == ref.lineNo()).findFirst()
                    .orElseThrow(() -> new Errors.NotFound("Line " + ref.lineNo() + " of journal " + (src.getJournalNo() == null ? "(draft)" : src.getJournalNo())));
            target.addLine(new JournalLine(next, l.getAccountId(), l.getFundCode(), l.getOrgUnitId(), l.getDescription(), l.getDebit(),
                    l.getCredit(), l.getSubledgerType(), l.getSubledgerRef()).foreignFrom(l, false));
            copied.add(new int[] {next, l.getLineNo()});
            copiedFrom.add(src.getId());
            next++;
        }
        requireUnitScopes(target);
        journals.saveAndFlush(target);
        for (int i = 0; i < copied.size(); i++) {
            recordCopy(target.getId(), copied.get(i)[0], copiedFrom.get(i), copied.get(i)[1]);
            // the line's other segment values (TOR 3.1) come with it
            jdbc.sql("""
                    INSERT INTO acct.journal_line_segment (journal_line_id, segment_code, value_code)
                    SELECT t.id, s.segment_code, s.value_code FROM acct.journal_line_segment s
                    JOIN acct.journal_line sl ON sl.id = s.journal_line_id AND sl.journal_id = :sj AND sl.line_no = :sn
                    JOIN acct.journal_line t ON t.journal_id = :tj AND t.line_no = :tn
                    WHERE NOT EXISTS (SELECT 1 FROM acct.journal_line_segment x WHERE x.journal_line_id = t.id AND x.segment_code = s.segment_code)""")
                    .param("sj", copiedFrom.get(i)).param("sn", copied.get(i)[1]).param("tj", target.getId()).param("tn", copied.get(i)[0]).update();
        }
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_LINES_COPIED").object("Journal", target.getPublicId())
                .transactionRef(String.join(", ", sources.values().stream().map(s -> s.getJournalNo() == null ? s.getPublicId().toString() : s.getJournalNo()).toList()))
                .after(Map.of("lines", copied.size(), "into", in.intoDraft() == null ? "new draft" : "existing draft")).build());
        return view(target);
    }

    private void recordCopy(long journalId, Integer lineNo, long sourceJournalId, Integer sourceLineNo) {
        jdbc.sql("""
                INSERT INTO acct.journal_copy_source (journal_id, line_no, source_journal_id, source_line_no, copied_by, copied_at)
                VALUES (:j, :l, :s, :sl, :by, :at)""").param("j", journalId)
                .param("l", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.INTEGER, lineNo)).param("s", sourceJournalId)
                .param("sl", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.INTEGER, sourceLineNo))
                .param("by", currentUser.requireId()).param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC)).update();
    }

    /**
     * Checks a journal as typed, without saving it (TOR 4.2-4.4): every field and line against the chart, the funds,
     * the offices and the acceptable values; debits equal to credits, in total and per fund; an open period; and the
     * user-defined rules. Every reason is returned at once, each with the field or line it concerns.
     */
    @Transactional(readOnly = true)
    public List<DomainException.Violation> check(JournalInput in) {
        access.requireAny(CREATE);
        var problems = new ArrayList<DomainException.Violation>();
        if (in == null) {
            return List.of(new DomainException.Violation("", "REQUIRED", "Enter the journal"));
        }
        headerProblems(in, problems);
        var date = in.postingDate() == null ? clock.today() : in.postingDate();
        var given = in.lines() == null ? List.<LineInput>of() : in.lines();
        var lines = resolveLines(date, given, problems);
        if (lines.size() == given.size() && in.postingDate() != null) {
            var j = new Journal(Journal.Type.MANUAL, MODULE, null, in.documentDate() == null ? in.postingDate() : in.documentDate(), in.postingDate(),
                    Boolean.TRUE.equals(in.adjustment()), in.description() == null ? "" : in.description().trim(), currentUser.requireId(), clock.now(), null);
            lines.forEach(j::addLine);
            problems.addAll(submissionProblems(j));
        } else {
            // some lines could not be read: still say whether what was typed balances
            var d = given.stream().map(l -> l.debit() == null ? BigDecimal.ZERO : l.debit()).reduce(BigDecimal.ZERO, BigDecimal::add);
            var c = given.stream().map(l -> l.credit() == null ? BigDecimal.ZERO : l.credit()).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (given.size() < 2) {
                problems.add(new DomainException.Violation("lines", "MIN_LINES", "A journal needs at least two lines"));
            }
            if (d.compareTo(c) != 0) {
                problems.add(new DomainException.Violation("lines", "UNBALANCED", "Debits (" + d.toPlainString() + ") and credits ("
                        + c.toPlainString() + ") are not equal"));
            }
            if (in.postingDate() != null) {
                problems.addAll(periodProblems(in.postingDate(), Boolean.TRUE.equals(in.adjustment())));
            }
        }
        return problems;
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
        access.requireAny(REVERSE);
        var original = journals.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Journal"));
        scope.requireAllLines(original, REVERSE);
        if (original.getType() == Journal.Type.SYSTEM) {
            throw new Errors.RuleViolation("REVERSE_AT_SOURCE", "This journal was posted by " + original.getSourceModule()
                    + "; reverse it by cancelling its source document there, so the subledger stays in step");
        }
        var rev = posting.newReversal(original, date, reason, MODULE, currentUser.requireId());
        return view(submitReversal(original, rev, reason));
    }

    /**
     * Checks a built reversal as at its date (posting rules and an open period, TOR 4.6), saves it and sends it for
     * approval by someone other than its preparer. Used by a requested reversal and by an accrual's auto-reversal that
     * is cleared by approval (TOR 4.7).
     */
    Journal submitReversal(Journal original, Journal rev, String reason) {
        var problems = new ArrayList<>(JournalRules.check(posting.ruleLines(rev)));
        problems.addAll(periodProblems(rev.getPostingDate(), rev.isAdjustment()));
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
        return rev;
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
        access.requireAny(READ);
        var j = load(id);
        scope.requireVisible(j, READ);
        var v = view(j);
        if (j.getStatus() == Journal.Status.DRAFT) {
            return withProblems(v, submissionProblems(j)); // live check while preparing (TOR 4.4)
        }
        return v;
    }

    @Transactional(readOnly = true)
    public List<JournalSummary> search(SearchFilter f) {
        var visible = access.requireAny(READ);
        var params = new HashMap<String, Object>();
        var where = where(f, params) + scope.journals(visible, "j", params);
        return jdbc.sql("SELECT TOP (" + SEARCH_LIMIT + ") " + SUMMARY_COLUMNS + " FROM acct.journal j WHERE 1 = 1" + where + " ORDER BY j.posting_date DESC, j.id DESC").params(params).query(this::summary).list();
    }

    /** Sort keys of {@link #searchPage} and their columns. */
    static final Map<String, String> SORTABLE = Map.of("postingDate", "j.posting_date", "journalNo", "j.journal_no", "amount", "j.total_debit",
            "status", "j.status", "type", "j.journal_type", "preparedAt", "j.prepared_at",
            "documentDate", "j.document_date", "postedAt", "j.posted_at");

    /** One page of the search, sorted in the database (MP 17-03). */
    @Transactional(readOnly = true)
    public ph.gov.pcso.fas.shared.web.PageView<JournalSummary> searchPage(SearchFilter f, ph.gov.pcso.fas.shared.web.PageView.Request page) {
        var visible = access.requireAny(READ);
        var params = new HashMap<String, Object>();
        var where = where(f, params) + scope.journals(visible, "j", params);
        var total = jdbc.sql("SELECT COUNT(*) FROM acct.journal j WHERE 1 = 1" + where).params(params).query(Long.class).single();
        params.put("offset", page.offset());
        params.put("size", page.size());
        var rows = jdbc.sql("SELECT " + SUMMARY_COLUMNS + " FROM acct.journal j WHERE 1 = 1" + where + " ORDER BY " + page.column() + (page.descending() ? " DESC" : " ASC") + ", j.id" + (page.descending() ? " DESC" : " ASC")
                + " OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY").params(params).query(this::summary).list();
        return page.of(rows, total);
    }

    private JournalSummary summary(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new JournalSummary(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getObject(6, LocalDate.class), rs.getString(7), rs.getBigDecimal(8), instant(rs, 9),
                rs.getObject(10, LocalDate.class), rs.getString(11), rs.getString(12), instant(rs, 13), instant(rs, 14), rs.getString(15), rs.getString(16));
    }

    /** A DATETIME2 column kept in UTC (as Hibernate writes Instants), read whatever the JVM's time zone. */
    private static java.time.Instant instant(java.sql.ResultSet rs, int column) throws java.sql.SQLException {
        var t = rs.getTimestamp(column, java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")));
        return t == null ? null : t.toInstant();
    }

    private String where(SearchFilter f, Map<String, Object> params) {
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
        if (f.documentFrom() != null) {
            sql.append(" AND j.document_date >= :docFrom");
            params.put("docFrom", f.documentFrom());
        }
        if (f.documentTo() != null) {
            sql.append(" AND j.document_date <= :docTo");
            params.put("docTo", f.documentTo());
        }
        if (f.entryKind() != null && !f.entryKind().isBlank()) { // REGULAR, ADJUSTING or CLOSING (TOR 2.1.1)
            sql.append(" AND j.entry_kind = :entryKind");
            params.put("entryKind", f.entryKind().trim().toUpperCase(java.util.Locale.ROOT));
        }
        if (f.tag() != null && !f.tag().isBlank()) { // a PAS 8 / audit tag, or ANY for every tagged journal
            var tag = f.tag().trim().toUpperCase(java.util.Locale.ROOT);
            sql.append("ANY".equals(tag) ? " AND EXISTS (SELECT 1 FROM acct.journal_tag tt WHERE tt.journal_id = j.id)"
                    : " AND EXISTS (SELECT 1 FROM acct.journal_tag tt WHERE tt.journal_id = j.id AND tt.kind = :tagKind)");
            if (!"ANY".equals(tag)) {
                params.put("tagKind", tag);
            }
        }
        if (f.fundCode() != null && !f.fundCode().isBlank()) {
            sql.append(" AND EXISTS (SELECT 1 FROM acct.journal_line fl WHERE fl.journal_id = j.id AND fl.fund_code = :fund)");
            params.put("fund", f.fundCode().trim().toUpperCase());
        }
        if (f.orgUnitId() != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM acct.journal_line ol JOIN org.org_unit ou ON ou.id = ol.org_unit_id"
                    + " WHERE ol.journal_id = j.id AND ou.public_id = :office)");
            params.put("office", f.orgUnitId());
        }
        if (f.dimensionUnitId() != null) {
            // the offices under a sector, region, branch … as the structure stood on the "to" date or stands now (TOR 1.2, 1.4)
            var by = dimensions.filter(f.dimensionUnitId(), f.dimensionAsOf(), f.to());
            sql.append(" AND EXISTS (SELECT 1 FROM acct.journal_line dl WHERE dl.journal_id = j.id AND dl.org_unit_id IN (:dimUnits))");
            params.put("dimUnits", by.sqlUnits());
        }
        if (f.preparedBy() != null && !f.preparedBy().isBlank()) {
            sql.append(" AND EXISTS (SELECT 1 FROM iam.v_user pu WHERE pu.id IN (j.prepared_by, j.source_prepared_by)"
                    + " AND pu.display_name LIKE :preparer ESCAPE '\\')");
            params.put("preparer", "%" + likeEscape(f.preparedBy().trim()) + "%");
        }
        if (f.approvedBy() != null && !f.approvedBy().isBlank()) {
            sql.append(" AND EXISTS (SELECT 1 FROM iam.v_user au WHERE au.id IN (j.approved_by, j.source_approved_by)"
                    + " AND au.display_name LIKE :approver ESCAPE '\\')");
            params.put("approver", "%" + likeEscape(f.approvedBy().trim()) + "%");
        }
        return sql.toString();
    }

    // --- helpers ---

    private Journal load(UUID id) {
        return journals.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Journal"));
    }

    private Journal ownDraft(UUID id) {
        access.requireAny(CREATE);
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
        headerProblems(in, problems);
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

    /** The header fields' acceptable values (TOR 4.2). */
    private void headerProblems(JournalInput in, List<DomainException.Violation> problems) {
        if (in.postingDate() == null) {
            problems.add(new DomainException.Violation("postingDate", "REQUIRED", "A posting date is required"));
        }
        if (in.description() == null || in.description().isBlank() || in.description().length() > 2000) {
            problems.add(new DomainException.Violation("description", "REQUIRED", "A description of up to 2,000 characters is required"));
        }
        if (in.autoReverseOn() != null && in.postingDate() != null && !in.autoReverseOn().isAfter(in.postingDate())) {
            problems.add(new DomainException.Violation("autoReverseOn", "INVALID_DATE", "The auto-reversal date must be after the posting date"));
        }
        if (in.autoReverseMode() != null && !in.autoReverseMode().isBlank() && !AUTO_REVERSE_MODES.contains(in.autoReverseMode())) {
            problems.add(new DomainException.Violation("autoReverseMode", "INVALID_VALUE",
                    "Choose whether the reversal posts on its date or goes for approval then"));
        }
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
        // a template may only charge the preparer's own offices and funds (Inc 163)
        lines.stream().map(l -> AccessGuard.Scope.of(l.getOrgUnitId(), l.getFundCode())).distinct()
                .forEach(sc -> access.require(CREATE, sc));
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
            var subledgerType = lineFieldProblems(i, l, account.map(ChartService.Resolved::version).orElse(null), problems);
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
                        debit, credit, subledgerType, blankToNull(l.subledgerRef()));
                var unlisted = posting.unlistedSegments(l.segments());
                if (!unlisted.isEmpty()) {
                    for (var m : unlisted) {
                        problems.add(new DomainException.Violation(at + ".segments", "SEGMENT_VALUE_NOT_LISTED", "Line " + (i + 1) + ": " + m));
                    }
                    continue;
                }
                line.segments(CoaSegmentService.normalize(l.segments())); // checked with the other posting rules (TOR 3.6)
                if (rate != null) {
                    line.foreign(currency, l.foreignDebit() == null ? BigDecimal.ZERO : l.foreignDebit(),
                            l.foreignCredit() == null ? BigDecimal.ZERO : l.foreignCredit(), rate.rate());
                }
                lines.add(line);
            }
        }
        return lines;
    }

    /**
     * The acceptable values of a line's own fields (TOR 4.2): lengths that fit the books, and the subsidiary ledger of a
     * control account as the chart defines it (a blank one is taken from the account; another one is refused). Returns
     * the subsidiary ledger type to keep on the line.
     */
    static String lineFieldProblems(int i, LineInput l, AccountVersion account, List<DomainException.Violation> problems) {
        var at = "lines[" + i + "]";
        if (l.description() != null && l.description().trim().length() > 1000) {
            problems.add(new DomainException.Violation(at + ".description", "TOO_LONG", "Line " + (i + 1) + ": particulars of up to 1,000 characters"));
        }
        if (l.subledgerRef() != null && l.subledgerRef().trim().length() > 100) {
            problems.add(new DomainException.Violation(at + ".subledgerRef", "TOO_LONG", "Line " + (i + 1) + ": a subsidiary ledger reference of up to 100 characters"));
        }
        var given = blankToNull(l.subledgerType());
        if (account == null || !account.isControlAccount() || account.getSubledgerType() == null) {
            if (given != null && given.length() > 30) {
                problems.add(new DomainException.Violation(at + ".subledgerType", "TOO_LONG", "Line " + (i + 1) + ": a subsidiary ledger of up to 30 characters"));
            }
            return given;
        }
        if (given != null && !given.equalsIgnoreCase(account.getSubledgerType())) {
            problems.add(new DomainException.Violation(at + ".subledgerType", "SUBLEDGER_TYPE_MISMATCH", "Line " + (i + 1) + ": this control account is kept in the "
                    + readable(account.getSubledgerType()) + " subsidiary ledger, not " + readable(given)));
        }
        return account.getSubledgerType();
    }

    static String readable(String code) {
        var s = code.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** The preparer must hold the create permission for every org unit the journal touches (F §2 data scope). */
    private void requireUnitScopes(Journal j) {
        // each line's office and fund, so a fund-limited grant is checked too (Inc 163)
        j.getLines().stream().map(l -> AccessGuard.Scope.of(l.getOrgUnitId(), l.getFundCode())).distinct()
                .forEach(sc -> access.require(CREATE, sc));
    }

    static final String MANUAL_CONTROL = "acct:control_account:manual_adjust";

    /** Everything that would stop posting, checked now so the preparer can fix it before it reaches an approver. */
    private List<DomainException.Violation> submissionProblems(Journal j) {
        var ruleLines = posting.ruleLines(j);
        var problems = new ArrayList<>(JournalRules.check(ruleLines));
        problems.addAll(posting.segmentProblems(j)); // segment value lists and account-segment rules (TOR 3.6)
        // Control accounts are kept by their subledgers; a manual line there needs the adjustment permission (G §5).
        if (j.getType() == Journal.Type.MANUAL && !access.can(MANUAL_CONTROL, AccessGuard.Scope.ANY)) {
            ruleLines.stream().filter(l -> l.account() != null && l.account().control()).forEach(l -> problems.add(
                    new DomainException.Violation("lines", "CONTROL_ACCOUNT", "Line " + l.lineNo() + ": " + l.accountCode()
                            + " is a control account kept by its subledger; manual entries need " + MANUAL_CONTROL)));
        }
        problems.addAll(periodProblems(j.getPostingDate(), j.isAdjustment()));
        if (j.getType() == Journal.Type.MANUAL) {
            problems.addAll(validation.check(JournalValidationTarget.CODE, j.getPostingDate(), subject(j)));
        }
        return problems;
    }

    /** Whether a period open for entries covers the date (TOR 4.2, 4.4): none, or one not yet open or hard-closed. */
    List<DomainException.Violation> periodProblems(LocalDate date, boolean adjustment) {
        var period = date == null ? java.util.Optional.<AccountingPeriod>empty() : periods.target(date, adjustment);
        if (period.isEmpty()) {
            return List.of(new DomainException.Violation("postingDate", "NO_PERIOD", "No " + (adjustment ? "adjustment " : "")
                    + "period covers " + date));
        }
        var status = period.get().getStatus();
        if (status == AccountingPeriod.Status.HARD_CLOSED || status == AccountingPeriod.Status.FUTURE) {
            return List.of(new DomainException.Violation("postingDate", "PERIOD_NOT_OPEN", period.get().getName() + " is "
                    + (status == AccountingPeriod.Status.FUTURE ? "not open yet" : "closed")));
        }
        return List.of();
    }

    /** The journal as user-defined validation rules see it (TOR 1.12, 2.1.11, 2.1.12), the same for uploads and the API. */
    private DataValidation.Subject subject(Journal j) {
        return ruleSubjects.subject(j);
    }

    private JournalRuleSubjects ruleSubjects;

    @org.springframework.beans.factory.annotation.Autowired
    void journalRuleSubjects(JournalRuleSubjects ruleSubjects) {
        this.ruleSubjects = ruleSubjects;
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
                    l.getFcDebit(), l.getFcCredit(), l.getFxRate() == null ? null : CostAllocationService.plain(l.getFxRate()),
                    new java.util.TreeMap<>(l.getSegments()));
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
                sources, List.of(), j.getApprovedAt(), name(j.getSourcePreparedBy()), j.getSourcePreparedAt(), name(j.getSourceApprovedBy()),
                j.getSourceApprovedAt(), j.getEntryKind(), j.getId() == null ? null : jdbc.sql("SELECT TOP 1 kind FROM acct.journal_tag WHERE journal_id = :id")
                        .param("id", j.getId()).query(String.class).optional().orElse(null));
    }

    private static JournalView withProblems(JournalView v, List<DomainException.Violation> p) {
        return new JournalView(v.id(), v.journalNo(), v.type(), v.status(), v.sourceModule(), v.sourceRef(), v.documentDate(),
                v.postingDate(), v.adjustment(), v.periodName(), v.description(), v.currency(), v.totalDebit(), v.totalCredit(),
                v.preparedBy(), v.preparedAt(), v.approvedBy(), v.postedAt(), v.reversalOf(), v.reversalOfNo(), v.reversedBy(),
                v.reversedByNo(), v.autoReverseOn(), v.decisionReason(), v.preparedByMe(), v.lines(), v.sources(), p, v.approvedAt(),
                v.sourcePreparedBy(), v.sourcePreparedAt(), v.sourceApprovedBy(), v.sourceApprovedAt(), v.entryKind(), v.tag());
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
