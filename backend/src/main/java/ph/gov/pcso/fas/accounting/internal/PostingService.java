package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;

/**
 * The posting engine (G §3): validate → lock period → number → mark posted → update balances → link source → audit,
 * all in the caller's transaction. Nothing else writes {@code acct.gl_balance}.
 *
 * <p>Journal numbers come from the series {@value #SERIES}, which PCSO configures (with an approved format) before
 * the first posting; the series is kept without scope dimensions (it may reset yearly) because one journal can carry
 * several funds.
 */
@Service
class PostingService implements PostingApi {

    static final String SERIES = "JEV";

    /** Segment values and account-segment rules (TOR 3.6), checked with the other posting rules. */
    private CoaSegmentService segments;

    @org.springframework.beans.factory.annotation.Autowired
    void segmentRules(CoaSegmentService segments) {
        this.segments = segments;
    }

    /** Segment/value pairs on no list (see {@link CoaSegmentService#unlisted}). */
    List<String> unlistedSegments(Map<String, String> values) {
        return segments == null ? List.of() : segments.unlisted(values);
    }

    /** The journal as the user-defined validation rules see it (TOR 2.1.11, 2.1.12). */
    private JournalRuleSubjects ruleSubjects;

    @org.springframework.beans.factory.annotation.Autowired
    void journalRuleSubjects(JournalRuleSubjects ruleSubjects) {
        this.ruleSubjects = ruleSubjects;
    }

    /** Which series numbers the journals and the short codes it uses (CL-057). */
    private JevNumbering jevNumbering;

    @org.springframework.beans.factory.annotation.Autowired
    void jevNumbering(JevNumbering jevNumbering) {
        this.jevNumbering = jevNumbering;
    }

    /** Postings moved out of closed months (TOR 5.3). */
    private PeriodCloseService closedPeriods;

    @org.springframework.beans.factory.annotation.Autowired
    void closedPeriods(PeriodCloseService closedPeriods) {
        this.closedPeriods = closedPeriods;
    }

    private final JournalRepository journals;
    private final ChartService chart;
    private final PeriodService periods;
    private final OrgDirectory org;
    private final NumberingApi numbering;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;
    private final PostingExceptions exceptions;
    private final DataValidation validation;
    private final org.springframework.context.ApplicationEventPublisher events;

