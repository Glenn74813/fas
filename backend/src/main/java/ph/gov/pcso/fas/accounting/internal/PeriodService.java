package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
 * Fiscal years and accounting periods (TOR 5.1-5.4; G §9). A year has 12 monthly periods plus the approved number of
 * adjustment periods ({@value #ADJUSTMENT_KEY}; 12 + n ≥ 15). Adjustment periods share the date range of the last
 * month. Status runs FUTURE → OPEN → SOFT_CLOSED → HARD_CLOSED; a soft close can be undone by the period manager,
 * while reopening a hard-closed period needs an approved request (G §9, SOD-06).
 */
@Service
class PeriodService {

    static final String READ = "acct:period:read";
    static final String MANAGE = "acct:period:manage";
    static final String POST_SOFT_CLOSED = "acct:period:post_soft_closed";
    static final String WORKFLOW = "ACCT_PERIOD_REOPEN";
    static final String ADJUSTMENT_KEY = "accounting.adjustment-periods";
    static final int MIN_PERIODS = 15;

    private final FiscalYearRepository years;
    private final AccountingPeriodRepository periods;
    private final PeriodReopenRepository reopens;
    private final ConfigLookup config;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    /** The closing checklist, module closes and posting-date setting (TOR 5.2, 5.3). */
    private PeriodCloseService closing;

    @org.springframework.beans.factory.annotation.Autowired
    void closing(PeriodCloseService closing) {
        this.closing = closing;
    }

    PeriodService(FiscalYearRepository years, AccountingPeriodRepository periods, PeriodReopenRepository reopens,
            ConfigLookup config, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit, JdbcClient jdbc) {
        this.years = years;
        this.periods = periods;
        this.reopens = reopens;
        this.config = config;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /**
     * {@code purpose}: what an adjustment period is for (TOR 5.1), e.g. COA audit adjustments; {@code closedModules}: the
     * names of the modules closed for the period while the ledger stays open (TOR 5.2).
     */
    record PeriodView(UUID id, int yearNo, int periodNo, String kind, String name, LocalDate startDate,
            LocalDate endDate, String status, boolean reopenPending, String purpose, List<String> closedModules) {
    }

    /**
     * {@code closedAt}: when the closing entries were posted; {@code stage}: OPEN (months still open), CLOSING_ENTRIES_POSTED
     * (closed, adjustment periods still take late and audit adjustments) or HARD_CLOSED (every period hard-closed).
     */
    record YearView(UUID id, int yearNo, LocalDate startDate, LocalDate endDate, java.time.Instant closedAt,
            List<PeriodView> periods, String stage) {
    }

    @Transactional(readOnly = true)
    public List<YearView> list() {
        access.require(READ);
        return years.findAllByOrderByYearNoDesc().stream().map(this::view).toList();
    }

    /**
     * Creates the fiscal year starting {@code startDate} (default 1 January of {@code yearNo}) with 12 monthly
     * periods and the approved number of adjustment periods. All periods start as FUTURE.
     */
    @Transactional
    public YearView createYear(int yearNo, LocalDate startDate, String reason) {
        access.require(MANAGE);
        if (yearNo < 2000 || yearNo > 2200) {
            throw new Errors.RuleViolation("INVALID_YEAR", "Fiscal year must be between 2000 and 2200");
        }
        if (years.findByYearNo(yearNo).isPresent()) {
            throw new Errors.Conflict("YEAR_EXISTS", "Fiscal year " + yearNo + " already exists");
        }
        var start = startDate == null ? LocalDate.of(yearNo, 1, 1) : startDate;
        if (start.getDayOfMonth() != 1) {
            throw new Errors.RuleViolation("INVALID_START", "A fiscal year starts on the first day of a month");
        }
        var end = start.plusYears(1).minusDays(1);
        if (years.findContaining(start).isPresent() || years.findContaining(end).isPresent()) {
            throw new Errors.Conflict("YEAR_OVERLAP", "The fiscal year would overlap an existing year");
        }
        var adjustments = adjustmentPeriods(start);
        var year = years.save(new FiscalYear(yearNo, start, end, clock.now(), currentUser.requireId()));
        for (int m = 0; m < 12; m++) {
            var ps = start.plusMonths(m);
            var pe = ps.plusMonths(1).minusDays(1);
            periods.save(new AccountingPeriod(year.getId(), m + 1, AccountingPeriod.Kind.REGULAR,
                    ps.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + ps.getYear(), ps, pe));
        }
        var lastMonth = start.plusMonths(11);
        for (int a = 1; a <= adjustments; a++) {
            var adj = periods.save(new AccountingPeriod(year.getId(), 12 + a, AccountingPeriod.Kind.ADJUSTMENT,
                    "Adjustment " + a + " FY" + yearNo, lastMonth, end));
            closing.setPurpose(adj.getId(), PeriodCloseService.defaultPurpose(a, adjustments));
        }
        var view = view(year);
        audit.record(AuditEntry.of("accounting", "period", "FISCAL_YEAR_CREATED").object("FiscalYear", yearNo)
                .reason(reason).after(view).build());
        return view;
    }

    private int adjustmentPeriods(LocalDate on) {
        var value = config.effective(ADJUSTMENT_KEY, on).orElseThrow(() -> new Errors.RuleViolation(
                "ADJUSTMENT_PERIODS_NOT_CONFIGURED", "Approve a value for " + ADJUSTMENT_KEY + " effective " + on
                        + " before creating the fiscal year"));
        int n;
        try {
            n = Integer.parseInt(value.value().trim());
        } catch (NumberFormatException e) {
            throw new Errors.RuleViolation("ADJUSTMENT_PERIODS_INVALID", ADJUSTMENT_KEY + " is not a whole number");
        }
        if (12 + n < MIN_PERIODS || n > 12) {
            throw new Errors.RuleViolation("ADJUSTMENT_PERIODS_INVALID", "12 + " + n + " periods is outside 15-24 (TOR 5.1)");
        }
        return n;
    }

    /** Opens, soft-closes, re-opens a soft close, or hard-closes a period (closing checklist without overrides). */
    @Transactional
    public PeriodView transition(UUID periodId, AccountingPeriod.Status target, String reason) {
        return transition(periodId, target, reason, java.util.Map.of());
    }

    /**
     * As above; a soft or hard close first runs the closing checklist (TOR 5.2): every item not met needs an override
     * reason in {@code overrides} (check code to reason) from someone holding {@value PeriodCloseService#OVERRIDE}, and
     * the checklist as it stood is kept with the period.
     */
    @Transactional
    public PeriodView transition(UUID periodId, AccountingPeriod.Status target, String reason, java.util.Map<String, String> overrides) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var p = periods.findByPublicId(periodId).orElseThrow(() -> new Errors.NotFound("Period"));
        p = periods.lockById(p.getId()).orElseThrow();
        var from = p.getStatus();
        var allowed = switch (from) {
            case FUTURE -> Set.of(AccountingPeriod.Status.OPEN);
            case OPEN -> Set.of(AccountingPeriod.Status.SOFT_CLOSED);
            case SOFT_CLOSED -> Set.of(AccountingPeriod.Status.OPEN, AccountingPeriod.Status.HARD_CLOSED);
            case HARD_CLOSED -> Set.<AccountingPeriod.Status>of();
        };
        if (!allowed.contains(target)) {
            throw new Errors.Conflict("PERIOD_TRANSITION", from == AccountingPeriod.Status.HARD_CLOSED
                    ? "A hard-closed period is reopened only through an approved reopening request"
                    : "Cannot move a period from " + from + " to " + target);
        }
        if (target == AccountingPeriod.Status.HARD_CLOSED) {
            var pending = pendingJournals(p);
            if (pending > 0) {
                throw new Errors.RuleViolation("PENDING_JOURNALS", pending + " journal(s) dated in this period are still "
                        + "draft or awaiting approval; post, reject or cancel them first");
            }
        }
        if (target == AccountingPeriod.Status.SOFT_CLOSED || target == AccountingPeriod.Status.HARD_CLOSED) {
            closing.enforce(p, target, overrides == null ? java.util.Map.of() : overrides, currentUser.requireId());
        }
        move(p, target, reason, currentUser.requireId());
        return periodView(p);
    }

    private long pendingJournals(AccountingPeriod p) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM acct.journal
                WHERE status IN ('DRAFT', 'PENDING_APPROVAL') AND adjustment = :adj AND posting_date BETWEEN :s AND :e
                """).param("adj", p.getKind() == AccountingPeriod.Kind.ADJUSTMENT).param("s", p.getStartDate())
                .param("e", p.getEndDate()).query(Long.class).single();
    }

    private void move(AccountingPeriod p, AccountingPeriod.Status target, String reason, Long by) {
        var from = p.getStatus();
        p.moveTo(target);
        periods.saveAndFlush(p);
        jdbc.sql("""
                INSERT INTO acct.period_status_history (period_id, from_status, to_status, changed_by, changed_at, reason)
                VALUES (:p, :f, :t, :by, :at, :r)
                """).param("p", p.getId()).param("f", from.name()).param("t", target.name()).param("by", by)
                .param("at", java.sql.Timestamp.from(clock.now())).param("r", reason).update();
        audit.record(AuditEntry.of("accounting", "period", "PERIOD_" + target.name()).object("AccountingPeriod", p.getName())
                .severity(target == AccountingPeriod.Status.OPEN && from != AccountingPeriod.Status.FUTURE
                        ? AuditEntry.Severity.HIGH : AuditEntry.Severity.MEDIUM)
                .reason(reason).before(from.name()).after(target.name()).build());
    }

    @Transactional
    public PeriodView requestReopen(UUID periodId, String reason) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the period must be reopened");
        }
        var p = periods.findByPublicId(periodId).orElseThrow(() -> new Errors.NotFound("Period"));
        if (p.getStatus() != AccountingPeriod.Status.HARD_CLOSED) {
            throw new Errors.Conflict("NOT_HARD_CLOSED", "Only a hard-closed period needs a reopening request");
        }
        if (reopens.existsByPeriodIdAndStatus(p.getId(), PeriodReopenRequest.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("REOPEN_PENDING", "A reopening request is already pending");
        }
        var r = reopens.save(new PeriodReopenRequest(p.getId(), currentUser.requireId(), clock.now(), reason.trim()));
        audit.record(AuditEntry.of("accounting", "period", "PERIOD_REOPEN_REQUESTED").object("AccountingPeriod", p.getName())
                .severity(AuditEntry.Severity.HIGH).reason(reason).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, r.getPublicId().toString(), "Reopen " + p.getName(),
                null, null, null, null, Set.of()));
        return periodView(p);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var r = reopens.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var p = periods.lockById(r.getPeriodId()).orElseThrow();
                if (p.getStatus() != AccountingPeriod.Status.HARD_CLOSED) {
                    throw new Errors.Conflict("NOT_HARD_CLOSED", "The period is no longer hard-closed");
                }
                r.decide(PeriodReopenRequest.Status.APPLIED, e.actorUserId(), clock.now());
                move(p, AccountingPeriod.Status.OPEN, "Reopened (approved): " + r.getReason(), e.actorUserId());
            }
            case REJECTED, RETURNED -> r.decide(PeriodReopenRequest.Status.REJECTED, e.actorUserId(), clock.now());
            case CANCELLED -> r.decide(PeriodReopenRequest.Status.WITHDRAWN, null, clock.now());
        }
    }

    /**
     * The period a journal dated {@code date} posts to: the regular period containing it, or for an adjustment the
     * lowest-numbered adjustment period of the year that is not hard-closed.
     */
    Optional<AccountingPeriod> target(LocalDate date, boolean adjustment) {
        var candidates = periods.findContaining(adjustment ? AccountingPeriod.Kind.ADJUSTMENT : AccountingPeriod.Kind.REGULAR, date);
        if (!adjustment) {
            return candidates.stream().findFirst();
        }
        return candidates.stream().filter(p -> p.getStatus() != AccountingPeriod.Status.HARD_CLOSED).findFirst()
                .or(() -> candidates.stream().findFirst());
    }

    /**
     * Locks the target period and checks it accepts this posting. Subledger/system postings need an OPEN period;
     * manual journals and reversals may also post to a SOFT_CLOSED one if the approver holds
     * {@value #POST_SOFT_CLOSED} (G §9).
     */
    AccountingPeriod lockForPosting(LocalDate date, boolean adjustment, Journal.Type type, Long approverUserId) {
        return lockForPosting(date, adjustment, type, approverUserId, null, null);
    }

    /**
     * As above for a journal (TOR 5.1-5.3): once the year's closing entries are posted, only its adjustment periods that
     * are not hard-closed accept entries (late and audit adjustments, which are closed again by a supplementary closing
     * entry); an adjustment period takes only adjusting, audit-adjustment and closing entries, never a module's routine
     * transactions; and a module closed for the period (soft close by module) cannot post to it, while general-ledger
     * adjustments still can.
     */
    AccountingPeriod lockForPosting(Journal j, Long approverUserId) {
        return lockForPosting(j.getPostingDate(), j.isAdjustment(), j.getType(), approverUserId, j.getSourceModule(), j.getEntryKind());
    }

    private AccountingPeriod lockForPosting(LocalDate date, boolean adjustment, Journal.Type type, Long approverUserId, String module,
            String entryKind) {
        var p = target(date, adjustment).orElseThrow(() -> new Errors.RuleViolation("NO_PERIOD",
                "No " + (adjustment ? "adjustment" : "accounting") + " period covers " + date + "; create the fiscal year first"));
        p = periods.lockById(p.getId()).orElseThrow();
        var year = years.findById(p.getFiscalYearId()).orElseThrow();
        if (year.isClosed() && p.getKind() == AccountingPeriod.Kind.REGULAR) {
            throw new Errors.RuleViolation("YEAR_CLOSED", "Fiscal year " + year.getYearNo() + " is closed; post in an open year"
                    + " (late and audit adjustments go to an adjustment period that is not hard-closed)");
        }
        var closingEntry = "CLOSING".equals(entryKind);
        if (p.getKind() == AccountingPeriod.Kind.ADJUSTMENT && type == Journal.Type.SYSTEM && !closingEntry && !"ADJUSTING".equals(entryKind)) {
            throw new Errors.RuleViolation("ADJUSTMENT_PERIOD_RESTRICTED", p.getName() + " takes only adjusting, audit-adjustment and closing "
                    + "entries; a module's transactions post to the month they belong to");
        }
        switch (p.getStatus()) {
            case OPEN -> {
                if (type == Journal.Type.SYSTEM && module != null && !closingEntry && closing.moduleClosed(p.getId(), module)) {
                    throw new Errors.RuleViolation("PERIOD_MODULE_CLOSED", PeriodCloseService.moduleName(module) + " is closed for " + p.getName()
                            + "; only general-ledger adjustments post to it");
                }
                return p;
            }
            case SOFT_CLOSED -> {
                var manual = type == Journal.Type.MANUAL || type == Journal.Type.IMPORTED || type == Journal.Type.REVERSAL || closingEntry;
                if (manual && approverUserId != null
                        && access.userCan(approverUserId, POST_SOFT_CLOSED, AccessGuard.Scope.ANY)) {
                    return p;
                }
                throw new Errors.RuleViolation("PERIOD_SOFT_CLOSED", p.getName() + " is soft-closed: only manual adjustments "
                        + "approved by someone holding " + POST_SOFT_CLOSED + " can post");
            }
            default -> throw new Errors.RuleViolation("PERIOD_CLOSED", p.getName() + " is " + p.getStatus()
                    + "; postings are not accepted");
        }
    }

    /** A module posting moved out of a period that no longer accepts it (TOR 5.3). */
    record Shift(LocalDate date, String reason) {
    }

    /**
     * Where a module's document dated {@code date} posts when its month no longer accepts it (soft- or hard-closed,
     * closed for the module, or its year's closing entries posted): with the approved setting
     * {@value PeriodCloseService#CLOSED_PERIOD_KEY} = NEXT_OPEN_PERIOD, the first day of the first open month after it
     * (the document date is kept); otherwise empty, and the posting is refused as before.
     */
    Optional<Shift> closedPeriodShift(LocalDate date, boolean adjustment, String module) {
        if (date == null || adjustment || !closing.shiftsToNextOpenPeriod(date)) {
            return Optional.empty();
        }
        var p = target(date, false).orElse(null);
        if (p == null) {
            return Optional.empty();
        }
        var why = refusal(p, module);
        if (why == null) {
            return Optional.empty();
        }
        return periods.findAll().stream()
                .filter(q -> q.getKind() == AccountingPeriod.Kind.REGULAR && q.getStartDate().isAfter(p.getEndDate()))
                .sorted(java.util.Comparator.comparing(AccountingPeriod::getStartDate))
                .filter(q -> refusal(q, module) == null && q.getStatus() == AccountingPeriod.Status.OPEN)
                .findFirst()
                .map(q -> new Shift(q.getStartDate(), "Dated " + date + " in " + p.getName() + ", which is " + why + "; posted to " + q.getName()
                        + " under the approved setting on postings dated in a closed period"));
    }

    /** Why a module's routine posting cannot go to a month, or null if it can. */
    private String refusal(AccountingPeriod p, String module) {
        if (years.findById(p.getFiscalYearId()).map(FiscalYear::isClosed).orElse(false)) {
            return "in a closed fiscal year";
        }
        return switch (p.getStatus()) {
            case SOFT_CLOSED -> "soft-closed";
            case HARD_CLOSED -> "hard-closed";
            case FUTURE -> "not open yet";
            case OPEN -> module != null && closing.moduleClosed(p.getId(), module) ? "closed for " + PeriodCloseService.moduleName(module) : null;
        };
    }

    /**
     * Adds adjustment periods to a year that is not hard-closed, up to the number now approved in
     * {@value #ADJUSTMENT_KEY} (TOR 5.1: the period count is a setting changed only with approval).
     */
    @Transactional
    public YearView addAdjustmentPeriods(int yearNo, String reason) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var year = years.findByYearNo(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        var ps = periods.findByFiscalYearIdOrderByPeriodNoAsc(year.getId());
        if (ps.stream().allMatch(p -> p.getStatus() == AccountingPeriod.Status.HARD_CLOSED)) {
            throw new Errors.Conflict("YEAR_HARD_CLOSED", "Fiscal year " + yearNo + " is hard-closed");
        }
        var have = (int) ps.stream().filter(p -> p.getKind() == AccountingPeriod.Kind.ADJUSTMENT).count();
        var approved = adjustmentPeriods(clock.today());
        if (approved <= have) {
            throw new Errors.RuleViolation("NO_MORE_PERIODS", "FY " + yearNo + " already has " + have + " adjustment periods, the number approved ("
                    + approved + "); have a larger number approved first");
        }
        var lastMonth = year.getStartDate().plusMonths(11);
        for (int a = have + 1; a <= approved; a++) {
            var adj = periods.save(new AccountingPeriod(year.getId(), 12 + a, AccountingPeriod.Kind.ADJUSTMENT,
                    "Adjustment " + a + " FY" + yearNo, lastMonth, year.getEndDate()));
            closing.setPurpose(adj.getId(), PeriodCloseService.defaultPurpose(a, approved));
        }
        var view = view(year);
        audit.record(AuditEntry.of("accounting", "period", "ADJUSTMENT_PERIODS_ADDED").object("FiscalYear", yearNo)
                .reason(reason).before(have).after(approved).build());
        return view;
    }

    Optional<FiscalYear> year(int yearNo) {
        return years.findByYearNo(yearNo);
    }

    List<AccountingPeriod> periodsOf(FiscalYear y) {
        return periods.findByFiscalYearIdOrderByPeriodNoAsc(y.getId());
    }

    Optional<AccountingPeriod> byPublicId(UUID id) {
        return periods.findByPublicId(id);
    }

    Optional<AccountingPeriod> byId(long id) {
        return periods.findById(id);
    }

    private YearView view(FiscalYear y) {
        var ps = new ArrayList<PeriodView>();
        periods.findByFiscalYearIdOrderByPeriodNoAsc(y.getId()).forEach(p -> ps.add(periodView(p, y)));
        var stage = ps.stream().allMatch(p -> "HARD_CLOSED".equals(p.status())) ? "HARD_CLOSED"
                : y.isClosed() ? "CLOSING_ENTRIES_POSTED" : "OPEN";
        return new YearView(y.getPublicId(), y.getYearNo(), y.getStartDate(), y.getEndDate(), y.getClosedAt(), ps, stage);
    }

    PeriodView periodView(AccountingPeriod p) {
        return periodView(p, years.findById(p.getFiscalYearId()).orElseThrow());
    }

    private PeriodView periodView(AccountingPeriod p, FiscalYear y) {
        return new PeriodView(p.getPublicId(), y.getYearNo(), p.getPeriodNo(), p.getKind().name(), p.getName(),
                p.getStartDate(), p.getEndDate(), p.getStatus().name(),
                reopens.existsByPeriodIdAndStatus(p.getId(), PeriodReopenRequest.Status.PENDING_APPROVAL), closing.purpose(p.getId()),
                closing.closedModuleNames(p.getId()));
    }
}
