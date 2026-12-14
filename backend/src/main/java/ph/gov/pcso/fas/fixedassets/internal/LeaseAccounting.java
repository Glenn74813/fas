package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Leases where PCSO is the lessee, measured under PFRS 16: the lease liability is the present value of the monthly
 * rentals over the term at the discount rate PCSO sets (the rate implicit in the lease, or its incremental borrowing
 * rate), the right-of-use asset that liability plus initial direct costs. On approval ({@value #WORKFLOW}) recognition is
 * posted, Dr {@code LEASE/ROU_ASSET} / Cr {@code LEASE/LEASE_LIABILITY} (and Cr {@code LEASE/DIRECT_COSTS} for the
 * costs). Each month-end then posts the interest on the liability, Dr {@code LEASE/INTEREST_EXPENSE} / Cr
 * {@code LEASE/LEASE_LIABILITY}, and the straight-line depreciation of the asset, Dr {@code LEASE/ROU_DEPRECIATION} /
 * Cr {@code LEASE/ROU_ACCUMULATED_DEPRECIATION}. The rentals are paid by voucher, charged to the lease liability.
 */
@Service
class LeaseAccounting {

    static final String WORKFLOW = "FA_LEASE";
    static final String EVENT = "LEASE";
    private static final MathContext MC = MathContext.DECIMAL64;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final WorkflowApi workflow;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;

    LeaseAccounting(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, WorkflowApi workflow,
            PostingApi posting, AccountDetermination rules, OrgDirectory org) {
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.workflow = workflow;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
    }

    record MeasureInput(LocalDate commencement, BigDecimal annualRate, BigDecimal directCosts, String basis) {
    }

    /** One month of the schedule: the liability at its start, interest, rental, at its end; the asset's depreciation. */
    record Month(int no, LocalDate monthEnd, BigDecimal opening, BigDecimal interest, BigDecimal payment, BigDecimal closing, BigDecimal depreciation,
            boolean posted) {
    }

    record MeasurementView(UUID id, UUID leaseId, String contractNo, String property, LocalDate commencement, int termMonths, BigDecimal monthlyPayment,
            BigDecimal annualRate, BigDecimal directCosts, BigDecimal liability, BigDecimal rouAsset, String basis, String status, boolean mine,
            String decisionReason, List<Month> schedule) {
    }

    /** The present value of {@code months} rentals paid at each month's end, at {@code annualRate} % a year. */
    static BigDecimal presentValue(BigDecimal payment, int months, BigDecimal annualRate) {
        var r = annualRate.divide(BigDecimal.valueOf(1200), MC);
        if (r.signum() == 0) {
            return payment.multiply(BigDecimal.valueOf(months)).setScale(2, RoundingMode.HALF_UP);
        }
        var discount = BigDecimal.ONE.add(r).pow(-months, MC);
        return payment.multiply(BigDecimal.ONE.subtract(discount), MC).divide(r, MC).setScale(2, RoundingMode.HALF_UP);
    }

    /** The liability rolled forward month by month; the last month takes what is left, so it ends at zero. */
    static List<Month> schedule(LocalDate commencement, int months, BigDecimal payment, BigDecimal annualRate, BigDecimal liability, BigDecimal rou,
            Set<LocalDate> posted) {
        var r = annualRate.divide(BigDecimal.valueOf(1200), MC);
        var monthly = rou.divide(BigDecimal.valueOf(months), 2, RoundingMode.HALF_UP);
        var out = new ArrayList<Month>();
        var balance = liability;
        var depreciated = BigDecimal.ZERO;
        for (int i = 1; i <= months; i++) {
            var end = commencement.plusMonths(i - 1L).withDayOfMonth(commencement.plusMonths(i - 1L).lengthOfMonth());
            var interest = balance.multiply(r).setScale(2, RoundingMode.HALF_UP);
            var pay = i == months ? balance.add(interest) : payment;
            var closing = balance.add(interest).subtract(pay);
            var dep = i == months ? rou.subtract(depreciated) : monthly;
            depreciated = depreciated.add(dep);
            out.add(new Month(i, end, balance, interest, pay, closing, dep, posted.contains(end)));
            balance = closing;
        }
        return out;
    }

    @Transactional
    public MeasurementView measure(UUID leaseId, MeasureInput in) {
        access.requireAny(Fa.MANAGE);
        var lease = jdbc.sql("SELECT id, role, start_date, end_date, monthly_rental, status, fund_code, org_unit_id, contract_no FROM fa.lease WHERE public_id = :id")
                .param("id", leaseId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4).toLocalDate(),
                    rs.getBigDecimal(5), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getString(9)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Lease " + leaseId));
        access.requireRecord(Fa.MANAGE, (Long) lease[7], (String) lease[6], "Lease");
        if (!"LESSEE".equals(lease[1])) {
            throw new Errors.RuleViolation("NOT_LESSEE", "Only a lease where PCSO is the lessee is measured as a right-of-use asset");
        }
        if (!"ACTIVE".equals(lease[5])) {
            throw new Errors.RuleViolation("LEASE_STATUS", "The lease has ended");
        }
        if (in.annualRate() == null || in.annualRate().signum() < 0 || in.annualRate().compareTo(BigDecimal.valueOf(100)) >= 0) {
            throw new Errors.RuleViolation("RATE_INVALID", "Give the discount rate as a percentage a year (0 to under 100)");
        }
        if (in.basis() == null || in.basis().isBlank() || in.basis().length() > 1000) {
            throw new Errors.RuleViolation("BASIS_REQUIRED", "Say how the discount rate was set (the rate implicit in the lease, or PCSO's incremental borrowing rate)");
        }
        var start = in.commencement() == null ? (LocalDate) lease[2] : in.commencement();
        var end = (LocalDate) lease[3];
        if (start.isAfter(end)) {
            throw new Errors.RuleViolation("COMMENCEMENT", "The lease ends before that date");
        }
        var months = (int) java.time.temporal.ChronoUnit.MONTHS.between(start.withDayOfMonth(1), end.withDayOfMonth(1)) + 1;
        var payment = (BigDecimal) lease[4];
        if (payment.signum() <= 0) {
            throw new Errors.RuleViolation("NO_RENTAL", "The lease has no monthly rental to measure");
        }
        var costs = in.directCosts() == null ? BigDecimal.ZERO : in.directCosts();
        if (costs.signum() < 0) {
            throw new Errors.RuleViolation("COSTS_INVALID", "Initial direct costs cannot be negative");
        }
        var liability = presentValue(payment, months, in.annualRate());
        var rou = liability.add(costs);
        var id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO fa.lease_measurement (public_id, lease_id, commencement, term_months, monthly_payment, annual_rate, direct_costs, liability,
                                                      rou_asset, basis, status, prepared_by, prepared_at)
                    VALUES (:id, :lease, :start, :months, :pay, :rate, :costs, :liab, :rou, :basis, 'PENDING', :by, :at)""").param("id", id)
                    .param("lease", lease[0]).param("start", start).param("months", months).param("pay", payment).param("rate", in.annualRate())
                    .param("costs", costs).param("liab", liability).param("rou", rou).param("basis", in.basis().trim()).param("by", currentUser.requireId())
                    .param("at", Timestamp.from(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("LEASE_MEASURED", "The lease is already measured or waiting for approval");
        }
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Lease " + lease[8] + " · right-of-use asset " + rou.toPlainString(), rou, "PHP",
                (String) lease[6], (Long) lease[7], Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "lease", "LEASE_MEASURED").object("Lease", lease[8])
                .after(Map.of("liability", liability.toPlainString(), "rouAsset", rou.toPlainString(), "rate", in.annualRate().toPlainString())).build());
        return view(id);
    }

    @Transactional(readOnly = true)
    public List<MeasurementView> forLease(UUID leaseId) {
        access.requireAny(Fa.READ);
        var lease = jdbc.sql("SELECT org_unit_id, fund_code FROM fa.lease WHERE public_id = :id").param("id", leaseId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional();
        lease.ifPresent(l -> access.requireRecord(Fa.READ, (Long) l[0], (String) l[1], "Lease"));
        return jdbc.sql("""
                SELECT m.public_id FROM fa.lease_measurement m JOIN fa.lease l ON l.id = m.lease_id WHERE l.public_id = :id ORDER BY m.id DESC""")
                .param("id", leaseId).query(UUID.class).list().stream().map(this::view).toList();
    }

    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var m = row(id);
        var now = Timestamp.from(clock.now());
        switch (e.outcome()) {
            case APPROVED -> {
                var fund = (String) m.get("fund");
                var unit = org.unit((Long) m.get("unit")).orElseThrow().publicId();
                var date = (LocalDate) m.get("commencement");
                var text = "Right-of-use asset and lease liability, lease " + m.get("contract");
                var liability = (BigDecimal) m.get("liability");
                var costs = (BigDecimal) m.get("costs");
                var lines = new ArrayList<PostingApi.Line>();
                lines.add(new PostingApi.Line(rules.account(EVENT, "ROU_ASSET", fund, null, date), fund, unit, liability.add(costs), null, text, null, null));
                lines.add(new PostingApi.Line(rules.account(EVENT, "LEASE_LIABILITY", fund, null, date), fund, unit, null, liability, text, null, null));
                if (costs.signum() > 0) {
                    lines.add(new PostingApi.Line(rules.account(EVENT, "DIRECT_COSTS", fund, null, date), fund, unit, null, costs, text, null, null));
                }
                var journal = posting.post(new PostingApi.PostingRequest(Fa.MODULE, "LEASE_RECOGNITION", (String) m.get("contract"), "RECOGNIZED",
                        "lease:" + id, date, clock.today(), false, text, lines)
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now())).journalId();
                jdbc.sql("UPDATE fa.lease_measurement SET status = 'APPROVED', journal_id = :j, decided_by = :by, decided_at = :at, decision_reason = :why "
                        + "WHERE public_id = :id").param("j", journal).param("by", e.actorUserId()).param("at", now).param("why", reason(e.reason()))
                        .param("id", id).update();
            }
            case REJECTED -> end(id, "REJECTED", e, now);
            default -> end(id, "CANCELLED", e, now);
        }
    }

    private void end(UUID id, String status, WorkflowEvents.InstanceCompleted e, Timestamp now) {
        jdbc.sql("UPDATE fa.lease_measurement SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why WHERE public_id = :id")
                .param("s", status).param("by", e.actorUserId()).param("at", now).param("why", reason(e.reason())).param("id", id).update();
    }

    private static org.springframework.jdbc.core.SqlParameterValue reason(String s) {
        return new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, s);
    }

    /** Posts each approved lease's months that have ended and are not yet posted; returns how many were posted. */
    @Transactional
    public int postEnded(LocalDate today) {
        var count = 0;
        var ids = jdbc.sql("SELECT public_id FROM fa.lease_measurement WHERE status = 'APPROVED'").query(UUID.class).list();
        for (var id : ids) {
            var v = view(id);
            var m = row(id);
            var fund = (String) m.get("fund");
            var unit = org.unit((Long) m.get("unit")).orElseThrow().publicId();
            for (var month : v.schedule()) {
                if (month.posted() || !month.monthEnd().isBefore(today) && !month.monthEnd().equals(today)) {
                    continue;
                }
                var date = month.monthEnd();
                var text = "Lease " + v.contractNo() + ", month " + month.no() + " of " + v.termMonths();
                var lines = new ArrayList<PostingApi.Line>();
                if (month.interest().signum() > 0) {
                    lines.add(new PostingApi.Line(rules.account(EVENT, "INTEREST_EXPENSE", fund, null, date), fund, unit, month.interest(), null, text, null, null));
                    lines.add(new PostingApi.Line(rules.account(EVENT, "LEASE_LIABILITY", fund, null, date), fund, unit, null, month.interest(), text, null, null));
                }
                lines.add(new PostingApi.Line(rules.account(EVENT, "ROU_DEPRECIATION", fund, null, date), fund, unit, month.depreciation(), null, text, null, null));
                lines.add(new PostingApi.Line(rules.account(EVENT, "ROU_ACCUMULATED_DEPRECIATION", fund, null, date), fund, unit, null, month.depreciation(), text,
                        null, null));
                var journal = posting.post(new PostingApi.PostingRequest(Fa.MODULE, "LEASE_MONTH", v.contractNo() + "/" + date, "ACCRUED",
                        "lease:" + id + ":" + date, date, today, false, text, lines)).journalId();
                jdbc.sql("""
                        INSERT INTO fa.lease_posting (measurement_id, month_end, interest, depreciation, liability_after, journal_id, posted_at)
                        VALUES (:m, :d, :i, :dep, :after, :j, :at)""").param("m", m.get("pk")).param("d", date).param("i", month.interest())
                        .param("dep", month.depreciation()).param("after", month.closing()).param("j", journal).param("at", Timestamp.from(clock.now())).update();
                count++;
            }
        }
        return count;
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.sql("""
                SELECT m.id, l.contract_no, l.fund_code, l.org_unit_id, m.commencement, m.liability, m.direct_costs FROM fa.lease_measurement m
                JOIN fa.lease l ON l.id = m.lease_id WHERE m.public_id = :id""").param("id", id).query((rs, n) -> Map.<String, Object>of("pk", rs.getLong(1),
                "contract", rs.getString(2), "fund", rs.getString(3), "unit", rs.getLong(4), "commencement", rs.getDate(5).toLocalDate(), "liability",
                rs.getBigDecimal(6), "costs", rs.getBigDecimal(7))).optional().orElseThrow(() -> new Errors.NotFound("Lease measurement " + id));
    }

    private MeasurementView view(UUID id) {
        var posted = new java.util.HashSet<>(jdbc.sql("""
                SELECT p.month_end FROM fa.lease_posting p JOIN fa.lease_measurement m ON m.id = p.measurement_id WHERE m.public_id = :id""").param("id", id)
                .query((rs, n) -> rs.getDate(1).toLocalDate()).list());
        var me = RequestContext.current() == null ? null : RequestContext.current().actorUserId();
        return jdbc.sql("""
                SELECT m.public_id, l.public_id, l.contract_no, l.property, m.commencement, m.term_months, m.monthly_payment, m.annual_rate, m.direct_costs,
                       m.liability, m.rou_asset, m.basis, m.status, m.prepared_by, m.decision_reason
                FROM fa.lease_measurement m JOIN fa.lease l ON l.id = m.lease_id WHERE m.public_id = :id""").param("id", id).query((rs, n) -> {
                    var start = rs.getDate(5).toLocalDate();
                    var months = rs.getInt(6);
                    return new MeasurementView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), start, months,
                            rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getString(12),
                            rs.getString(13), me != null && me == rs.getLong(14), rs.getString(15),
                            schedule(start, months, rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(10), rs.getBigDecimal(11), posted));
                }).single();
    }
}

@RestController
@RequestMapping("/api/v1/property/leases")
class LeaseAccountingController {

    private final LeaseAccounting leases;

    LeaseAccountingController(LeaseAccounting leases) {
        this.leases = leases;
    }

    @GetMapping("/{id}/measurements")
    public List<LeaseAccounting.MeasurementView> measurements(@PathVariable UUID id) {
        return leases.forLease(id);
    }

    @PostMapping("/{id}/measurements")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public LeaseAccounting.MeasurementView measure(@PathVariable UUID id, @RequestBody LeaseAccounting.MeasureInput body) {
        return leases.measure(id, body);
    }
}

@Component
class LeaseAccountingListener {

    private final LeaseAccounting leases;

    LeaseAccountingListener(LeaseAccounting leases) {
        this.leases = leases;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (LeaseAccounting.WORKFLOW.equals(e.documentType())) {
            leases.complete(e);
        }
    }
}

/** Posts the month-ends of approved leases (interest and depreciation) once they have passed. */
@Component
class LeaseAccountingJob {

    private static final Logger log = LoggerFactory.getLogger(LeaseAccountingJob.class);

    private final LeaseAccounting leases;
    private final BusinessClock clock;
    private final boolean enabled;

    LeaseAccountingJob(LeaseAccounting leases, BusinessClock clock, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.leases = leases;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.property.lease-cron:0 30 1 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("fa-leases"));
        try {
            var n = leases.postEnded(clock.today());
            if (n > 0) {
                log.info("Posted {} lease month-end(s)", n);
            }
        } catch (RuntimeException e) {
            log.warn("Lease month-ends could not post: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }
}