    PostingService(JournalRepository journals, ChartService chart, PeriodService periods, OrgDirectory org,
            NumberingApi numbering, BusinessClock clock, AuditTrail audit, JdbcClient jdbc, PostingExceptions exceptions,
            DataValidation validation, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.exceptions = exceptions;
        this.validation = validation;
        this.journals = journals;
        this.chart = chart;
        this.periods = periods;
        this.org = org;
        this.numbering = numbering;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    // --- PostingApi (subledgers) ---

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Posted post(PostingRequest r) {
        try {
            return postRequest(r);
        } catch (DomainException e) {
            // TOR 1.5: the refusal is rolled back with the document, so it is kept in a transaction of its own
            exceptions.refused(r, e);
            throw e;
        }
    }

    private Posted postRequest(PostingRequest requested) {
        // TOR 5.3: a document dated in a month that no longer takes it posts to the first open month, if PCSO's setting says so
        var shift = periods.closedPeriodShift(requested.postingDate(), requested.adjustment(), requested.sourceModule());
        var requestedDate = requested.postingDate();
        final var r = shift.isEmpty() ? requested : new PostingRequest(requested.sourceModule(), requested.sourceType(), requested.sourceRef(),
                requested.event(), requested.idempotencyKey(), requested.documentDate() == null ? requested.postingDate() : requested.documentDate(),
                shift.get().date(), requested.adjustment(), requested.description(), requested.lines(), requested.sourceApproval());
        if (r.idempotencyKey() != null) {
            var existing = journals.findByIdempotencyKey(r.idempotencyKey());
            if (existing.isPresent()) {
                return alreadyPosted(existing.get());
            }
        }
        if (r.sourceType() != null && r.sourceRef() != null && r.event() != null) {
            var linked = jdbc.sql("""
                    SELECT l.journal_id, j.idempotency_key, j.journal_no FROM acct.posting_link l JOIN acct.journal j ON j.id = l.journal_id
                    WHERE l.source_type = :t AND l.source_ref = :r AND l.event = :e""")
                    .param("t", r.sourceType()).param("r", r.sourceRef()).param("e", r.event())
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)}).optional();
            if (linked.isPresent()) {
                var existingKey = (String) linked.get()[1];
                if (r.idempotencyKey() != null && existingKey != null && !existingKey.equals(r.idempotencyKey())) {
                    // a different posting under a reference already used: answering with the earlier journal would drop
                    // this one from the ledger while its document counts it as posted, so it is refused instead
                    throw new Errors.Conflict("SOURCE_ALREADY_POSTED", "Journal " + linked.get()[2] + " is already linked to " + r.sourceType()
                            + " " + r.sourceRef() + " (" + r.event() + "); a different posting needs a reference of its own");
                }
                return alreadyPosted(journals.findById((Long) linked.get()[0]).orElseThrow());
            }
        }
        if (r.sourceModule() == null || r.sourceModule().isBlank() || r.postingDate() == null
                || r.description() == null || r.description().isBlank()) {
            throw new Errors.RuleViolation("INVALID_POSTING", "Source module, posting date and description are required");
        }
        var journal = new Journal(Journal.Type.SYSTEM, r.sourceModule(), r.sourceRef(),
                r.documentDate() == null ? r.postingDate() : r.documentDate(), r.postingDate(), r.adjustment(),
                r.description(), RequestContext.current().actorUserId(), clock.now(), r.idempotencyKey());
        if (isPeriodEndAdjustment(r.sourceType())) {
            journal.markEntryKind("ADJUSTING"); // TOR 2.1.1: period-end adjustments are adjusting entries
        }
        if (r.sourceApproval() != null) {
            var a = r.sourceApproval();
            journal.sourceApproval(a.preparedBy(), a.preparedAt(), a.approvedBy(), a.approvedAt());
        }
        var lineNo = 1;
        var problems = new ArrayList<DomainException.Violation>();
        for (var l : r.lines() == null ? List.<Line>of() : r.lines()) {
            var account = chart.resolve(l.accountCode() == null ? "" : l.accountCode(), r.postingDate());
            var unit = l.orgUnitId() == null ? java.util.Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(l.orgUnitId(), r.postingDate());
            if (account.isEmpty() || unit.isEmpty()) {
                problems.add(new DomainException.Violation("lines[" + (lineNo - 1) + "]", account.isEmpty() ? "UNKNOWN_ACCOUNT" : "UNKNOWN_ORG_UNIT",
                        "Line " + lineNo + ": " + (account.isEmpty() ? "account " + l.accountCode() + " does not exist on " + r.postingDate()
                                : "the org unit does not exist on " + r.postingDate())));
                lineNo++;
                continue;
            }
            var line = new JournalLine(lineNo++, account.get().accountId(), l.fundCode(), unit.get().id(), l.description(),
                    zero(l.debit()), zero(l.credit()), l.subledgerType(), l.subledgerRef());
            if (l.foreign() != null) {
                line.foreign(l.foreign().currency(), zero(l.foreign().debit()), zero(l.foreign().credit()), l.foreign().rate());
            }
            line.segments(CoaSegmentService.normalize(l.segments()));
            journal.addLine(line);
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The journal cannot be posted", problems);
        }
        if (r.adjustment() && !isPeriodEndAdjustment(r.sourceType()) && !"accounting".equals(r.sourceModule())) {
            // TOR 5.1: adjustment periods take adjusting, audit-adjustment and closing entries, not a module's transactions
            throw new Errors.RuleViolation("ADJUSTMENT_PERIOD_RESTRICTED", "Only period-end adjustments (accruals, depreciation, valuations, "
                    + "revaluations) post to an adjustment period from a module; this document posts to the month it belongs to");
        }
        // TOR 1.11, 1.12: the user-defined rules for journals posted from other modules
        var offices = (r.lines() == null ? List.<Line>of() : r.lines()).stream()
                .map(l -> l.orgUnitId() == null ? null : org.unitOn(l.orgUnitId(), r.postingDate()).map(OrgDirectory.UnitRef::code).orElse(null)).toList();
        validation.enforce(ModuleJournalValidationTarget.CODE, r.postingDate(), ruleSubjects.subject(r, offices, journal),
                "journal \u201c" + abbreviate(r.description(), 120) + "\u201d");
        validate(journal); // before saving: invalid lines (e.g. an unknown fund) would otherwise fail on constraints
        journals.save(journal);
        postJournal(journal, null, false, r.sourceType());
        if (shift.isPresent()) {
            closedPeriods.recordShift(journal.getId(), r.sourceModule(), requestedDate, shift.get().date(), shift.get().reason(), journal.getJournalNo());
        }
        if (r.sourceType() != null && r.sourceRef() != null && r.event() != null) {
            link(r.sourceType(), r.sourceRef(), r.event(), journal.getId());
        }
        return new Posted(journal.getPublicId(), journal.getJournalNo(), false);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<String> journalNo(UUID journalId) {
        return journalId == null ? java.util.Optional.empty() : journals.findByPublicId(journalId).map(Journal::getJournalNo);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, PostedRef> posted(java.util.Collection<UUID> journalIds) {
        var ids = journalIds == null ? List.<UUID>of() : journalIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        var out = new java.util.HashMap<UUID, PostedRef>();
        for (int i = 0; i < ids.size(); i += 1000) {
            jdbc.sql("SELECT public_id, journal_no, posted_at FROM acct.journal WHERE status IN ('POSTED', 'REVERSED') AND public_id IN (:ids)")
                    .param("ids", ids.subList(i, Math.min(ids.size(), i + 1000))).query(rs -> {
                        var id = rs.getObject(1, UUID.class);
                        var at = rs.getObject(3, java.time.LocalDateTime.class);
                        out.put(id, new PostedRef(id, rs.getString(2), at == null ? null : at.toInstant(java.time.ZoneOffset.UTC)));
                    });
        }
        return out;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Posted reverse(UUID journalId, LocalDate reversalDate, String reason, String sourceModule) {
        var original = journals.lockByPublicId(journalId).orElseThrow(() -> new Errors.NotFound("Journal"));
        var live = journals.findLiveReversal(original.getId());
        if (live.isPresent() && live.get().getStatus() == Journal.Status.POSTED) {
            return alreadyPosted(live.get());
        }
        var reversal = newReversal(original, reversalDate, reason, sourceModule, RequestContext.current().actorUserId());
        journals.save(reversal);
        postReversal(reversal, original, null);
        return new Posted(reversal.getPublicId(), reversal.getJournalNo(), false);
    }

    private Posted alreadyPosted(Journal j) {
        if (j.getStatus() != Journal.Status.POSTED && j.getStatus() != Journal.Status.REVERSED) {
            throw new Errors.Conflict("POSTING_IN_PROGRESS", "A journal for this source exists but is " + j.getStatus());
        }
        return new Posted(j.getPublicId(), j.getJournalNo(), true);
    }

    // --- engine ---

    /** Builds (unsaved) the reversal of a posted journal: same lines with debits and credits swapped (TOR 4.6). */
    Journal newReversal(Journal original, LocalDate date, String reason, String sourceModule, Long preparedBy) {
        if (original.getStatus() != Journal.Status.POSTED) {
            throw new Errors.Conflict("JOURNAL_STATUS", "Only a posted journal can be reversed; this one is " + original.getStatus());
        }
        if (original.getType() == Journal.Type.REVERSAL) {
            throw new Errors.RuleViolation("REVERSAL_OF_REVERSAL", "A reversal cannot itself be reversed; post a new journal");
        }
        if (journals.findLiveReversal(original.getId()).isPresent()) {
            throw new Errors.Conflict("ALREADY_REVERSED", "Journal " + original.getJournalNo() + " already has a reversal");
        }
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required to reverse a journal");
        }
        var d = date == null ? clock.today() : date;
        if (d.isBefore(original.getPostingDate())) {
            throw new Errors.RuleViolation("REVERSAL_DATE", "The reversal cannot be dated before the original (" + original.getPostingDate() + ")");
        }
        var rev = new Journal(Journal.Type.REVERSAL, sourceModule == null ? original.getSourceModule() : sourceModule,
                original.getSourceRef(), d, d, false,
                abbreviate("Reversal of " + original.getJournalNo() + ": " + reason.trim(), 2000), preparedBy, clock.now(), null);
        rev.markReversalOf(original.getId());
        for (var l : original.getLines()) {
            rev.addLine(new JournalLine(l.getLineNo(), l.getAccountId(), l.getFundCode(), l.getOrgUnitId(), l.getDescription(),
                    l.getCredit(), l.getDebit(), l.getSubledgerType(), l.getSubledgerRef()).foreignFrom(l, true));
        }
        return rev;
    }

    /** Posts a saved reversal and marks the original reversed. */
    void postReversal(Journal reversal, Journal original, Long approverUserId) {
        postJournal(reversal, approverUserId);
        original.reversedBy(reversal.getId());
        journals.saveAndFlush(original);
        events.publishEvent(new JournalReversedEvent(original.getId(), reversal.getId()));
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_REVERSED").object("Journal", original.getJournalNo())
                .severity(AuditEntry.Severity.MEDIUM).transactionRef(reversal.getJournalNo()).reason(reversal.getDescription()).build());
    }

    /**
     * Validates and posts a saved journal (draft, pending, or just built). {@code approverUserId} is the person whose
     * approval releases it (null for subledger postings, whose approval is the source document's).
     */
    void postJournal(Journal j, Long approverUserId) {
        postJournal(j, approverUserId, true);
    }

    private void postJournal(Journal j, Long approverUserId, boolean logRefusal) {
        postJournal(j, approverUserId, logRefusal, null);
    }

    /** {@code sourceType}: the type of the document that posts it (a module's posting), for the book its number may show. */
    private void postJournal(Journal j, Long approverUserId, boolean logRefusal, String sourceType) {
        try {
            doPostJournal(j, approverUserId, sourceType);
        } catch (DomainException e) {
            if (logRefusal) {
                exceptions.refused(j, e);
            }
            throw e;
        }
    }

    private void doPostJournal(Journal j, Long approverUserId, String sourceType) {
        if (!"PHP".equals(j.getCurrency())) {
            throw new Errors.RuleViolation("CURRENCY_UNSUPPORTED", "Only PHP journals are supported (CL-013)");
        }
        validate(j);
        var period = periods.lockForPosting(j, approverUserId);
        var jev = jevNumbering == null ? JevNumbering.Settings.DEFAULT : jevNumbering.on(j.getPostingDate());
        var allocation = numbering.allocate(jev.series(), numberScope(j, jev, book(j, sourceType)), j.getPostingDate(), "JOURNAL",
                j.getPublicId().toString());
        j.posted(allocation.number(), period.getId(), approverUserId, clock.now());
        journals.saveAndFlush(j);
        updateBalances(j, period.getId());
        if (period.getKind() == AccountingPeriod.Kind.ADJUSTMENT && !"CLOSING".equals(j.getEntryKind())) {
            // TOR 5.3: a late or audit adjustment to a year already closed is closed again (YearEndService)
            events.publishEvent(new AdjustmentPeriodPosting(j.getId(), period.getFiscalYearId()));
        }
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_POSTED").object("Journal", j.getJournalNo())
                .transactionRef(j.getSourceModule() + (j.getSourceRef() == null ? "" : ":" + j.getSourceRef()))
                .after(Map.of("journalId", j.getPublicId().toString(), "period", period.getName(),
                        "postingDate", j.getPostingDate().toString(), "totalDebit", j.getTotalDebit().toPlainString(),
                        "totalCredit", j.getTotalCredit().toPlainString(), "type", j.getType().name()))
                .build());
    }

    /**
     * The values the JEV series may be kept by (TOR 4.1; GAM: the JEV number carries the fund cluster): {@code FUND}, the
     * journal's fund ({@value #MULTI_FUND} when its lines are in several funds), and {@code TYPE} (manual, imported,
     * system or reversal). PCSO's approved series uses only the dimensions it was defined with; the number is
     * allocated only here, at posting, inside the posting transaction, so drafts never consume one and a failed posting
     * leaves no gap.
     */
    static Map<String, String> numberScope(Journal j) {
        var funds = j.getLines().stream().map(JournalLine::getFundCode).filter(java.util.Objects::nonNull).distinct().toList();
        return Map.of("FUND", funds.size() == 1 ? funds.get(0) : MULTI_FUND, "TYPE", j.getType().name());
    }

    static final String MULTI_FUND = "MULTI";

    /**
     * As {@link #numberScope(Journal)}, with {@code FUNDPREFIX} (the fund's short code) and {@code BOOK} (the code of the
     * book of original entry the journal goes to) for a series PCSO keeps per fund and journal (CL-057).
     */
    static Map<String, String> numberScope(Journal j, JevNumbering.Settings jev, CashJournals.Book book) {
        var scope = new java.util.HashMap<>(numberScope(j));
        scope.put("FUNDPREFIX", jev.prefix(scope.get("FUND")));
        scope.put("BOOK", jev.book(book));
        return scope;
    }

    /** The book of original entry of a journal about to be posted (as {@link BookLedgers} will place it). */
    private CashJournals.Book book(Journal j, String sourceType) {
        var codes = chart.codes(new java.util.HashSet<>(j.getLines().stream().map(JournalLine::getAccountId).toList()));
        var types = new ArrayList<String>();
        if (sourceType != null) {
            types.add(sourceType);
        }
        if (j.getId() != null) {
            types.addAll(jdbc.sql("SELECT source_type FROM acct.posting_link WHERE journal_id = :j").param("j", j.getId()).query(String.class).list());
        }
        return CashJournals.classify(j.getType().name(), j.getSourceModule(), types, j.getLines().stream()
                .map(l -> new CashJournals.Line(codes.getOrDefault(l.getAccountId(), ""), l.getDebit(), l.getCredit())).toList());
    }

    void validate(Journal j) {
        var problems = JournalRules.check(ruleLines(j));
        problems.addAll(segmentProblems(j));
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The journal cannot be posted", problems);
        }
    }

    /**
     * Segment values against their lists and the accounts' segment rules on the posting date (TOR 3.6). Manual and
     * uploaded journals are "entered" (all rules); module postings meet the rules that apply to all journals. A reversal
     * repeats a journal already checked, and the year-end closing entries close accounts, not segments.
     */
    List<DomainException.Violation> segmentProblems(Journal j) {
        if (segments == null || j.getType() == Journal.Type.REVERSAL
                || ("accounting".equals(j.getSourceModule()) && j.getSourceRef() != null && j.getSourceRef().startsWith("FY"))) {
            return new ArrayList<>();
        }
        var codes = chart.codes(new java.util.HashSet<>(j.getLines().stream().map(JournalLine::getAccountId).toList()));
        var lines = j.getLines().stream().map(l -> new CoaSegmentService.LineToCheck(l.getLineNo(), l.getAccountId(),
                codes.getOrDefault(l.getAccountId(), "#" + l.getAccountId()), l.getSegments())).toList();
        return segments.check(j.getPostingDate(), j.getType() == Journal.Type.MANUAL || j.getType() == Journal.Type.IMPORTED, lines);
    }

    /** JournalRules inputs, resolved as of the posting date. */
    List<JournalRules.Line> ruleLines(Journal j) {
        var date = j.getPostingDate();
        var out = new ArrayList<JournalRules.Line>();
        var codes = chart.codes(new java.util.HashSet<>(j.getLines().stream().map(JournalLine::getAccountId).toList()));
        for (var l : j.getLines()) {
            var resolved = chart.resolve(l.getAccountId(), date);
            var unitValid = org.unit(l.getOrgUnitId()).map(u -> org.unitExistsOn(u.publicId(), date)).orElse(false);
            out.add(new JournalRules.Line(l.getLineNo(), codes.getOrDefault(l.getAccountId(), "#" + l.getAccountId()),
                    resolved.map(ChartService.Resolved::state).orElse(null), l.getFundCode(),
                    l.getFundCode() != null && org.fundIsActive(l.getFundCode()), unitValid, l.getDebit(), l.getCredit(),
                    l.getSubledgerRef()));
        }
        return out;
    }

    private void updateBalances(Journal j, long periodId) {
        record Key(long account, String fund, long unit) {
        }
        var sums = new LinkedHashMap<Key, BigDecimal[]>();
        for (var l : j.getLines()) {
            var s = sums.computeIfAbsent(new Key(l.getAccountId(), l.getFundCode(), l.getOrgUnitId()),
                    k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            s[0] = s[0].add(l.getDebit());
            s[1] = s[1].add(l.getCredit());
        }
        // Sorted keys: concurrent postings take row locks in the same order (no deadlock between them).
        sums.entrySet().stream().sorted(java.util.Comparator.comparingLong((Map.Entry<Key, BigDecimal[]> e) -> e.getKey().account())
                        .thenComparing(e -> e.getKey().fund()).thenComparingLong(e -> e.getKey().unit()))
                .forEach(e -> jdbc.sql("""
                        MERGE acct.gl_balance WITH (HOLDLOCK) AS t
                        USING (SELECT :a AS account_id, :f AS fund_code, :u AS org_unit_id, :p AS period_id) AS s
                           ON t.account_id = s.account_id AND t.fund_code = s.fund_code AND t.org_unit_id = s.org_unit_id
                          AND t.period_id = s.period_id
                        WHEN MATCHED THEN UPDATE SET debit_total = t.debit_total + :d, credit_total = t.credit_total + :c
                        WHEN NOT MATCHED THEN INSERT (account_id, fund_code, org_unit_id, period_id, debit_total, credit_total)
                             VALUES (s.account_id, s.fund_code, s.org_unit_id, s.period_id, :d, :c);
                        """).param("a", e.getKey().account()).param("f", e.getKey().fund()).param("u", e.getKey().unit())
                        .param("p", periodId).param("d", amount(e.getValue()[0])).param("c", amount(e.getValue()[1])).update());
    }

    /**
     * Amounts bound as DECIMAL(19,4) whatever their Java scale. Bound untyped, with scales mixed between 0 (zero) and 2
     * or 4, a 299.85 line was once added to the balance as 300.00 (RevenueAndReceivablesIT checks balances against lines).
     */
    private static org.springframework.jdbc.core.SqlParameterValue amount(BigDecimal v) {
        return new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL, 4, v.setScale(4, java.math.RoundingMode.UNNECESSARY));
    }

    void link(String sourceType, String sourceRef, String event, long journalId) {
        jdbc.sql("INSERT INTO acct.posting_link (source_type, source_ref, event, journal_id) VALUES (:t, :r, :e, :j)")
                .param("t", sourceType).param("r", sourceRef).param("e", event).param("j", journalId).update();
    }

    /** Source documents whose journals are period-end adjustments: accruals, deferrals, depreciation, allowances, valuations. */
    static final java.util.Set<String> PERIOD_END_SOURCES = java.util.Set.of("FX_REVALUATION", "ALLOCATION_RUN", "DEPRECIATION", "LEASE_MONTH",
            "EXPENSE_SCHEDULE", "IMPAIRMENT_ALLOWANCE", "IMPAIRMENT", "INVESTMENT_VALUATION", "INCOME_TAX", "WRITE_DOWN", "BANK_RECON_ADJUSTMENT");

    static boolean isPeriodEndAdjustment(String sourceType) {
        return sourceType != null && (PERIOD_END_SOURCES.contains(sourceType) || sourceType.startsWith("PFRS_"));
    }

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
