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

    private final JournalRepository journals;
    private final ChartService chart;
    private final PeriodService periods;
    private final OrgDirectory org;
    private final NumberingApi numbering;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    PostingService(JournalRepository journals, ChartService chart, PeriodService periods, OrgDirectory org,
            NumberingApi numbering, BusinessClock clock, AuditTrail audit, JdbcClient jdbc) {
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
        if (r.idempotencyKey() != null) {
            var existing = journals.findByIdempotencyKey(r.idempotencyKey());
            if (existing.isPresent()) {
                return alreadyPosted(existing.get());
            }
        }
        if (r.sourceType() != null && r.sourceRef() != null && r.event() != null) {
            var linked = jdbc.sql("SELECT journal_id FROM acct.posting_link WHERE source_type = :t AND source_ref = :r AND event = :e")
                    .param("t", r.sourceType()).param("r", r.sourceRef()).param("e", r.event()).query(Long.class).optional();
            if (linked.isPresent()) {
                return alreadyPosted(journals.findById(linked.get()).orElseThrow());
            }
        }
        if (r.sourceModule() == null || r.sourceModule().isBlank() || r.postingDate() == null
                || r.description() == null || r.description().isBlank()) {
            throw new Errors.RuleViolation("INVALID_POSTING", "Source module, posting date and description are required");
        }
        var journal = new Journal(Journal.Type.SYSTEM, r.sourceModule(), r.sourceRef(),
                r.documentDate() == null ? r.postingDate() : r.documentDate(), r.postingDate(), r.adjustment(),
                r.description(), RequestContext.current().actorUserId(), clock.now(), r.idempotencyKey());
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
            journal.addLine(line);
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The journal cannot be posted", problems);
        }
        validate(journal); // before saving: invalid lines (e.g. an unknown fund) would otherwise fail on constraints
        journals.save(journal);
        postJournal(journal, null);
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
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_REVERSED").object("Journal", original.getJournalNo())
                .severity(AuditEntry.Severity.MEDIUM).transactionRef(reversal.getJournalNo()).reason(reversal.getDescription()).build());
    }

    /**
     * Validates and posts a saved journal (draft, pending, or just built). {@code approverUserId} is the person whose
     * approval releases it (null for subledger postings, whose approval is the source document's).
     */
    void postJournal(Journal j, Long approverUserId) {
        if (!"PHP".equals(j.getCurrency())) {
            throw new Errors.RuleViolation("CURRENCY_UNSUPPORTED", "Only PHP journals are supported (CL-013)");
        }
        validate(j);
        var period = periods.lockForPosting(j.getPostingDate(), j.isAdjustment(), j.getType(), approverUserId);
        var allocation = numbering.allocate(SERIES, Map.of(), j.getPostingDate(), "JOURNAL", j.getPublicId().toString());
        j.posted(allocation.number(), period.getId(), approverUserId, clock.now());
        journals.saveAndFlush(j);
        updateBalances(j, period.getId());
        audit.record(AuditEntry.of("accounting", "journal", "JOURNAL_POSTED").object("Journal", j.getJournalNo())
                .transactionRef(j.getSourceModule() + (j.getSourceRef() == null ? "" : ":" + j.getSourceRef()))
                .after(Map.of("journalId", j.getPublicId().toString(), "period", period.getName(),
                        "postingDate", j.getPostingDate().toString(), "totalDebit", j.getTotalDebit().toPlainString(),
                        "totalCredit", j.getTotalCredit().toPlainString(), "type", j.getType().name()))
                .build());
    }

    void validate(Journal j) {
        var problems = JournalRules.check(ruleLines(j));
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("JOURNAL_INVALID", "The journal cannot be posted", problems);
        }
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

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
