package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Schedules of prepaid and accrued expenses (TOR 13.8(3)). A schedule spreads an amount evenly over 1–120 months (the
 * last month takes the rounding):
 * <ul>
 * <li><b>Prepaid</b> (insurance, rent or subscriptions paid in advance): each month Dr the expense, Cr the prepaid asset;
 * what is left is the unexpired prepayment.</li>
 * <li><b>Accrued</b> (services received, not yet billed): each month Dr the expense, Cr the accrued liability; the
 * vouchers that pay it are recorded as settlements, and what is left is the accrued expense still unpaid.</li>
 * </ul>
 * The accountant prepares a schedule and the Chief Accountant approves it; from then on each month's entry posts once
 * the month has ended, by a daily job or on demand, to the month's last day (an entry for a closed period waits and is
 * reported).
 */
@Service
class ExpenseScheduleService {

    static final String MANAGE = "ap:schedule:manage";
    static final String READ = "ap:schedule:read";
    static final String WORKFLOW = "AP_SCHEDULE";

    private final JdbcClient jdbc;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final SupplierDirectory suppliers;
    private final PostingApi posting;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate each;

    ExpenseScheduleService(JdbcClient jdbc, ChartApi chart, OrgDirectory org, SupplierDirectory suppliers, PostingApi posting, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.chart = chart;
        this.org = org;
        this.suppliers = suppliers;
        this.posting = posting;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.each = new TransactionTemplate(txManager);
        this.each.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    record ScheduleInput(String kind, String fundCode, UUID orgUnitId, UUID supplierId, String description, String reference, String balanceAccount,
            String expenseAccount, BigDecimal totalAmount, LocalDate startMonth, int months) {
    }

    record LineView(int periodNo, LocalDate period, BigDecimal amount, UUID journalId) {
    }

    record ScheduleView(UUID id, String kind, String fundCode, String orgUnitCode, String supplierName, String description, String reference,
            String balanceAccount, String expenseAccount, BigDecimal totalAmount, LocalDate startMonth, int months, String status, String decisionReason,
            BigDecimal recognized, BigDecimal settled, BigDecimal balance, List<LineView> lines) {
    }

    record Row(UUID id, String kind, String fundCode, String orgUnitCode, String supplierName, String description, String reference,
            String balanceAccount, String expenseAccount, LocalDate startMonth, int months, BigDecimal totalAmount, BigDecimal recognized,
            BigDecimal toRecognize, BigDecimal settled, BigDecimal balance, LocalDate nextPeriod, String status) {
    }

    /** As of a date, per kind: what is recognized, still to recognize, settled and the balance in the books. */
    record Report(LocalDate asOf, List<Row> prepaid, List<Row> accrued, BigDecimal unexpiredPrepaid, BigDecimal accruedUnpaid) {
    }

    record PostResult(int posted, BigDecimal amount, List<String> waiting) {
    }

    // --- preparation and approval ---

    @Transactional
    public ScheduleView create(ScheduleInput in) {
        access.requireAny(MANAGE);
        var p = new ArrayList<DomainException.Violation>();
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT);
        if (!kind.equals("PREPAID") && !kind.equals("ACCRUED")) {
            p.add(v("kind", "INVALID_KIND", "Choose PREPAID or ACCRUED"));
        }
        var start = in.startMonth() == null ? null : in.startMonth().withDayOfMonth(1);
        if (start == null) {
            p.add(v("startMonth", "REQUIRED", "Give the first month"));
        }
        var date = start == null ? clock.today() : start;
        var fund = in.fundCode() == null ? null : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (fund == null || !org.fundIsActive(fund)) {
            p.add(v("fundCode", "UNKNOWN_FUND", "Choose an active fund"));
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), date);
        if (unit.isEmpty()) {
            p.add(v("orgUnitId", "UNKNOWN_ORG_UNIT", "Choose the office charged"));
        }
        Long supplierId = null;
        if (in.supplierId() != null) {
            var s = suppliers.find(in.supplierId());
            if (s.isEmpty()) {
                p.add(v("supplierId", "UNKNOWN_SUPPLIER", "The supplier does not exist"));
            } else {
                supplierId = s.get().id();
            }
        }
        if (in.description() == null || in.description().isBlank() || in.description().length() > 500) {
            p.add(v("description", "REQUIRED", "Describe the expense (up to 500 characters)"));
        }
        var balanceType = kind.equals("PREPAID") ? "ASSET" : "LIABILITY";
        var balance = account(in.balanceAccount(), date, balanceType, "balanceAccount",
                kind.equals("PREPAID") ? "the prepaid asset account" : "the accrued liability account", p);
        var expense = account(in.expenseAccount(), date, "EXPENSE", "expenseAccount", "the expense account", p);
        if (in.totalAmount() == null || in.totalAmount().signum() <= 0 || in.totalAmount().stripTrailingZeros().scale() > 2) {
            p.add(v("totalAmount", "INVALID_AMOUNT", "A positive amount in centavos"));
        }
        if (in.months() < 1 || in.months() > 120) {
            p.add(v("months", "INVALID_MONTHS", "From 1 to 120 months"));
        }
        if (in.totalAmount() != null && in.months() >= 1 && in.totalAmount().compareTo(BigDecimal.valueOf(in.months(), 2)) < 0) {
            p.add(v("totalAmount", "TOO_SMALL", "At least one centavo a month"));
        }
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_SCHEDULE", "The schedule has errors", p);
        }
        access.require(MANAGE, AccessGuard.Scope.of(unit.get().id(), fund));
        var id = UUID.randomUUID();
        var total = in.totalAmount().setScale(2);
        jdbc.sql("""
                INSERT INTO ap.expense_schedule (public_id, kind, fund_code, org_unit_id, supplier_id, description, reference, balance_account,
                    expense_account, total_amount, start_month, months, status, created_by, created_at, row_version)
                VALUES (:id, :kind, :fund, :unit, :sup, :d, :ref, :bal, :exp, :total, :start, :months, 'PENDING_APPROVAL', :by, :at, 0)
                """).param("id", id).param("kind", kind).param("fund", fund).param("unit", unit.get().id()).param("sup", supplierId)
                .param("d", in.description().trim()).param("ref", blank(in.reference())).param("bal", balance).param("exp", expense).param("total", total)
                .param("start", start).param("months", in.months()).param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        var sid = jdbc.sql("SELECT id FROM ap.expense_schedule WHERE public_id = :id").param("id", id).query(Long.class).single();
        var amounts = split(total, in.months());
        for (int i = 0; i < amounts.size(); i++) {
            jdbc.sql("INSERT INTO ap.expense_schedule_line (schedule_id, period_no, period, amount) VALUES (:s, :n, :p, :a)").param("s", sid)
                    .param("n", i + 1).param("p", start.plusMonths(i)).param("a", amounts.get(i)).update();
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), (kind.equals("PREPAID") ? "Prepaid" : "Accrued") + " expense · "
                + in.description().trim(), total, "PHP", fund, unit.get().id(), Set.of()));
        jdbc.sql("UPDATE ap.expense_schedule SET workflow_instance_id = :wf WHERE id = :s").param("wf", instance).param("s", sid).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "schedule", "SCHEDULE_SUBMITTED").object("ExpenseSchedule", id)
                .after(Map.of("kind", kind, "total", total.toPlainString(), "months", in.months(), "balance", balance, "expense", expense)).build());
        return get(id);
    }

    /** Equal monthly amounts in centavos; the last month takes the remainder. */
    static List<BigDecimal> split(BigDecimal total, int months) {
        var each = total.divide(BigDecimal.valueOf(months), 2, RoundingMode.DOWN);
        var out = new ArrayList<BigDecimal>();
        for (int i = 0; i < months - 1; i++) {
            out.add(each);
        }
        out.add(total.subtract(each.multiply(BigDecimal.valueOf(months - 1))));
        return out;
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var status = e.outcome() == WorkflowEvents.Outcome.APPROVED ? "ACTIVE" : "REJECTED";
        jdbc.sql("""
                UPDATE ap.expense_schedule SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, row_version = row_version + 1
                WHERE public_id = :id AND status = 'PENDING_APPROVAL'""").param("s", status).param("by", e.actorUserId()).param("at", utc(clock.now()))
                .param("why", e.reason()).param("id", UUID.fromString(e.documentRef())).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "schedule", "SCHEDULE_" + e.outcome().name()).object("ExpenseSchedule", e.documentRef())
                .reason(e.reason()).build());
    }

    // --- monthly entries ---

    /** Posts every month of the active schedules that has ended on or before {@code asOf}. */
    public PostResult postDue(LocalDate asOf) {
        var visible = access.requireAny(MANAGE); // a branch posts its own offices' schedules (Inc 165)
        return postEnded(asOf == null ? clock.today() : asOf, visible);
    }

    PostResult postEnded(LocalDate asOf) {
        return postEnded(asOf, DataScope.all());
    }

    private PostResult postEnded(LocalDate asOf, DataScope visible) {
        var f = OfficeFilter.of(visible, "s.org_unit_id", "s.fund_code", "sc");
        // a month is due once it has ended: its first day is at least a month before the day after asOf
        var due = jdbc.sql("""
                SELECT l.id, s.public_id, s.kind, s.fund_code, s.org_unit_id, s.description, s.balance_account, s.expense_account, l.period_no, l.period,
                    l.amount, s.months
                FROM ap.expense_schedule_line l JOIN ap.expense_schedule s ON s.id = l.schedule_id
                WHERE s.status = 'ACTIVE' AND l.journal_id IS NULL AND EOMONTH(l.period) <= :asOf AND\s""" + f.sql() + """
                ORDER BY l.period, s.id, l.period_no""").params(f.params()).param("asOf", asOf)
                .query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getLong(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9), rs.getObject(10, LocalDate.class), rs.getBigDecimal(11), rs.getInt(12)})
                .list();
        int posted = 0;
        var amount = BigDecimal.ZERO;
        var waiting = new ArrayList<String>();
        for (var d : due) {
            var lineId = (long) d[0];
            var scheduleId = (UUID) d[1];
            var period = (LocalDate) d[9];
            var lineAmount = (BigDecimal) d[10];
            var on = period.with(TemporalAdjusters.lastDayOfMonth());
            var text = ("PREPAID".equals(d[2]) ? "Prepaid expense " : "Accrued expense ") + d[8] + "/" + d[11] + " · " + d[5];
            try {
                each.executeWithoutResult(s -> {
                    var unit = org.unit((long) d[4]).orElseThrow().publicId();
                    var r = posting.post(new PostingApi.PostingRequest(VoucherService.MODULE, "EXPENSE_SCHEDULE", scheduleId + ":" + d[8], (String) d[2],
                            "xs:" + scheduleId + ":" + d[8], on, on, false, cut(text, 500), List.of(
                                    new PostingApi.Line((String) d[7], (String) d[3], unit, lineAmount, null, cut(text, 500), null, null),
                                    new PostingApi.Line((String) d[6], (String) d[3], unit, null, lineAmount, cut(text, 500), null, null))));
                    jdbc.sql("UPDATE ap.expense_schedule_line SET journal_id = :j, posted_at = :at WHERE id = :l AND journal_id IS NULL")
                            .param("j", r.journalId()).param("at", utc(clock.now())).param("l", lineId).update();
                    jdbc.sql("""
                            UPDATE ap.expense_schedule SET status = 'COMPLETED', row_version = row_version + 1
                            WHERE public_id = :id AND status = 'ACTIVE'
                              AND NOT EXISTS (SELECT 1 FROM ap.expense_schedule_line x WHERE x.schedule_id = ap.expense_schedule.id AND x.journal_id IS NULL)
                            """).param("id", scheduleId).update();
                });
                posted++;
                amount = amount.add(lineAmount);
            } catch (DomainException e) {
                waiting.add(text + " (" + period.getYear() + "-" + String.format("%02d", period.getMonthValue()) + "): " + e.getMessage());
            }
        }
        return new PostResult(posted, amount, waiting);
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    // --- settlements of accrued expenses ---

    @Transactional
    public ScheduleView settle(UUID scheduleId, UUID dvId, BigDecimal amount) {
        var visible = access.requireAny(MANAGE);
        var s = jdbc.sql("SELECT id, kind, status, balance_account, supplier_id, total_amount, org_unit_id, fund_code FROM ap.expense_schedule WHERE public_id = :id")
                .param("id", scheduleId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, Long.class), rs.getBigDecimal(6), rs.getLong(7), rs.getString(8)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Expense schedule"));
        access.requireRecord(MANAGE, (Long) s[6], (String) s[7], "Expense schedule");
        if (!"ACCRUED".equals(s[1]) || !("ACTIVE".equals(s[2]) || "COMPLETED".equals(s[2]))) {
            throw new Errors.Conflict("SCHEDULE_STATUS", "Only an approved accrued-expense schedule is settled by vouchers");
        }
        var dv = jdbc.sql("""
                SELECT dv.id, dv.dv_no, dv.status, dv.supplier_id, COALESCE((SELECT SUM(l.amount) FROM ap.dv_line l WHERE l.dv_id = dv.id
                    AND l.account_code = :acct), 0), dv.org_unit_id, dv.fund_code
                FROM ap.disbursement_voucher dv WHERE dv.public_id = :dv""").param("dv", dvId).param("acct", s[3])
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getBigDecimal(5), rs.getLong(6),
                        rs.getString(7)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Voucher"));
        if (!visible.allows((Long) dv[5], (String) dv[6])) {
            throw access.outOfScope(MANAGE, "Voucher"); // another office's voucher (Inc 165)
        }
        if (!"APPROVED".equals(dv[2]) && !"PAID".equals(dv[2])) {
            throw new Errors.Conflict("DV_STATUS", "Voucher " + dv[1] + " is " + dv[2] + "; only an approved or paid voucher settles an accrual");
        }
        if (s[4] != null && !s[4].equals(dv[3])) {
            throw new Errors.RuleViolation("OTHER_PAYEE", "Voucher " + dv[1] + " pays another supplier");
        }
        if (((BigDecimal) dv[4]).signum() == 0) {
            throw new Errors.RuleViolation("NOT_CHARGED_TO_ACCRUAL", "Voucher " + dv[1] + " has no line on the accrued liability account " + s[3]);
        }
        var settled = settled((long) s[0]);
        var used = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM ap.expense_settlement WHERE dv_id = :dv AND schedule_id <> :s").param("dv", dv[0])
                .param("s", s[0]).query(BigDecimal.class).single();
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2 || amount.compareTo(((BigDecimal) s[5]).subtract(settled)) > 0
                || amount.add(used).compareTo((BigDecimal) dv[4]) > 0) {
            throw new Errors.RuleViolation("INVALID_SETTLEMENT", "The amount is positive, at most what is left of the accrual ("
                    + ((BigDecimal) s[5]).subtract(settled).setScale(2).toPlainString() + ") and of the voucher's charge to " + s[3]);
        }
        try {
            jdbc.sql("INSERT INTO ap.expense_settlement (schedule_id, dv_id, amount, settled_by, settled_at) VALUES (:s, :dv, :a, :by, :at)")
                    .param("s", s[0]).param("dv", dv[0]).param("a", amount).param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("ALREADY_SETTLED", "Voucher " + dv[1] + " is already recorded against this schedule");
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "schedule", "ACCRUAL_SETTLED").object("ExpenseSchedule", scheduleId).transactionRef((String) dv[1])
                .after(Map.of("amount", amount.toPlainString())).build());
        return get(scheduleId);
    }

    private BigDecimal settled(long scheduleId) {
        return jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM ap.expense_settlement WHERE schedule_id = :s").param("s", scheduleId)
                .query(BigDecimal.class).single();
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public ScheduleView get(UUID id) {
        access.requireAny(READ);
        var at = jdbc.sql("SELECT org_unit_id, fund_code FROM ap.expense_schedule WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional().orElseThrow(() -> new Errors.NotFound("Expense schedule"));
        access.requireRecord(READ, (Long) at[0], (String) at[1], "Expense schedule");
        var rows = rows(null, null, id, DataScope.all());
        if (rows.isEmpty()) {
            throw new Errors.NotFound("Expense schedule");
        }
        var r = rows.getFirst();
        var lines = jdbc.sql("""
                SELECT l.period_no, l.period, l.amount, l.journal_id FROM ap.expense_schedule_line l JOIN ap.expense_schedule s ON s.id = l.schedule_id
                WHERE s.public_id = :id ORDER BY l.period_no""").param("id", id)
                .query((rs, n) -> new LineView(rs.getInt(1), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3).setScale(2),
                        rs.getString(4) == null ? null : UUID.fromString(rs.getString(4)))).list();
        var reason = jdbc.sql("SELECT decision_reason FROM ap.expense_schedule WHERE public_id = :id").param("id", id).query(String.class).optional()
                .orElse(null);
        return new ScheduleView(r.id(), r.kind(), r.fundCode(), r.orgUnitCode(), r.supplierName(), r.description(), r.reference(), r.balanceAccount(),
                r.expenseAccount(), r.totalAmount(), r.startMonth(), r.months(), r.status(), reason, r.recognized(), r.settled(), r.balance(), lines);
    }

    @Transactional(readOnly = true)
    public Report report(LocalDate asOf, String fundCode) {
        var visible = access.requireAny(READ);
        var date = asOf == null ? clock.today() : asOf;
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var all = rows(date, fund, null, visible).stream().filter(r -> !r.status().equals("REJECTED") && !r.status().equals("CANCELLED")).toList();
        var prepaid = all.stream().filter(r -> r.kind().equals("PREPAID")).toList();
        var accrued = all.stream().filter(r -> r.kind().equals("ACCRUED")).toList();
        return new Report(date, prepaid, accrued, prepaid.stream().map(Row::balance).reduce(BigDecimal.ZERO, BigDecimal::add),
                accrued.stream().map(Row::balance).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Recognized = entries posted for months up to {@code asOf} (all posted entries when {@code asOf} is null). */
    private List<Row> rows(LocalDate asOf, String fund, UUID id, DataScope visible) {
        var f = OfficeFilter.of(visible, "s.org_unit_id", "s.fund_code", "sc");
        return jdbc.sql("""
                SELECT s.public_id, s.kind, s.fund_code, s.org_unit_id, s.supplier_id, s.description, s.reference, s.balance_account, s.expense_account,
                    s.start_month, s.months, s.total_amount, s.status,
                    COALESCE((SELECT SUM(l.amount) FROM ap.expense_schedule_line l WHERE l.schedule_id = s.id AND l.journal_id IS NOT NULL
                        AND (:asOf IS NULL OR EOMONTH(l.period) <= :asOf)), 0),
                    COALESCE((SELECT SUM(x.amount) FROM ap.expense_settlement x JOIN ap.disbursement_voucher dv ON dv.id = x.dv_id
                        WHERE x.schedule_id = s.id AND (:asOf IS NULL OR dv.dv_date <= :asOf)), 0),
                    (SELECT MIN(l.period) FROM ap.expense_schedule_line l WHERE l.schedule_id = s.id AND l.journal_id IS NULL)
                FROM ap.expense_schedule s
                WHERE (:fund IS NULL OR s.fund_code = :fund) AND (:id IS NULL OR s.public_id = :id) AND (:asOf IS NULL OR s.start_month <= :asOf)
                  AND\s""" + f.sql() + """
                ORDER BY s.kind DESC, s.start_month, s.id""").params(f.params()).param("asOf", asOf).param("fund", fund).param("id", id)
                .query((rs, n) -> {
                    var kind = rs.getString(2);
                    var total = rs.getBigDecimal(12).setScale(2);
                    var recognized = rs.getBigDecimal(14).setScale(2);
                    var settled = rs.getBigDecimal(15).setScale(2);
                    var supplier = rs.getObject(5, Long.class);
                    return new Row(UUID.fromString(rs.getString(1)), kind, rs.getString(3), org.unit(rs.getLong(4)).map(OrgDirectory.UnitRef::code).orElse(null),
                            supplier == null ? null : suppliers.findById(supplier).map(SupplierDirectory.SupplierRef::name).orElse(null), rs.getString(6),
                            rs.getString(7), rs.getString(8), rs.getString(9), rs.getObject(10, LocalDate.class), rs.getInt(11), total, recognized,
                            total.subtract(recognized), settled, kind.equals("PREPAID") ? total.subtract(recognized) : recognized.subtract(settled),
                            rs.getObject(16, LocalDate.class), rs.getString(13));
                }).list();
    }

    // --- helpers ---

    private String account(String code, LocalDate date, String type, String field, String what, List<DomainException.Violation> p) {
        var a = code == null || code.isBlank() ? Optional.<ChartApi.AccountRef>empty() : chart.account(code.trim(), date);
        if (a.isEmpty() || !a.get().type().equals(type) || !a.get().postable() || !a.get().active() || a.get().controlAccount()) {
            p.add(v(field, "INVALID_ACCOUNT", "Choose " + what + ": an active " + type + " detail account that is not a control account"));
            return null;
        }
        return a.get().code();
    }

    private static DomainException.Violation v(String field, String code, String message) {
        return new DomainException.Violation(field, code, message);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}

/** Posts the ended months of the approved schedules every day (TOR 13.8(3)); entries for closed periods are reported. */
@Component
class ExpenseScheduleJob {

    private static final Logger log = LoggerFactory.getLogger(ExpenseScheduleJob.class);

    private final ExpenseScheduleService schedules;
    private final ErrorRecorder errors;
    private final BusinessClock clock;
    private final boolean enabled;

    ExpenseScheduleJob(ExpenseScheduleService schedules, ErrorRecorder errors, BusinessClock clock,
            @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.schedules = schedules;
        this.errors = errors;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${fas.ap.expense-schedule-interval:PT6H}")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("ap-expense-schedules"));
        try {
            var r = schedules.postEnded(clock.today());
            if (!r.waiting().isEmpty()) {
                log.warn("{} expense schedule entries could not post: {}", r.waiting().size(), r.waiting());
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "EXPENSE_SCHEDULE_WAITING", r.waiting().size()
                        + " monthly entr(ies) could not post, e.g. " + r.waiting().getFirst(), "ap-expense-schedules", "ap.expense_schedule_line",
                        "Left unposted; retried on the next run", null));
            }
        } finally {
            RequestContext.clear();
        }
    }
}
