package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.PeriodCloseCheck;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.integrity.PostedSources;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Closing controls (TOR 5.1-5.3): the purpose of each adjustment period, soft close by module (a subledger closed for a
 * month while the ledger stays open for adjustments), the closing checklist run before every soft or hard close with
 * its overrides kept, the close and reopen history, and postings moved out of a closed month under the approved
 * setting {@value #CLOSED_PERIOD_KEY}.
 */
@Service
class PeriodCloseService {

    static final String OVERRIDE = "acct:period:close_override";
    static final String CLOSED_PERIOD_KEY = "accounting.closed-period-posting";
    static final String NEXT_OPEN_PERIOD = "NEXT_OPEN_PERIOD";
    static final String REFUSE = "REFUSE";

    /** The modules that post to the ledger, by the source module their journals carry, with their names. */
    static final Map<String, String> MODULES;

    static {
        var m = new LinkedHashMap<String, String>();
        m.put("accountspayable", "Accounts payable");
        m.put("accountsreceivable", "Accounts receivable");
        m.put("billing", "Billing and e-invoicing");
        m.put("cashmanagement", "Cash management (collections, deposits, petty cash, transfers)");
        m.put("checkmanagement", "Check management");
        m.put("bankreconciliation", "Bank reconciliation");
        m.put("revenueallocation", "Revenue allocation");
        m.put("inventory", "Inventory");
        m.put("fixedassets", "Property, plant and equipment");
        m.put("procurement", "Procurement");
        m.put("financialreporting", "Financial reporting (PFRS valuations)");
        m.put("integration", "Interfaces with other systems");
        MODULES = java.util.Collections.unmodifiableMap(m);
    }

    private final AccountingPeriodRepository periods;
    private final FiscalYearRepository years;
    private final ObjectProvider<PeriodCloseCheck> checks;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    PeriodCloseService(AccountingPeriodRepository periods, FiscalYearRepository years, ObjectProvider<PeriodCloseCheck> checks, ConfigLookup config,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, JdbcClient jdbc) {
        this.periods = periods;
        this.years = years;
        this.checks = checks;
        this.config = config;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    static String moduleName(String module) {
        return MODULES.getOrDefault(module, module);
    }

    // --- purpose of a period (TOR 5.1) ---

    /** The default purpose of adjustment period {@code a} of {@code n}. */
    static String defaultPurpose(int a, int n) {
        if (a == 1) {
            return "Year-end adjustments (accruals, depreciation, valuations)";
        }
        if (a == 2) {
            return "COA audit adjustments after the Annual Audit Report";
        }
        return a == n ? "Closing entries and final audit adjustments" : "Further audit adjustments";
    }

    void setPurpose(long periodId, String purpose) {
        jdbc.sql("UPDATE acct.accounting_period SET purpose = :p WHERE id = :id").param("p", purpose).param("id", periodId).update();
    }

    String purpose(long periodId) {
        return jdbc.sql("SELECT purpose FROM acct.accounting_period WHERE id = :id").param("id", periodId).query(String.class).optional().orElse(null);
    }

    @Transactional
    public void changePurpose(UUID periodId, String purpose, String reason) {
        access.require(PeriodService.MANAGE);
        requireReason(reason);
        var p = periods.findByPublicId(periodId).orElseThrow(() -> new Errors.NotFound("Period"));
        if (p.getStatus() == AccountingPeriod.Status.HARD_CLOSED) {
            throw new Errors.Conflict("PERIOD_HARD_CLOSED", p.getName() + " is hard-closed");
        }
        var text = purpose == null || purpose.isBlank() ? null : purpose.trim();
        var before = purpose(p.getId());
        setPurpose(p.getId(), text);
        audit.record(AuditEntry.of("accounting", "period", "PERIOD_PURPOSE_CHANGED").object("AccountingPeriod", p.getName())
                .reason(reason).before(before == null ? "" : before).after(text == null ? "" : text).build());
    }

    // --- soft close by module (TOR 5.2) ---

    boolean moduleClosed(long periodId, String module) {
        return jdbc.sql("SELECT COUNT(*) FROM acct.period_module_close WHERE period_id = :p AND module = :m AND reopened_at IS NULL")
                .param("p", periodId).param("m", module).query(Long.class).single() > 0;
    }

    List<String> closedModuleNames(long periodId) {
        return jdbc.sql("SELECT module FROM acct.period_module_close WHERE period_id = :p AND reopened_at IS NULL ORDER BY module")
                .param("p", periodId).query(String.class).list().stream().map(PeriodCloseService::moduleName).toList();
    }

    record ModuleOption(String code, String name) {
    }

    List<ModuleOption> modules() {
        access.require(PeriodService.READ);
        return MODULES.entrySet().stream().map(e -> new ModuleOption(e.getKey(), e.getValue())).toList();
    }

    /** Closes a module for an open period: its routine postings stop, general-ledger adjustments go on. */
    @Transactional
    public void closeModule(UUID periodId, String module, String reason) {
        access.require(PeriodService.MANAGE);
        requireReason(reason);
        if (module == null || !MODULES.containsKey(module)) {
            throw new Errors.RuleViolation("UNKNOWN_MODULE", "Choose one of the modules that post to the ledger");
        }
        var p = periods.lockById(periods.findByPublicId(periodId).orElseThrow(() -> new Errors.NotFound("Period")).getId()).orElseThrow();
        if (p.getKind() != AccountingPeriod.Kind.REGULAR || p.getStatus() != AccountingPeriod.Status.OPEN) {
            throw new Errors.Conflict("PERIOD_NOT_OPEN", "A module is closed for an open month; " + p.getName() + " is "
                    + p.getStatus().name().toLowerCase().replace('_', '-'));
        }
        if (moduleClosed(p.getId(), module)) {
            throw new Errors.Conflict("MODULE_CLOSED", moduleName(module) + " is already closed for " + p.getName());
        }
        jdbc.sql("""
                INSERT INTO acct.period_module_close (period_id, module, closed_by, closed_at, reason) VALUES (:p, :m, :by, :at, :r)
                """).param("p", p.getId()).param("m", module).param("by", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).param("r", reason.trim()).update();
        audit.record(AuditEntry.of("accounting", "period", "PERIOD_MODULE_CLOSED").object("AccountingPeriod", p.getName())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).after(moduleName(module)).build());
    }

    @Transactional
    public void reopenModule(UUID periodId, String module, String reason) {
        access.require(PeriodService.MANAGE);
        requireReason(reason);
        var p = periods.lockById(periods.findByPublicId(periodId).orElseThrow(() -> new Errors.NotFound("Period")).getId()).orElseThrow();
        if (p.getStatus() != AccountingPeriod.Status.OPEN) {
            throw new Errors.Conflict("PERIOD_NOT_OPEN", p.getName() + " is not open; reopen the period first");
        }
        var n = jdbc.sql("""
                UPDATE acct.period_module_close SET reopened_by = :by, reopened_at = :at, reopen_reason = :r
                WHERE period_id = :p AND module = :m AND reopened_at IS NULL
                """).param("p", p.getId()).param("m", module).param("by", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).param("r", reason.trim()).update();
        if (n == 0) {
            throw new Errors.Conflict("MODULE_NOT_CLOSED", moduleName(module) + " is not closed for " + p.getName());
        }
        audit.record(AuditEntry.of("accounting", "period", "PERIOD_MODULE_REOPENED").object("AccountingPeriod", p.getName())
                .severity(AuditEntry.Severity.HIGH).reason(reason).after(moduleName(module)).build());
    }

    // --- closing checklist (TOR 5.2) ---

    /**
     * {@code required}: whether a failure stops this close; {@code overridable}: whether it can be closed anyway with a
     * reason (journals still pending never can be at a hard close).
     */
    record ChecklistItem(String code, String name, String status, String detail, boolean required, boolean overridable) {
    }

    record Checklist(UUID periodId, String periodName, String action, List<ChecklistItem> items, boolean ready, boolean canOverride) {
    }

    @Transactional(readOnly = true)
    public Checklist checklist(UUID periodId, AccountingPeriod.Status target) {
        access.require(PeriodService.READ);
        var p = periods.findByPublicId(periodId).orElseThrow(() -> new Errors.NotFound("Period"));
        var items = items(p, target == null ? AccountingPeriod.Status.SOFT_CLOSED : target);
        return new Checklist(p.getPublicId(), p.getName(), (target == null ? AccountingPeriod.Status.SOFT_CLOSED : target).name(), items,
                items.stream().noneMatch(i -> i.required() && "FAIL".equals(i.status())), access.can(OVERRIDE, AccessGuard.Scope.ANY));
    }

    private List<ChecklistItem> items(AccountingPeriod p, AccountingPeriod.Status target) {
        var year = years.findById(p.getFiscalYearId()).orElseThrow();
        var period = new PeriodCloseCheck.Period(year.getYearNo(), p.getPeriodNo(), p.getKind() == AccountingPeriod.Kind.ADJUSTMENT,
                p.getStartDate(), p.getEndDate());
        var out = new ArrayList<ChecklistItem>();
        checks.orderedStream().forEach(c -> c.check(period).forEach(i -> {
            var pendingAtHardClose = AccountingCloseChecks.JOURNALS_PENDING.equals(i.code()) && target == AccountingPeriod.Status.HARD_CLOSED;
            var required = !AccountingCloseChecks.JOURNALS_PENDING.equals(i.code()) || pendingAtHardClose;
            out.add(new ChecklistItem(i.code(), i.name(), i.status().name(), i.detail(), required, !pendingAtHardClose));
        }));
        out.sort(Comparator.comparing(ChecklistItem::name));
        return out;
    }

    /**
     * Runs the checklist for a close as {@code userId}: every required item not met needs an override reason and the
     * override permission; the checklist is then kept with the period, items overridden marked so.
     */
    void enforce(AccountingPeriod p, AccountingPeriod.Status target, Map<String, String> overrides, long userId) {
        var items = items(p, target);
        var unmet = new ArrayList<DomainException.Violation>();
        var canOverride = access.userCan(userId, OVERRIDE, AccessGuard.Scope.ANY);
        for (var i : items) {
            if (!i.required() || !"FAIL".equals(i.status())) {
                continue;
            }
            var why = overrides.get(i.code());
            if (why == null || why.isBlank()) {
                unmet.add(new DomainException.Violation(i.code(), "CHECK_NOT_MET", i.name() + (i.detail() == null ? "" : ": " + i.detail())));
            } else if (!i.overridable()) {
                unmet.add(new DomainException.Violation(i.code(), "CANNOT_OVERRIDE", i.name() + " cannot be overridden at a hard close"));
            } else if (!canOverride) {
                unmet.add(new DomainException.Violation(i.code(), "OVERRIDE_NOT_ALLOWED", "Closing despite “" + i.name()
                        + "” needs the permission to override the closing checklist"));
            }
        }
        if (!unmet.isEmpty()) {
            throw new Errors.RuleViolation("CHECKLIST_NOT_MET", "The closing checklist of " + p.getName() + " is not met: "
                    + String.join("; ", unmet.stream().map(DomainException.Violation::message).toList()), unmet);
        }
        var at = Timestamp.from(clock.now());
        for (var i : items) {
            var overridden = i.required() && "FAIL".equals(i.status());
            jdbc.sql("""
                    INSERT INTO acct.period_close_check (period_id, close_action, check_code, check_name, result, detail, override_reason, checked_by, checked_at)
                    VALUES (:p, :a, :c, :n, :r, :d, :o, :by, :at)
                    """).param("p", p.getId()).param("a", target.name()).param("c", i.code()).param("n", abbreviate(i.name(), 200))
                    .param("r", overridden ? "OVERRIDDEN" : i.status()).param("d", i.detail() == null ? null : abbreviate(i.detail(), 2000))
                    .param("o", overridden ? abbreviate(overrides.get(i.code()).trim(), 1000) : null).param("by", userId).param("at", at).update();
            if (overridden) {
                audit.record(AuditEntry.of("accounting", "period", "CLOSE_CHECK_OVERRIDDEN").object("AccountingPeriod", p.getName())
                        .severity(AuditEntry.Severity.HIGH).reason(overrides.get(i.code())).after(i.name()).build());
            }
        }
    }

    // --- close and reopen history (TOR 5.2) ---

    record HistoryEvent(Instant at, String periodName, String event, String by, String reason, String detail) {
    }

    @Transactional(readOnly = true)
    public List<HistoryEvent> history(int yearNo) {
        access.require(PeriodService.READ);
        var fy = years.findByYearNo(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        var out = new ArrayList<HistoryEvent>();
        jdbc.sql("""
                SELECT h.changed_at, p.name, h.from_status, h.to_status, u.display_name, h.reason
                FROM acct.period_status_history h JOIN acct.accounting_period p ON p.id = h.period_id
                LEFT JOIN iam.fas_user u ON u.id = h.changed_by WHERE p.fiscal_year_id = :fy
                """).param("fy", fy.getId()).query(rs -> {
                    out.add(new HistoryEvent(instant(rs.getTimestamp(1)), rs.getString(2), statusWord(rs.getString(3)) + " → "
                            + statusWord(rs.getString(4)), rs.getString(5), rs.getString(6), null));
                });
        jdbc.sql("""
                SELECT c.closed_at, p.name, c.module, u.display_name, c.reason, c.reopened_at, r.display_name, c.reopen_reason
                FROM acct.period_module_close c JOIN acct.accounting_period p ON p.id = c.period_id
                JOIN iam.fas_user u ON u.id = c.closed_by LEFT JOIN iam.fas_user r ON r.id = c.reopened_by WHERE p.fiscal_year_id = :fy
                """).param("fy", fy.getId()).query(rs -> {
                    var module = moduleName(rs.getString(3));
                    out.add(new HistoryEvent(instant(rs.getTimestamp(1)), rs.getString(2), "Module closed", rs.getString(4), rs.getString(5), module));
                    if (rs.getTimestamp(6) != null) {
                        out.add(new HistoryEvent(instant(rs.getTimestamp(6)), rs.getString(2), "Module reopened", rs.getString(7), rs.getString(8), module));
                    }
                });
        jdbc.sql("""
                SELECT r.requested_at, p.name, q.display_name, r.reason, r.status, r.decided_at, d.display_name
                FROM acct.period_reopen_request r JOIN acct.accounting_period p ON p.id = r.period_id
                JOIN iam.fas_user q ON q.id = r.requested_by LEFT JOIN iam.fas_user d ON d.id = r.decided_by WHERE p.fiscal_year_id = :fy
                """).param("fy", fy.getId()).query(rs -> {
                    out.add(new HistoryEvent(instant(rs.getTimestamp(1)), rs.getString(2), "Reopening requested", rs.getString(3), rs.getString(4), null));
                    if (rs.getTimestamp(6) != null) {
                        var outcome = switch (rs.getString(5)) {
                            case "APPLIED" -> "Reopening approved";
                            case "REJECTED" -> "Reopening rejected";
                            default -> "Reopening withdrawn";
                        };
                        out.add(new HistoryEvent(instant(rs.getTimestamp(6)), rs.getString(2), outcome, rs.getString(7), rs.getString(4), null));
                    }
                });
        jdbc.sql("""
                SELECT c.checked_at, p.name, c.close_action, u.display_name, c.override_reason, c.check_name, c.detail
                FROM acct.period_close_check c JOIN acct.accounting_period p ON p.id = c.period_id
                JOIN iam.fas_user u ON u.id = c.checked_by WHERE p.fiscal_year_id = :fy AND c.result = 'OVERRIDDEN'
                """).param("fy", fy.getId()).query(rs -> {
                    out.add(new HistoryEvent(instant(rs.getTimestamp(1)), rs.getString(2), "Checklist item overridden at " + statusWord(rs.getString(3)).toLowerCase(),
                            rs.getString(4), rs.getString(5), rs.getString(6) + (rs.getString(7) == null ? "" : ": " + rs.getString(7))));
                });
        jdbc.sql("""
                SELECT s.shifted_at, p.name, j.journal_no, s.reason, s.source_module, s.original_date
                FROM acct.posting_date_shift s JOIN acct.journal j ON j.id = s.journal_id JOIN acct.accounting_period p ON p.id = j.period_id
                WHERE p.fiscal_year_id = :fy
                """).param("fy", fy.getId()).query(rs -> {
                    out.add(new HistoryEvent(instant(rs.getTimestamp(1)), rs.getString(2), "Posting moved from a closed period", moduleName(rs.getString(5)),
                            rs.getString(4), "Journal " + rs.getString(3) + " (document dated " + rs.getDate(6).toLocalDate() + ")"));
                });
        jdbc.sql("""
                SELECT r.requested_at, q.display_name, r.reason, r.status, r.decided_at, d.display_name
                FROM acct.year_end_request r JOIN iam.fas_user q ON q.id = r.requested_by LEFT JOIN iam.fas_user d ON d.id = r.decided_by
                WHERE r.year_no = :y
                """).param("y", yearNo).query(rs -> {
                    out.add(new HistoryEvent(instant(rs.getTimestamp(1)), "FY " + yearNo, "Year-end closing requested", rs.getString(2), rs.getString(3), null));
                    if (rs.getTimestamp(5) != null) {
                        out.add(new HistoryEvent(instant(rs.getTimestamp(5)), "FY " + yearNo, "APPLIED".equals(rs.getString(4))
                                ? "Closing entries posted" : "Year-end closing not approved", rs.getString(6), rs.getString(3), null));
                    }
                });
        out.sort(Comparator.comparing(HistoryEvent::at).reversed());
        return out;
    }

    private static String statusWord(String status) {
        return switch (status) {
            case "FUTURE" -> "Future";
            case "OPEN" -> "Open";
            case "SOFT_CLOSED" -> "Soft-closed";
            case "HARD_CLOSED" -> "Hard-closed";
            default -> status;
        };
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toLocalDateTime().toInstant(java.time.ZoneOffset.UTC);
    }

    // --- postings dated in a closed period (TOR 5.3) ---

    /** The setting in force on the document's date decides (a change of policy applies to documents dated from then). */
    boolean shiftsToNextOpenPeriod(LocalDate date) {
        return config.effective(CLOSED_PERIOD_KEY, date).map(v -> NEXT_OPEN_PERIOD.equals(v.value().trim())).orElse(false);
    }

    void recordShift(long journalId, String module, LocalDate original, LocalDate posted, String reason, String journalNo) {
        jdbc.sql("""
                INSERT INTO acct.posting_date_shift (journal_id, source_module, original_date, posted_date, reason, shifted_at)
                VALUES (:j, :m, :o, :p, :r, :at)
                """).param("j", journalId).param("m", module).param("o", original).param("p", posted).param("r", abbreviate(reason, 1000))
                .param("at", Timestamp.from(clock.now())).update();
        audit.record(AuditEntry.of("accounting", "journal", "POSTING_DATE_MOVED").object("Journal", journalNo)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).before(original.toString()).after(posted.toString()).build());
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
    }

    static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}

/** Accounting's items of the closing checklist (TOR 5.2). Data checks apply once the period has ended. */
@Component
class AccountingCloseChecks implements PeriodCloseCheck {

    static final String JOURNALS_PENDING = "JOURNALS_PENDING";

    private final JdbcClient jdbc;
    private final BusinessClock clock;
    private final ObjectProvider<PostedSources> sources;
    private final ObjectProvider<SubsidiaryLedger> subledgers;

    AccountingCloseChecks(JdbcClient jdbc, BusinessClock clock, ObjectProvider<PostedSources> sources, ObjectProvider<SubsidiaryLedger> subledgers) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.sources = sources;
        this.subledgers = subledgers;
    }

    @Override
    public List<Item> check(Period p) {
        var out = new ArrayList<Item>();
        var ended = p.endDate().isBefore(clock.today());
        long pending = jdbc.sql("""
                SELECT COUNT(*) FROM acct.journal WHERE status IN ('DRAFT', 'PENDING_APPROVAL') AND adjustment = :adj AND posting_date BETWEEN :s AND :e
                """).param("adj", p.adjustment()).param("s", p.startDate()).param("e", p.endDate()).query(Long.class).single();
        out.add(new Item(JOURNALS_PENDING, "No journal of the period is still a draft or awaiting approval", pending == 0 ? Status.PASS : Status.FAIL,
                pending == 0 ? null : pending + " journal(s) to post, reject or cancel"));
        var dueAccruals = jdbc.sql("""
                SELECT journal_no FROM acct.journal WHERE status = 'POSTED' AND reversed_by_id IS NULL AND auto_reverse_on BETWEEN :s AND :e
                ORDER BY journal_no
                """).param("s", p.startDate()).param("e", p.endDate()).query(String.class).list();
        out.add(new Item("ACCRUALS_REVERSED", "Accruals due for reversal in the period are reversed", dueAccruals.isEmpty() ? Status.PASS : Status.FAIL,
                dueAccruals.isEmpty() ? null : "Not yet reversed: " + list(dueAccruals)));
        if (p.adjustment()) {
            return out;
        }
        if (!ended) {
            for (var c : List.of(new String[] {"POSTING_EXCEPTIONS", "Refused postings of the period are resolved"},
                    new String[] {"SOURCES_POSTED", "Every finalised source document has a posted journal"},
                    new String[] {"SUBLEDGERS_AGREE", "Subsidiary ledgers agree with the general ledger at the period end"},
                    new String[] {"FX_REVALUED", "Foreign-currency balances are revalued at the period end"},
                    new String[] {"ALLOCATIONS_POSTED", "Cost allocation runs of the period are approved and posted"})) {
                out.add(new Item(c[0], c[1], Status.NOT_APPLICABLE, "The period has not ended"));
            }
            return out;
        }
        var refused = jdbc.sql("""
                SELECT CONCAT(COALESCE(source_type, source_module, 'journal'), ' ', COALESCE(source_ref, ''), ' (', rule_code, ')') FROM acct.posting_exception
                WHERE resolved = 0 AND posting_date BETWEEN :s AND :e ORDER BY occurred_at
                """).param("s", p.startDate()).param("e", p.endDate()).query(String.class).list();
        out.add(new Item("POSTING_EXCEPTIONS", "Refused postings of the period are resolved", refused.isEmpty() ? Status.PASS : Status.FAIL,
                refused.isEmpty() ? null : "Open in the posting exceptions log: " + list(refused)));
        var unposted = AccountingChecks.unposted(jdbc, sources.orderedStream().toList());
        out.add(new Item("SOURCES_POSTED", "Every finalised source document has a posted journal", unposted.isEmpty() ? Status.PASS : Status.FAIL,
                unposted.isEmpty() ? null : list(unposted)));
        var differences = new ArrayList<String>();
        subledgers.orderedStream().forEach(s -> {
            for (var b : s.balances(p.endDate())) {
                var book = jdbc.sql("""
                        SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l
                        JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                        WHERE a.code = :code AND l.fund_code = :fund AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d
                        """).param("code", ChartService.normalizeCode(b.accountCode())).param("fund", b.fundCode()).param("d", p.endDate())
                        .query(BigDecimal.class).single();
                if (b.amount().setScale(2, java.math.RoundingMode.HALF_UP).compareTo(book.setScale(2, java.math.RoundingMode.HALF_UP)) != 0) {
                    differences.add(s.name() + ", account " + b.accountCode() + " (" + b.fundCode() + ")");
                }
            }
        });
        out.add(new Item("SUBLEDGERS_AGREE", "Subsidiary ledgers agree with the general ledger at the period end", differences.isEmpty() ? Status.PASS : Status.FAIL,
                differences.isEmpty() ? null : "Differences: " + list(differences)));
        long foreign = jdbc.sql("""
                SELECT COUNT(*) FROM (
                    SELECT l.account_id, l.fc_currency FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                    WHERE l.fc_currency IS NOT NULL AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :e
                    GROUP BY l.account_id, l.fc_currency, l.fund_code HAVING SUM(COALESCE(l.fc_debit, 0) - COALESCE(l.fc_credit, 0)) <> 0) x
                """).param("e", p.endDate()).query(Long.class).single();
        var fxRuns = jdbc.sql("SELECT status FROM acct.fx_revaluation_run WHERE as_of = :e AND status IN ('PENDING', 'POSTED')")
                .param("e", p.endDate()).query(String.class).list();
        Status fx;
        String fxDetail = null;
        if (foreign == 0) {
            fx = Status.NOT_APPLICABLE;
            fxDetail = "No foreign-currency balances";
        } else if (fxRuns.contains("POSTED")) {
            fx = Status.PASS;
        } else {
            fx = Status.FAIL;
            fxDetail = fxRuns.contains("PENDING") ? "The revaluation as of " + p.endDate() + " awaits approval"
                    : foreign + " foreign-currency balance(s) not revalued as of " + p.endDate();
        }
        out.add(new Item("FX_REVALUED", "Foreign-currency balances are revalued at the period end", fx, fxDetail));
        var pendingRuns = jdbc.sql("""
                SELECT r.code FROM acct.allocation_run a JOIN acct.allocation_rule r ON r.id = a.rule_id
                WHERE a.status = 'PENDING' AND a.period_to BETWEEN :s AND :e ORDER BY r.code
                """).param("s", p.startDate()).param("e", p.endDate()).query(String.class).list();
        out.add(new Item("ALLOCATIONS_POSTED", "Cost allocation runs of the period are approved and posted", pendingRuns.isEmpty() ? Status.PASS : Status.FAIL,
                pendingRuns.isEmpty() ? null : "Awaiting approval: " + list(pendingRuns)));
        return out;
    }

    static String list(List<String> items) {
        var shown = items.stream().limit(10).toList();
        return String.join(", ", shown) + (items.size() > 10 ? " and " + (items.size() - 10) + " more" : "");
    }
}

/** Accepts only REFUSE or NEXT_OPEN_PERIOD for {@value PeriodCloseService#CLOSED_PERIOD_KEY}. */
@Component
class ClosedPeriodPostingValidator implements ConfigValueValidator {

    @Override
    public boolean supports(String key) {
        return PeriodCloseService.CLOSED_PERIOD_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var v = value == null ? "" : value.trim();
        return v.equals(PeriodCloseService.REFUSE) || v.equals(PeriodCloseService.NEXT_OPEN_PERIOD) ? List.of()
                : List.of("Enter REFUSE (refuse the document) or NEXT_OPEN_PERIOD (post it to the first open period after)");
    }
}
