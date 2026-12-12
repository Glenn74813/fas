package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * What the valuations share: the accountant prepares, someone else approves, and approval posts the journal. They are
 * prepared with {@value StatementService#MANAGE} and approved with {@value StatementNotes#APPROVE}.
 */
@Component
class PfrsSupport {

    final JdbcClient jdbc;
    final AccessGuard access;
    final CurrentUser currentUser;
    final BusinessClock clock;
    final AuditTrail audit;
    final OrgDirectory org;
    final AccountDetermination rules;
    final LedgerApi ledger;
    final PostingApi posting;
    /** Approvals go through the workflow engine (TOR 1.17, increment 72). */
    final FrApprovals approvals;

    PfrsSupport(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, OrgDirectory org,
            AccountDetermination rules, LedgerApi ledger, PostingApi posting, FrApprovals approvals) {
        this.approvals = approvals;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.org = org;
        this.rules = rules;
        this.ledger = ledger;
        this.posting = posting;
    }

    String fund(String fundCode) {
        var fund = fundCode == null ? "" : fundCode.trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        return fund;
    }

    OrgDirectory.UnitRef unit(UUID orgUnitId, LocalDate date) {
        return (orgUnitId == null ? java.util.Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(orgUnitId, date))
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the office the entry is recorded for"));
    }

    /** A posted account's balance, credit-positive (liabilities, deferred income). */
    BigDecimal credit(String event, String role, String fund, LocalDate asOf) {
        return ledger.bookBalanceAsOf(rules.account(event, role, fund, null, asOf), fund, asOf).negate().setScale(2, RoundingMode.HALF_UP);
    }

    /** Checks the approver may approve this row and did not prepare it; returns the preparer. */
    void requireApprover(String table, UUID id, String what) {
        access.require(StatementNotes.APPROVE);
        var row = jdbc.sql("SELECT prepared_by, status FROM rpt." + table + " WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional().orElseThrow(() -> new Errors.NotFound(what + " " + id));
        if ((long) row[0] == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-PFRS", "The " + what.toLowerCase(Locale.ROOT) + " is approved by someone other than the person who prepared it");
        }
        if (!"PENDING".equals(row[1])) {
            throw new Errors.Conflict("ALREADY_APPROVED", "The " + what.toLowerCase(Locale.ROOT) + " is already approved");
        }
    }

    /** Two-line journal Dr {@code debit} / Cr {@code credit}. */
    PostingApi.Posted post(String table, UUID id, String type, String ref, String key, LocalDate date, String fund, UUID unit, String debit, String credit,
            BigDecimal amount, String text) {
        return posting.post(withSource(new PostingApi.PostingRequest("financialreporting", type, ref, "APPROVED", key, date, clock.today(), false, text, List.of(
                new PostingApi.Line(debit, fund, unit, amount, null, text, null, null),
                new PostingApi.Line(credit, fund, unit, null, amount, text, null, null))), table, id));
    }

    /** The request carrying the row's preparer and the approver now (TOR 1.7). */
    PostingApi.PostingRequest withSource(PostingApi.PostingRequest r, String table, UUID id) {
        var prep = jdbc.sql("SELECT prepared_by, prepared_at FROM rpt." + table + " WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getTimestamp(2).toInstant()}).single();
        return r.approvedBy((Long) prep[0], (java.time.Instant) prep[1], currentUser.requireId(), clock.now());
    }

    void markApproved(String table, UUID id, PostingApi.Posted journal) {
        jdbc.sql("UPDATE rpt." + table + " SET status = 'APPROVED', approved_by = :by, approved_at = :at, journal_id = :j, journal_no = :n WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", java.sql.Timestamp.from(clock.now())).param("j", journal == null ? null : journal.journalId())
                .param("n", journal == null ? null : journal.journalNo()).param("id", id).update();
    }

    static void required(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", message);
        }
    }

    static void pesos(BigDecimal v, String what) {
        if (v == null || v.signum() <= 0 || v.scale() > 2) {
            throw new Errors.RuleViolation("AMOUNT_INVALID", "Give the " + what + " in pesos and centavos, above zero");
        }
    }
}

/**
 * Government grants and donations received with conditions (PAS 20 ¶12, ¶15): held as deferred income when received
 * (Dr {@code GRANT/RECEIPT} / Cr {@code GRANT/DEFERRED}) and taken to income as the conditions are met (Dr
 * {@code GRANT/DEFERRED} / Cr {@code GRANT/INCOME}), each step approved by another person.
 */
@Service
class GovernmentGrantService {

    static final String EVENT = "GRANT";

    record GrantInput(String grantor, String purpose, String conditions, BigDecimal amount, LocalDate receivedOn, String fundCode, UUID orgUnitId) {
    }

    record RecognitionInput(LocalDate recognisedOn, BigDecimal amount, String basis) {
    }

    record Recognition(UUID id, LocalDate recognisedOn, BigDecimal amount, String basis, String status, String journalNo, boolean mine) {
    }

    record GrantView(UUID id, String grantor, String purpose, String conditions, BigDecimal amount, LocalDate receivedOn, String fundCode, String status,
            String journalNo, BigDecimal recognised, BigDecimal deferred, List<Recognition> recognitions, boolean mine) {
    }

    private final PfrsSupport s;

    GovernmentGrantService(PfrsSupport s) {
        this.s = s;
    }

    @Transactional(readOnly = true)
    public List<GrantView> list() {
        s.access.require(StatementService.READ);
        return s.jdbc.sql("SELECT public_id FROM rpt.grant_award ORDER BY received_on DESC, id DESC").query(UUID.class).list().stream().map(this::get).toList();
    }

    @Transactional
    public GrantView create(GrantInput in) {
        s.access.require(StatementService.MANAGE);
        PfrsSupport.required(in.grantor(), "Name the grantor or donor");
        PfrsSupport.required(in.purpose(), "Give the purpose of the grant");
        PfrsSupport.required(in.conditions(), "State the conditions attached; PAS 20 holds the grant as deferred income until they are met");
        PfrsSupport.pesos(in.amount(), "amount received");
        if (in.receivedOn() == null || in.receivedOn().isAfter(s.clock.today())) {
            throw new Errors.RuleViolation("DATE_INVALID", "Give the date the grant was received (today or earlier)");
        }
        var fund = s.fund(in.fundCode());
        var unit = s.unit(in.orgUnitId(), in.receivedOn());
        var id = UUID.randomUUID();
        s.jdbc.sql("""
                INSERT INTO rpt.grant_award (public_id, grantor, purpose, conditions, amount, received_on, fund_code, org_unit_id, status, prepared_by, prepared_at)
                VALUES (:id, :g, :p, :c, :a, :d, :f, :u, 'PENDING', :by, :at)""").param("id", id).param("g", in.grantor().trim())
                .param("p", in.purpose().trim()).param("c", in.conditions().trim()).param("a", in.amount()).param("d", in.receivedOn()).param("f", fund)
                .param("u", unit.id()).param("by", s.currentUser.requireId()).param("at", Timestamp.from(s.clock.now())).update();
        s.audit.record(AuditEntry.of("financialreporting", "grant", "GRANT_RECORDED").object("Grant", id)
                .after(Map.of("grantor", in.grantor().trim(), "amount", in.amount().toPlainString())).build());
        s.approvals.submit(FrApprovals.GRANT, id, "Grant from " + in.grantor().trim() + " (PAS 20)", in.amount(), fund, unit.id());
        return get(id);
    }

    @Transactional
    public GrantView approve(UUID id) {
        s.requireApprover("grant_award", id, "Grant");
        if (!s.approvals.proceed(FrApprovals.GRANT, id)) {
            return get(id);
        }
        var g = s.jdbc.sql("SELECT received_on, fund_code, org_unit_id, amount, grantor FROM rpt.grant_award WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4), rs.getString(5)}).single();
        var date = (LocalDate) g[0];
        var fund = (String) g[1];
        var text = "Grant received from " + g[4] + ", held as deferred income until its conditions are met (PAS 20)";
        var journal = s.post("grant_award", id, "GRANT_RECEIPT", "GR " + id.toString().substring(0, 8), "grant:" + id, date, fund, s.org.unit((long) g[2]).orElseThrow().publicId(),
                s.rules.account(EVENT, "RECEIPT", fund, null, date), s.rules.account(EVENT, "DEFERRED", fund, null, date), (BigDecimal) g[3], text);
        s.markApproved("grant_award", id, journal);
        s.audit.record(AuditEntry.of("financialreporting", "grant", "GRANT_APPROVED").object("Grant", id).severity(AuditEntry.Severity.HIGH).build());
        return get(id);
    }

    @Transactional
    public GrantView recognise(UUID grantId, RecognitionInput in) {
        s.access.require(StatementService.MANAGE);
        var g = get(grantId);
        if (!"APPROVED".equals(g.status())) {
            throw new Errors.RuleViolation("GRANT_NOT_APPROVED", "The grant's receipt is approved before any of it is taken to income");
        }
        PfrsSupport.pesos(in.amount(), "amount taken to income");
        PfrsSupport.required(in.basis(), "Say which condition was met, and the evidence");
        if (in.recognisedOn() == null || in.recognisedOn().isBefore(g.receivedOn()) || in.recognisedOn().isAfter(s.clock.today())) {
            throw new Errors.RuleViolation("DATE_INVALID", "Give a date from the date received up to today");
        }
        var pending = g.recognitions().stream().filter(r -> "PENDING".equals(r.status())).map(Recognition::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (in.amount().compareTo(g.deferred().subtract(pending)) > 0) {
            throw new Errors.RuleViolation("MORE_THAN_DEFERRED", "Only " + g.deferred().subtract(pending).toPlainString() + " of the grant is still deferred");
        }
        var id = UUID.randomUUID();
        s.jdbc.sql("""
                INSERT INTO rpt.grant_recognition (public_id, grant_id, recognised_on, amount, basis, status, prepared_by, prepared_at)
                SELECT :id, id, :d, :a, :b, 'PENDING', :by, :at FROM rpt.grant_award WHERE public_id = :g""").param("id", id).param("d", in.recognisedOn())
                .param("a", in.amount()).param("b", in.basis().trim()).param("by", s.currentUser.requireId()).param("at", Timestamp.from(s.clock.now()))
                .param("g", grantId).update();
        s.audit.record(AuditEntry.of("financialreporting", "grant", "GRANT_INCOME_PROPOSED").object("Grant", grantId)
                .after(Map.of("amount", in.amount().toPlainString())).reason(in.basis().trim()).build());
        s.approvals.submit(FrApprovals.GRANT_INCOME, id, "Grant from " + g.grantor() + " taken to income (PAS 20)", in.amount(), g.fundCode(),
                s.jdbc.sql("SELECT org_unit_id FROM rpt.grant_award WHERE public_id = :g").param("g", grantId).query(Long.class).single());
        return get(grantId);
    }

    @Transactional
    public GrantView approveRecognition(UUID recognitionId) {
        s.requireApprover("grant_recognition", recognitionId, "Grant income");
        if (!s.approvals.proceed(FrApprovals.GRANT_INCOME, recognitionId)) {
            return get(s.jdbc.sql("SELECT g.public_id FROM rpt.grant_recognition r JOIN rpt.grant_award g ON g.id = r.grant_id WHERE r.public_id = :id")
                    .param("id", recognitionId).query(UUID.class).single());
        }
        var r = s.jdbc.sql("""
                SELECT r.recognised_on, g.fund_code, g.org_unit_id, r.amount, g.grantor, g.public_id FROM rpt.grant_recognition r
                JOIN rpt.grant_award g ON g.id = r.grant_id WHERE r.public_id = :id""").param("id", recognitionId)
                .query((rs, n) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4), rs.getString(5),
                        rs.getObject(6, UUID.class)}).single();
        var date = (LocalDate) r[0];
        var fund = (String) r[1];
        var text = "Grant from " + r[4] + " taken to income as its conditions are met (PAS 20)";
        var journal = s.post("grant_recognition", recognitionId, "GRANT_INCOME", "GI " + recognitionId.toString().substring(0, 8), "grant-income:" + recognitionId, date, fund,
                s.org.unit((long) r[2]).orElseThrow().publicId(), s.rules.account(EVENT, "DEFERRED", fund, null, date),
                s.rules.account(EVENT, "INCOME", fund, null, date), (BigDecimal) r[3], text);
        s.markApproved("grant_recognition", recognitionId, journal);
        s.audit.record(AuditEntry.of("financialreporting", "grant", "GRANT_INCOME_APPROVED").object("Grant", (UUID) r[5]).severity(AuditEntry.Severity.HIGH).build());
        return get((UUID) r[5]);
    }

    private GrantView get(UUID id) {
        var me = s.currentUser.requireId();
        var recs = s.jdbc.sql("""
                SELECT r.public_id, r.recognised_on, r.amount, r.basis, r.status, r.journal_no, r.prepared_by FROM rpt.grant_recognition r
                JOIN rpt.grant_award g ON g.id = r.grant_id WHERE g.public_id = :id ORDER BY r.recognised_on, r.id""").param("id", id)
                .query((rs, n) -> new Recognition(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getLong(7) == me)).list();
        var recognised = recs.stream().filter(r -> "APPROVED".equals(r.status())).map(Recognition::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return s.jdbc.sql("""
                SELECT public_id, grantor, purpose, conditions, amount, received_on, fund_code, status, journal_no, prepared_by FROM rpt.grant_award
                WHERE public_id = :id""").param("id", id).query((rs, n) -> new GrantView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getBigDecimal(5), rs.getObject(6, LocalDate.class), rs.getString(7), rs.getString(8), rs.getString(9), recognised,
                "APPROVED".equals(rs.getString(8)) ? rs.getBigDecimal(5).subtract(recognised) : BigDecimal.ZERO, recs, rs.getLong(10) == me)).optional()
                .orElseThrow(() -> new Errors.NotFound("Grant " + id));
    }
}

/**
 * Accrued leave (PAS 19 ¶13-16, accumulating compensated absences): the HRIS's unused vacation and sick leave credits of
 * each employee on a date, valued as terminal leave would be paid (credits x monthly salary x {@link #CSC_FACTOR}),
 * give the liability required; the difference from the liability
 * already in the ledger is posted when another person approves it (Dr {@code LEAVE/EXPENSE} / Cr {@code LEAVE/LIABILITY},
 * or the reverse when less is required).
 */
@Service
class LeaveAccrualService {

    static final String EVENT = "LEAVE";

    /** The constant factor that turns a monthly salary into the daily rate for leave (CSC MC 41 s. 1998; 1/20.75 working days). */
    static final BigDecimal CSC_FACTOR = new BigDecimal("0.0481927");

    record Balance(String employeeNo, String name, BigDecimal vacationDays, BigDecimal sickDays, BigDecimal monthlySalary, BigDecimal dailyRate,
            BigDecimal value) {
    }

    record Preview(LocalDate asOf, LocalDate balancesAsOf, String fundCode, List<Balance> balances, BigDecimal required, BigDecimal current,
            BigDecimal adjustment) {
    }

    record AccrualInput(LocalDate asOf, String fundCode, UUID orgUnitId) {
    }

    record AccrualView(UUID id, LocalDate asOf, String fundCode, int employees, BigDecimal required, BigDecimal current, BigDecimal adjustment,
            String status, String journalNo, boolean mine) {
    }

    private final PfrsSupport s;
    private final EmployeeDirectory employees;

    LeaveAccrualService(PfrsSupport s, EmployeeDirectory employees) {
        this.s = s;
        this.employees = employees;
    }

    @Transactional(readOnly = true)
    public Preview preview(LocalDate asOf, String fundCode) {
        s.access.require(StatementService.READ);
        return compute(asOf == null ? s.clock.today() : asOf, s.fund(fundCode));
    }

    private Preview compute(LocalDate asOf, String fund) {
        var latest = s.jdbc.sql("SELECT MAX(as_of) FROM rpt.leave_balance WHERE as_of <= :d").param("d", asOf).query(LocalDate.class).optional().orElse(null);
        if (latest == null) {
            throw new Errors.RuleViolation("NO_BALANCES", "No leave credits are loaded up to " + asOf + "; load the HRIS balances first");
        }
        var names = new HashMap<Long, String[]>();
        employees.active().forEach(e -> names.put(e.id(), new String[] {e.employeeNo(), e.name()}));
        var rows = s.jdbc.sql("SELECT employee_id, vacation_days, sick_days, daily_rate, monthly_salary FROM rpt.leave_balance WHERE as_of = :d ORDER BY employee_id")
                .param("d", latest).query((rs, n) -> {
                    var who = names.getOrDefault(rs.getLong(1), new String[] {"#" + rs.getLong(1), ""});
                    var value = rs.getBigDecimal(2).add(rs.getBigDecimal(3)).multiply(rs.getBigDecimal(4)).setScale(2, RoundingMode.HALF_UP);
                    return new Balance(who[0], who[1], rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(5), rs.getBigDecimal(4), value);
                }).list();
        var required = rows.stream().map(Balance::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        var current = s.credit(EVENT, "LIABILITY", fund, asOf);
        return new Preview(asOf, latest, fund, rows, required, current, required.subtract(current));
    }

    @Transactional
    public AccrualView propose(AccrualInput in) {
        s.access.require(StatementService.MANAGE);
        var asOf = in.asOf() == null ? s.clock.today() : in.asOf();
        var fund = s.fund(in.fundCode());
        var unit = s.unit(in.orgUnitId(), asOf);
        var p = compute(asOf, fund);
        if (p.adjustment().signum() == 0) {
            throw new Errors.RuleViolation("NO_ADJUSTMENT", "The accrued leave in the ledger already equals what the balances require");
        }
        if (s.jdbc.sql("SELECT COUNT(*) FROM rpt.leave_accrual WHERE fund_code = :f AND status = 'PENDING'").param("f", fund).query(Integer.class).single() > 0) {
            throw new Errors.Conflict("ACCRUAL_PENDING", "An accrual for the " + fund + " fund is already awaiting approval");
        }
        var id = UUID.randomUUID();
        s.jdbc.sql("""
                INSERT INTO rpt.leave_accrual (public_id, as_of, fund_code, org_unit_id, employees, required, current_liability, adjustment, status,
                    prepared_by, prepared_at)
                VALUES (:id, :d, :f, :u, :n, :r, :c, :a, 'PENDING', :by, :at)""").param("id", id).param("d", asOf).param("f", fund).param("u", unit.id())
                .param("n", p.balances().size()).param("r", p.required()).param("c", p.current()).param("a", p.adjustment())
                .param("by", s.currentUser.requireId()).param("at", Timestamp.from(s.clock.now())).update();
        s.audit.record(AuditEntry.of("financialreporting", "leave", "LEAVE_ACCRUAL_PROPOSED").object("LeaveAccrual", id)
                .after(Map.of("required", p.required().toPlainString(), "adjustment", p.adjustment().toPlainString())).build());
        s.approvals.submit(FrApprovals.LEAVE, id, "Accrued leave as of " + asOf + ", " + fund + " fund (PAS 19)", p.adjustment().abs(), fund, unit.id());
        return get(id);
    }

    @Transactional
    public AccrualView approve(UUID id) {
        s.requireApprover("leave_accrual", id, "Leave accrual");
        if (!s.approvals.proceed(FrApprovals.LEAVE, id)) {
            return get(id);
        }
        var a = s.jdbc.sql("SELECT as_of, fund_code, org_unit_id, adjustment FROM rpt.leave_accrual WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4)}).single();
        var date = (LocalDate) a[0];
        var fund = (String) a[1];
        var adj = (BigDecimal) a[3];
        var expense = s.rules.account(EVENT, "EXPENSE", fund, null, date);
        var liability = s.rules.account(EVENT, "LIABILITY", fund, null, date);
        var text = "Accrued leave credits as of " + date + (adj.signum() > 0 ? " (increase)" : " (decrease)") + " (PAS 19)";
        var journal = s.post("leave_accrual", id, "LEAVE_ACCRUAL", "LA " + fund + " " + date, "leave-accrual:" + id, date, fund, s.org.unit((long) a[2]).orElseThrow().publicId(),
                adj.signum() > 0 ? expense : liability, adj.signum() > 0 ? liability : expense, adj.abs(), text);
        s.markApproved("leave_accrual", id, journal);
        s.audit.record(AuditEntry.of("financialreporting", "leave", "LEAVE_ACCRUAL_APPROVED").object("LeaveAccrual", id).severity(AuditEntry.Severity.HIGH).build());
        return get(id);
    }

    @Transactional(readOnly = true)
    public List<AccrualView> list() {
        s.access.require(StatementService.READ);
        return s.jdbc.sql("SELECT public_id FROM rpt.leave_accrual ORDER BY as_of DESC, id DESC").query(UUID.class).list().stream().map(this::get).toList();
    }

    private AccrualView get(UUID id) {
        var me = s.currentUser.requireId();
        return s.jdbc.sql("""
                SELECT public_id, as_of, fund_code, employees, required, current_liability, adjustment, status, journal_no, prepared_by
                FROM rpt.leave_accrual WHERE public_id = :id""").param("id", id).query((rs, n) -> new AccrualView(rs.getObject(1, UUID.class),
                rs.getObject(2, LocalDate.class), rs.getString(3), rs.getInt(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7),
                rs.getString(8), rs.getString(9), rs.getLong(10) == me)).single();
    }
}

/**
 * Income tax of a fiscal year and fund (PAS 12): accounting income (before income tax, from the statement of
 * comprehensive income) plus the reconciling items gives taxable income; the current tax is the higher of the rate in
 * setting {@value #SETTING} on it and the minimum corporate income tax on gross income (NIRC Sec. 27(A), (E)) (Dr {@code INCOME_TAX/EXPENSE} / Cr {@code INCOME_TAX/PAYABLE}). The temporary differences at year
 * end at the same rate are the net deferred tax required; the difference from what the ledger holds is posted against
 * {@code INCOME_TAX/EXPENSE} to {@code INCOME_TAX/DEFERRED_ASSET} or {@code INCOME_TAX/DEFERRED_LIABILITY}.
 * Net operating losses of earlier years reduce the taxable income, and excess minimum corporate income tax of earlier
 * years is credited against the regular tax ({@link TaxCarryovers}); the losses and credits still usable are part of
 * the deferred tax asset when recovery is probable (PAS 12 ¶34).
 */
@Service
class IncomeTaxService {

    static final String EVENT = "INCOME_TAX";
    static final String SETTING = "tax.income-tax";

    record Item(String description, String kind, BigDecimal amount, BigDecimal closingDifference) {
    }

    /** {@code assetRecoverable}: future taxable profit is probable, so a deferred tax asset may be recognised (PAS 12 ¶24). */
    record TaxInput(int yearNo, String fundCode, UUID orgUnitId, List<Item> items, boolean assetRecoverable) {
    }

    record Computation(int yearNo, String fundCode, BigDecimal accountingIncome, BigDecimal grossIncome, List<Item> items, BigDecimal taxableIncome,
            BigDecimal rate, BigDecimal mcitRate, String rateBasis, BigDecimal regularTax, BigDecimal minimumTax, BigDecimal currentTax,
            boolean assetRecoverable, BigDecimal deferredUnrecognised, BigDecimal deferredRequired, BigDecimal deferredCurrent, BigDecimal deferredAdjustment,
            BigDecimal taxExpense, BigDecimal nolcoApplied, BigDecimal netTaxableIncome, BigDecimal taxDue, BigDecimal mcitCredit, BigDecimal newNolco,
            BigDecimal newExcessMcit, BigDecimal carryoverAsset, List<TaxCarryovers.Applied> carryoversApplied) {
    }

    record TaxView(UUID id, String status, String journalNo, boolean mine, Computation computation) {
    }

    record Setting(BigDecimal rate, BigDecimal mcitRate, String basis) {
    }

    private final PfrsSupport s;
    private final CoaStatements coa;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final TaxCarryovers carryovers;

    IncomeTaxService(PfrsSupport s, CoaStatements coa, ConfigLookup config, ObjectMapper json, TaxCarryovers carryovers) {
        this.s = s;
        this.coa = coa;
        this.config = config;
        this.json = json;
        this.carryovers = carryovers;
    }

    static Setting parse(String value, ObjectMapper json) {
        Setting v;
        try {
            v = json.readValue(value, Setting.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give JSON like {\"rate\": 0.25, \"mcitRate\": 0.02, \"basis\": \"the law or ruling\"}");
        }
        if (v.rate() == null || v.rate().signum() < 0 || v.rate().compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("The rate is from 0 to below 1, e.g. 0.25 for 25%");
        }
        if (v.mcitRate() == null || v.mcitRate().signum() < 0 || v.mcitRate().compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("Give the minimum corporate income tax rate (mcitRate), 0 if it does not apply, e.g. 0.02 for 2%");
        }
        if (v.basis() == null || v.basis().isBlank()) {
            throw new IllegalArgumentException("Give the basis of the rate");
        }
        return v;
    }

    @Transactional(readOnly = true)
    public Computation preview(int yearNo, String fundCode, List<Item> items, boolean assetRecoverable) {
        s.access.require(StatementService.READ);
        return compute(yearNo, s.fund(fundCode), items == null ? List.of() : items, assetRecoverable);
    }

    private Computation compute(int yearNo, String fund, List<Item> items, boolean recoverable) {
        var end = LocalDate.of(yearNo, 12, 31);
        var setting = parse(config.effective(SETTING, end).orElseThrow(() -> new Errors.RuleViolation("RATE_NOT_SET",
                "No approved " + SETTING + " is in force on " + end + "; ask Accounting to set the income tax rate")).value(), json);
        for (var i : items) {
            PfrsSupport.required(i.description(), "Describe each reconciling item");
            if (!"PERMANENT".equals(i.kind()) && !"TEMPORARY".equals(i.kind())) {
                throw new Errors.RuleViolation("KIND_INVALID", "A reconciling item is a permanent or a temporary difference");
            }
            if (i.amount() == null || i.amount().scale() > 2 || (i.closingDifference() != null && i.closingDifference().scale() > 2)) {
                throw new Errors.RuleViolation("AMOUNT_INVALID", "Give each item's amount in pesos and centavos");
            }
        }
        var report = coa.run("COA_SCI", yearNo, 12, fund, 0);
        var income = line(report, "INCOME/(LOSS) BEFORE");
        var gross = line(report, "Total Income");
        var taxable = income.add(items.stream().map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        var rate = setting.rate();
        // NOLCO of earlier years first reduces the taxable income; the tax due is the higher of the regular tax and the minimum
        // corporate income tax on gross income (NIRC Sec. 27(A), (E)), less excess MCIT of earlier years credited against the regular tax
        var carried = carryovers.apply(yearNo, fund, taxable.setScale(2, RoundingMode.HALF_UP), gross, rate, setting.mcitRate());
        var regular = carried.regularTax();
        var minimum = gross.signum() > 0 ? gross.multiply(setting.mcitRate()).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2);
        var current = carried.currentTax();
        var differences = items.stream().filter(i -> "TEMPORARY".equals(i.kind()) && i.closingDifference() != null).map(Item::closingDifference)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // temporary differences, and unused tax losses and credits carried forward (PAS 12 ¶34)
        var full = differences.multiply(rate).setScale(2, RoundingMode.HALF_UP).add(carried.carryoverAsset());
        // a deferred tax asset only to the extent future taxable profit is probable (PAS 12 ¶24); a liability always
        var required = full.signum() > 0 && !recoverable ? BigDecimal.ZERO.setScale(2) : full;
        var unrecognised = full.subtract(required);
        // asset debit-positive, liability credit: net debit-positive
        var held = s.credit(EVENT, "DEFERRED_ASSET", fund, end).negate().subtract(s.credit(EVENT, "DEFERRED_LIABILITY", fund, end));
        var adjustment = required.subtract(held);
        return new Computation(yearNo, fund, income.setScale(2, RoundingMode.HALF_UP), gross.setScale(2, RoundingMode.HALF_UP), items,
                taxable.setScale(2, RoundingMode.HALF_UP), rate, setting.mcitRate(), setting.basis(), regular, minimum, current, recoverable, unrecognised, required,
                held, adjustment, current.subtract(adjustment), carried.nolcoApplied(), carried.netTaxable(), carried.taxDue(), carried.mcitCredit(),
                carried.newNolco(), carried.newExcessMcit(), carried.carryoverAsset(), carried.applied());
    }

    private static BigDecimal line(StatementService.Report report, String label) {
        return report.lines().stream().filter(l -> l.label().startsWith(label) && l.amount() != null).map(StatementLayout.Result::amount).findFirst()
                .orElse(BigDecimal.ZERO);
    }

    @Transactional
    public TaxView propose(TaxInput in) {
        s.access.require(StatementService.MANAGE);
        var fund = s.fund(in.fundCode());
        var end = LocalDate.of(in.yearNo(), 12, 31);
        var unit = s.unit(in.orgUnitId(), end.isAfter(s.clock.today()) ? s.clock.today() : end);
        var items = in.items() == null ? List.<Item>of() : in.items();
        var c = compute(in.yearNo(), fund, items, in.assetRecoverable());
        if (s.jdbc.sql("SELECT COUNT(*) FROM rpt.income_tax WHERE year_no = :y AND fund_code = :f").param("y", in.yearNo()).param("f", fund)
                .query(Integer.class).single() > 0) {
            throw new Errors.Conflict("TAX_EXISTS", "The income tax of " + in.yearNo() + " for the " + fund + " fund is already prepared");
        }
        var id = UUID.randomUUID();
        s.jdbc.sql("""
                INSERT INTO rpt.income_tax (public_id, year_no, fund_code, org_unit_id, accounting_income, gross_income, taxable_income, rate, mcit_rate,
                    regular_tax, minimum_tax, current_tax, asset_recoverable, deferred_unrecognised, deferred_required, deferred_current, deferred_adjustment,
                    status, prepared_by, prepared_at, nolco_applied, mcit_credit, carryover_asset)
                VALUES (:id, :y, :f, :u, :ai, :gi, :ti, :r, :mr, :rt, :mt, :ct, :rec, :un, :dr, :dc, :da, 'PENDING', :by, :at, :nolco, :mcit, :co)""").param("id", id)
                .param("nolco", c.nolcoApplied()).param("mcit", c.mcitCredit()).param("co", c.carryoverAsset())
                .param("y", in.yearNo()).param("f", fund).param("u", unit.id()).param("ai", c.accountingIncome()).param("gi", c.grossIncome())
                .param("ti", c.taxableIncome()).param("r", c.rate()).param("mr", c.mcitRate()).param("rt", c.regularTax()).param("mt", c.minimumTax())
                .param("ct", c.currentTax()).param("rec", c.assetRecoverable()).param("un", c.deferredUnrecognised())
                .param("dr", c.deferredRequired()).param("dc", c.deferredCurrent()).param("da", c.deferredAdjustment()).param("by", s.currentUser.requireId())
                .param("at", Timestamp.from(s.clock.now())).update();
        for (int i = 0; i < items.size(); i++) {
            var it = items.get(i);
            s.jdbc.sql("""
                    INSERT INTO rpt.income_tax_item (income_tax_id, line_no, description, kind, amount, closing_difference)
                    SELECT id, :n, :d, :k, :a, :c FROM rpt.income_tax WHERE public_id = :id""").param("n", i + 1).param("d", it.description().trim())
                    .param("k", it.kind()).param("a", it.amount()).param("c", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL,
                            "TEMPORARY".equals(it.kind()) ? it.closingDifference() : null)).param("id", id).update();
        }
        var taxId = s.jdbc.sql("SELECT id FROM rpt.income_tax WHERE public_id = :id").param("id", id).query(Long.class).single();
        carryovers.record(taxId, in.yearNo(), fund, new TaxCarryovers.Result(c.nolcoApplied(), c.netTaxableIncome(), c.regularTax(), c.taxDue(), c.mcitCredit(),
                c.currentTax(), c.newNolco(), c.newExcessMcit(), c.carryoverAsset(), c.carryoversApplied()));
        s.audit.record(AuditEntry.of("financialreporting", "tax", "INCOME_TAX_PROPOSED").object("IncomeTax", id)
                .after(Map.of("year", in.yearNo(), "currentTax", c.currentTax().toPlainString(), "deferred", c.deferredAdjustment().toPlainString())).build());
        s.approvals.submit(FrApprovals.TAX, id, "Income tax " + in.yearNo() + ", " + fund + " fund (PAS 12)", c.currentTax(), fund, unit.id());
        return get(id);
    }

    @Transactional
    public TaxView approve(UUID id) {
        s.requireApprover("income_tax", id, "Income tax");
        if (!s.approvals.proceed(FrApprovals.TAX, id)) {
            return get(id);
        }
        var t = get(id);
        var c = t.computation();
        var end = LocalDate.of(c.yearNo(), 12, 31);
        var date = end.isAfter(s.clock.today()) ? s.clock.today() : end;
        var fund = c.fundCode();
        var unit = s.org.unit(s.jdbc.sql("SELECT org_unit_id FROM rpt.income_tax WHERE public_id = :id").param("id", id).query(Long.class).single())
                .orElseThrow().publicId();
        var expense = s.rules.account(EVENT, "EXPENSE", fund, null, date);
        var lines = new ArrayList<PostingApi.Line>();
        var text = "Income tax for " + c.yearNo() + " (PAS 12)";
        if (c.currentTax().signum() > 0) {
            lines.add(new PostingApi.Line(expense, fund, unit, c.currentTax(), null, "Current tax", null, null));
            lines.add(new PostingApi.Line(s.rules.account(EVENT, "PAYABLE", fund, null, date), fund, unit, null, c.currentTax(), "Current tax", null, null));
        }
        var adj = c.deferredAdjustment();
        if (adj.signum() != 0) {
            var deferred = s.rules.account(EVENT, c.deferredRequired().signum() >= 0 ? "DEFERRED_ASSET" : "DEFERRED_LIABILITY", fund, null, date);
            lines.add(new PostingApi.Line(adj.signum() > 0 ? deferred : expense, fund, unit, adj.abs(), null, "Deferred tax", null, null));
            lines.add(new PostingApi.Line(adj.signum() > 0 ? expense : deferred, fund, unit, null, adj.abs(), "Deferred tax", null, null));
        }
        PostingApi.Posted journal = null;
        if (!lines.isEmpty()) {
            journal = s.posting.post(s.withSource(new PostingApi.PostingRequest("financialreporting", "INCOME_TAX", "IT " + c.yearNo() + " " + fund, "APPROVED",
                    "income-tax:" + id, date, s.clock.today(), false, text, lines), "income_tax", id));
        }
        s.markApproved("income_tax", id, journal);
        s.audit.record(AuditEntry.of("financialreporting", "tax", "INCOME_TAX_APPROVED").object("IncomeTax", id).severity(AuditEntry.Severity.HIGH).build());
        return get(id);
    }

    @Transactional(readOnly = true)
    public List<TaxView> list() {
        s.access.require(StatementService.READ);
        return s.jdbc.sql("SELECT public_id FROM rpt.income_tax ORDER BY year_no DESC, fund_code").query(UUID.class).list().stream().map(this::get).toList();
    }

    private TaxView get(UUID id) {
        var me = s.currentUser.requireId();
        var items = s.jdbc.sql("""
                SELECT i.description, i.kind, i.amount, i.closing_difference FROM rpt.income_tax_item i JOIN rpt.income_tax t ON t.id = i.income_tax_id
                WHERE t.public_id = :id ORDER BY i.line_no""").param("id", id)
                .query((rs, n) -> new Item(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4))).list();
        return s.jdbc.sql("""
                SELECT year_no, fund_code, accounting_income, gross_income, taxable_income, rate, mcit_rate, regular_tax, minimum_tax, current_tax,
                       asset_recoverable, deferred_unrecognised, deferred_required, deferred_current, deferred_adjustment, status, journal_no, prepared_by,
                       nolco_applied, mcit_credit, carryover_asset, id
                FROM rpt.income_tax WHERE public_id = :id""").param("id", id).query((rs, n) -> {
                    var taxId = rs.getLong(22);
                    return new TaxView(id, rs.getString(16), rs.getString(17),
                rs.getLong(18) == me, new Computation(rs.getInt(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4), items, rs.getBigDecimal(5),
                rs.getBigDecimal(6), rs.getBigDecimal(7), null, rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBoolean(11),
                rs.getBigDecimal(12), rs.getBigDecimal(13), rs.getBigDecimal(14), rs.getBigDecimal(15), rs.getBigDecimal(10).subtract(rs.getBigDecimal(15)),
                rs.getBigDecimal(19), rs.getBigDecimal(5).subtract(rs.getBigDecimal(19)), rs.getBigDecimal(10).add(rs.getBigDecimal(20)), rs.getBigDecimal(20),
                carryovers.arising(taxId, "NOLCO"), carryovers.arising(taxId, "MCIT"), rs.getBigDecimal(21), carryovers.usedBy(taxId)));
                })
                .optional().orElseThrow(() -> new Errors.NotFound("Income tax " + id));
    }
}

/** Checks the income tax setting when proposed and at approval. */
@Component
class IncomeTaxSettingValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    IncomeTaxSettingValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return IncomeTaxService.SETTING.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            IncomeTaxService.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

/**
 * When each revenue stream is recognised (PFRS 15 ¶31-38; CL-002), from setting {@value #SETTING}: shown on screen and
 * printed in the accounting-policies note.
 */
@Component
class RevenueRecognition implements NoteSchedule {

    static final String SETTING = "rev.recognition-points";
    static final Map<String, String> POINTS = Map.of("ON_DRAW", "When the draw is held", "ON_SALE", "When the ticket is sold", "ON_INVOICE",
            "When the bill is issued", "ON_DELIVERY", "When the goods or services are delivered", "ON_COLLECTION", "When cash is collected", "OVER_TIME",
            "Over the period the service is given");

    record Point(String stream, String point, String basis) {
    }

    record PointView(String stream, String point, String pointText, String basis) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final BusinessClock clock;

    RevenueRecognition(ConfigLookup config, ObjectMapper json, AccessGuard access, BusinessClock clock) {
        this.config = config;
        this.json = json;
        this.access = access;
        this.clock = clock;
    }

    static List<Point> parse(String value, ObjectMapper json) {
        List<Point> points;
        try {
            points = json.readValue(value, new TypeReference<List<Point>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of {\"stream\": \"...\", \"point\": \"ON_DRAW\", \"basis\": \"...\"}");
        }
        if (points.isEmpty()) {
            throw new IllegalArgumentException("List at least one revenue stream");
        }
        for (var p : points) {
            if (p.stream() == null || p.stream().isBlank() || p.basis() == null || p.basis().isBlank()) {
                throw new IllegalArgumentException("Each stream needs its name and the basis of its recognition point");
            }
            if (!POINTS.containsKey(p.point())) {
                throw new IllegalArgumentException("The point of " + p.stream() + " is one of " + String.join(", ", new java.util.TreeSet<>(POINTS.keySet())));
            }
        }
        if (points.stream().map(Point::stream).distinct().count() != points.size()) {
            throw new IllegalArgumentException("Each stream is listed once");
        }
        return points;
    }

    /** The points in force on a date; empty if none approved. */
    public List<PointView> points(LocalDate date) {
        access.require(StatementService.READ);
        return pointsOn(date);
    }

    private List<PointView> pointsOn(LocalDate date) {
        return config.effective(SETTING, date).map(v -> parse(v.value(), json)).orElse(List.of()).stream()
                .map(p -> new PointView(p.stream(), p.point(), POINTS.get(p.point()), p.basis())).toList();
    }

    @Override
    public String code() {
        return "PFRS_REVENUE_RECOGNITION";
    }

    @Override
    public String title() {
        return "Revenue recognition by stream (PFRS 15)";
    }

    @Override
    public String permission() {
        return StatementService.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Revenue stream", "Recognised", "Basis");
    }

    @Override
    public List<List<String>> rows(LocalDate asOf) {
        return pointsOn(asOf).stream().map(p -> List.of(p.stream(), p.pointText(), p.basis())).toList();
    }
}

/** Checks the revenue recognition points when proposed and at approval. */
@Component
class RevenueRecognitionValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    RevenueRecognitionValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return RevenueRecognition.SETTING.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            RevenueRecognition.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

@RestController
@RequestMapping("/api/v1/reports/pfrs")
class PfrsController {

    private final GovernmentGrantService grants;
    private final LeaveAccrualService leave;
    private final IncomeTaxService tax;
    private final RevenueRecognition revenue;
    private final BusinessClock clock;

    PfrsController(GovernmentGrantService grants, LeaveAccrualService leave, IncomeTaxService tax, RevenueRecognition revenue, BusinessClock clock) {
        this.grants = grants;
        this.leave = leave;
        this.tax = tax;
        this.revenue = revenue;
        this.clock = clock;
    }

    @GetMapping("/grants")
    public List<GovernmentGrantService.GrantView> grants() {
        return grants.list();
    }

    @PostMapping("/grants")
    @ResponseStatus(HttpStatus.CREATED)
    public GovernmentGrantService.GrantView createGrant(@RequestBody GovernmentGrantService.GrantInput in) {
        return grants.create(in);
    }

    @PostMapping("/grants/{id}/approve")
    public GovernmentGrantService.GrantView approveGrant(@PathVariable UUID id) {
        return grants.approve(id);
    }

    @PostMapping("/grants/{id}/recognitions")
    public GovernmentGrantService.GrantView recognise(@PathVariable UUID id, @RequestBody GovernmentGrantService.RecognitionInput in) {
        return grants.recognise(id, in);
    }

    @PostMapping("/grant-recognitions/{id}/approve")
    public GovernmentGrantService.GrantView approveRecognition(@PathVariable UUID id) {
        return grants.approveRecognition(id);
    }

    @GetMapping("/leave-accruals/preview")
    public LeaveAccrualService.Preview leavePreview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam String fund) {
        return leave.preview(asOf, fund);
    }

    @GetMapping("/leave-accruals")
    public List<LeaveAccrualService.AccrualView> leaveAccruals() {
        return leave.list();
    }

    @PostMapping("/leave-accruals")
    public LeaveAccrualService.AccrualView proposeLeave(@RequestBody LeaveAccrualService.AccrualInput in) {
        return leave.propose(in);
    }

    @PostMapping("/leave-accruals/{id}/approve")
    public LeaveAccrualService.AccrualView approveLeave(@PathVariable UUID id) {
        return leave.approve(id);
    }

    @PostMapping("/income-tax/preview")
    public IncomeTaxService.Computation taxPreview(@RequestBody IncomeTaxService.TaxInput in) {
        return tax.preview(in.yearNo(), in.fundCode(), in.items(), in.assetRecoverable());
    }

    @GetMapping("/income-tax")
    public List<IncomeTaxService.TaxView> taxes() {
        return tax.list();
    }

    @PostMapping("/income-tax")
    public IncomeTaxService.TaxView proposeTax(@RequestBody IncomeTaxService.TaxInput in) {
        return tax.propose(in);
    }

    @PostMapping("/income-tax/{id}/approve")
    public IncomeTaxService.TaxView approveTax(@PathVariable UUID id) {
        return tax.approve(id);
    }

    @GetMapping("/revenue-recognition")
    public List<RevenueRecognition.PointView> revenue(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return revenue.points(date == null ? clock.today() : date);
    }
}
