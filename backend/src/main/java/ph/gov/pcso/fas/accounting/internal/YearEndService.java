package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Year-end closing (TOR 5.3, G §9): once every monthly period is hard-closed, an approved request posts one closing
 * journal that brings each income and expense balance (per fund and org unit) to zero against the configured equity
 * account ({@value #EQUITY_KEY}), dated the last day of the year in its first adjustment period that is still open.
 * The year is then closed: nothing more posts to it.
 */
@Service
class YearEndService {

    static final String WORKFLOW = "ACCT_YEAR_END";
    static final String EQUITY_KEY = "accounting.year-end-equity-account";

    private final PeriodService periods;
    private final PostingService posting;
    private final ChartService chart;
    private final JournalRepository journals;
    private final YearEndRequestRepository requests;
    private final FiscalYearRepository years;
    private final ConfigLookup config;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    YearEndService(PeriodService periods, PostingService posting, ChartService chart, JournalRepository journals,
            YearEndRequestRepository requests, FiscalYearRepository years, ConfigLookup config, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, JdbcClient jdbc) {
        this.periods = periods;
        this.posting = posting;
        this.chart = chart;
        this.journals = journals;
        this.requests = requests;
        this.years = years;
        this.config = config;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Transactional
    public UUID request(int yearNo, String reason) {
        access.require(PeriodService.MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var year = periods.year(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        if (requests.existsByYearNoAndStatus(yearNo, YearEndRequest.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("YEAR_END_PENDING", "A year-end closing request for " + yearNo + " is already pending");
        }
        preconditions(year);
        var r = requests.save(new YearEndRequest(yearNo, reason.trim(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("accounting", "period", "YEAR_END_REQUESTED").object("FiscalYear", yearNo)
                .severity(AuditEntry.Severity.HIGH).reason(reason).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, r.getPublicId().toString(), "Close fiscal year " + yearNo,
                null, null, null, null, Set.of()));
        return r.getPublicId();
    }

    /** All monthly periods hard-closed, nothing pending, an open adjustment period, and an approved equity account. */
    private ChartService.Resolved preconditions(FiscalYear year) {
        if (year.isClosed()) {
            throw new Errors.Conflict("YEAR_CLOSED", "Fiscal year " + year.getYearNo() + " is already closed");
        }
        var ps = periods.periodsOf(year);
        var notClosed = ps.stream().filter(p -> p.getKind() == AccountingPeriod.Kind.REGULAR
                && p.getStatus() != AccountingPeriod.Status.HARD_CLOSED).map(AccountingPeriod::getName).toList();
        if (!notClosed.isEmpty()) {
            throw new Errors.RuleViolation("PERIODS_OPEN", "Hard-close every monthly period first: " + String.join(", ", notClosed));
        }
        if (ps.stream().noneMatch(p -> p.getKind() == AccountingPeriod.Kind.ADJUSTMENT && p.getStatus() == AccountingPeriod.Status.OPEN)) {
            throw new Errors.RuleViolation("NO_OPEN_ADJUSTMENT_PERIOD", "Open an adjustment period to receive the closing journal");
        }
        long pending = jdbc.sql("""
                SELECT COUNT(*) FROM acct.journal WHERE status IN ('DRAFT', 'PENDING_APPROVAL') AND posting_date BETWEEN :s AND :e
                """).param("s", year.getStartDate()).param("e", year.getEndDate()).query(Long.class).single();
        if (pending > 0) {
            throw new Errors.RuleViolation("PENDING_JOURNALS", pending + " journal(s) of the year are still draft or pending");
        }
        var code = config.effective(EQUITY_KEY, year.getEndDate()).map(ConfigLookup.Value::value).map(String::trim)
                .orElseThrow(() -> new Errors.RuleViolation("EQUITY_ACCOUNT_NOT_CONFIGURED", "Approve " + EQUITY_KEY
                        + " (the account that receives the year's net result) first"));
        var equity = chart.resolve(ChartService.normalizeCode(code), year.getEndDate()).orElseThrow(() ->
                new Errors.RuleViolation("EQUITY_ACCOUNT_INVALID", "Account " + code + " does not exist on " + year.getEndDate()));
        if (equity.account().getType() != Account.Type.EQUITY || !equity.version().isPostable() || !equity.version().isActive()) {
            throw new Errors.RuleViolation("EQUITY_ACCOUNT_INVALID", "Account " + code + " must be an active, detail EQUITY account");
        }
        return equity;
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var r = requests.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var year = years.findByYearNo(r.getYearNo()).orElseThrow();
                var equity = preconditions(year);
                Long journalId = close(year, equity, r.getRequestedBy(), e.actorUserId());
                year.close(journalId, e.actorUserId(), clock.now());
                years.save(year);
                r.decide(YearEndRequest.Status.APPLIED, e.actorUserId(), clock.now());
                audit.record(AuditEntry.of("accounting", "period", "YEAR_CLOSED").object("FiscalYear", year.getYearNo())
                        .severity(AuditEntry.Severity.HIGH).reason(r.getReason()).build());
            }
            case REJECTED, RETURNED -> r.decide(YearEndRequest.Status.REJECTED, e.actorUserId(), clock.now());
            case CANCELLED -> r.decide(YearEndRequest.Status.WITHDRAWN, null, clock.now());
        }
    }

    /**
     * TOR 5.1, 5.3: an adjustment posted to a year whose closing entries are already posted (a late or COA audit
     * adjustment, in an adjustment period not yet hard-closed) is closed again at once: a supplementary closing entry in
     * the same period brings its income and expense lines to the equity account, so the year's result and the balances
     * carried into the next year stay right. Runs inside the posting transaction.
     */
    @org.springframework.context.event.EventListener
    public void reclose(AdjustmentPeriodPosting e) {
        var year = years.findById(e.fiscalYearId()).orElseThrow();
        if (!year.isClosed()) {
            return;
        }
        var posted = journals.findById(e.journalId()).orElseThrow();
        record Net(long account, String fund, long unit, BigDecimal net) {
        }
        var nets = jdbc.sql("""
                SELECT l.account_id, l.fund_code, l.org_unit_id, SUM(l.debit - l.credit)
                FROM acct.journal_line l JOIN acct.account a ON a.id = l.account_id
                WHERE l.journal_id = :j AND a.account_type IN ('INCOME', 'EXPENSE')
                GROUP BY l.account_id, l.fund_code, l.org_unit_id HAVING SUM(l.debit - l.credit) <> 0
                ORDER BY l.fund_code, l.org_unit_id, l.account_id
                """).param("j", posted.getId()).query((rs, n) -> new Net(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4))).list();
        if (nets.isEmpty()) {
            return;
        }
        var equity = equityAccount(year);
        var end = year.getEndDate();
        var j = new Journal(Journal.Type.SYSTEM, "accounting", "FY" + year.getYearNo(), end, end, true,
                "Supplementary closing of FY " + year.getYearNo() + " after " + posted.getJournalNo() + " to " + equity.account().getCode(),
                posted.getPreparedBy(), clock.now(), "year-end:" + year.getYearNo() + ":" + posted.getJournalNo());
        j.markEntryKind("CLOSING");
        var lineNo = 1;
        var offsets = new LinkedHashMap<String, BigDecimal>();
        for (var b : nets) {
            j.addLine(new JournalLine(lineNo++, b.account(), b.fund(), b.unit(), "Closing", b.net().signum() < 0 ? b.net().negate() : BigDecimal.ZERO,
                    b.net().signum() > 0 ? b.net() : BigDecimal.ZERO, null, null));
            offsets.merge(b.fund() + "|" + b.unit(), b.net(), BigDecimal::add);
        }
        for (Map.Entry<String, BigDecimal> o : offsets.entrySet()) {
            if (o.getValue().signum() == 0) {
                continue;
            }
            var key = o.getKey().split("\\|");
            var net = o.getValue();
            j.addLine(new JournalLine(lineNo++, equity.accountId(), key[0], Long.parseLong(key[1]), "Net effect of " + posted.getJournalNo(),
                    net.signum() > 0 ? net : BigDecimal.ZERO, net.signum() < 0 ? net.negate() : BigDecimal.ZERO, null, null));
        }
        posting.validate(j);
        journals.save(j);
        posting.postJournal(j, posted.getApprovedBy());
        posting.link("YEAR_END", "FY" + year.getYearNo(), "RECLOSE:" + posted.getJournalNo(), j.getId());
        audit.record(AuditEntry.of("accounting", "period", "YEAR_RECLOSED").object("FiscalYear", year.getYearNo())
                .severity(AuditEntry.Severity.HIGH).transactionRef(posted.getJournalNo()).after(j.getJournalNo()).build());
    }

    /** The approved equity account that receives the year's result. */
    private ChartService.Resolved equityAccount(FiscalYear year) {
        var code = config.effective(EQUITY_KEY, year.getEndDate()).map(ConfigLookup.Value::value).map(String::trim)
                .orElseThrow(() -> new Errors.RuleViolation("EQUITY_ACCOUNT_NOT_CONFIGURED", "Approve " + EQUITY_KEY + " first"));
        return chart.resolve(ChartService.normalizeCode(code), year.getEndDate()).orElseThrow(() ->
                new Errors.RuleViolation("EQUITY_ACCOUNT_INVALID", "Account " + code + " does not exist on " + year.getEndDate()));
    }

    /** Posts the closing journal; returns its ID, or null if the year has no income or expense. */
    private Long close(FiscalYear year, ChartService.Resolved equity, long preparer, Long approver) {
        record Balance(long account, String fund, long unit, BigDecimal net) {
        }
        var balances = jdbc.sql("""
                SELECT gb.account_id, gb.fund_code, gb.org_unit_id, SUM(gb.debit_total - gb.credit_total)
                FROM acct.gl_balance gb
                JOIN acct.accounting_period p ON p.id = gb.period_id
                JOIN acct.account a ON a.id = gb.account_id
                WHERE p.fiscal_year_id = :fy AND a.account_type IN ('INCOME', 'EXPENSE')
                GROUP BY gb.account_id, gb.fund_code, gb.org_unit_id
                HAVING SUM(gb.debit_total - gb.credit_total) <> 0
                ORDER BY gb.fund_code, gb.org_unit_id, gb.account_id
                """).param("fy", year.getId()).query((rs, n) -> new Balance(rs.getLong(1), rs.getString(2), rs.getLong(3),
                        rs.getBigDecimal(4))).list();
        if (balances.isEmpty()) {
            return null;
        }
        var end = year.getEndDate();
        var j = new Journal(Journal.Type.SYSTEM, "accounting", "FY" + year.getYearNo(), end, end, true,
                "Year-end closing of FY " + year.getYearNo() + " to " + equity.account().getCode(), preparer, clock.now(),
                "year-end:" + year.getYearNo());
        j.markEntryKind("CLOSING"); // TOR 2.1.1: the closing entry, apart from the adjusting entries of the year
        var lineNo = 1;
        var offsets = new LinkedHashMap<String, BigDecimal>(); // fund|unit -> net moved to equity
        for (var b : balances) {
            j.addLine(new JournalLine(lineNo++, b.account(), b.fund(), b.unit(), "Closing", b.net().signum() < 0 ? b.net().negate()
                    : BigDecimal.ZERO, b.net().signum() > 0 ? b.net() : BigDecimal.ZERO, null, null));
            offsets.merge(b.fund() + "|" + b.unit(), b.net(), BigDecimal::add);
        }
        for (Map.Entry<String, BigDecimal> o : offsets.entrySet()) {
            if (o.getValue().signum() == 0) {
                continue;
            }
            var key = o.getKey().split("\\|");
            var net = o.getValue(); // positive = net expense (a loss): debit equity
            j.addLine(new JournalLine(lineNo++, equity.accountId(), key[0], Long.parseLong(key[1]), "Net result of FY " + year.getYearNo(),
                    net.signum() > 0 ? net : BigDecimal.ZERO, net.signum() < 0 ? net.negate() : BigDecimal.ZERO, null, null));
        }
        posting.validate(j);
        journals.save(j);
        posting.postJournal(j, approver);
        posting.link("YEAR_END", "FY" + year.getYearNo(), "CLOSE", j.getId());
        return j.getId();
    }
}

/** A journal posted to an adjustment period (TOR 5.3): if its year is already closed, it is closed again. */
record AdjustmentPeriodPosting(long journalId, long fiscalYearId) {
}
