package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The GAM property forms of TOR 22.9.1 that are reports over the register, for PPE and semi-expendable property alike
 * ({@code kind} PPE or SEMI_EXPENDABLE):
 * <ul>
 * <li>Report of Lost, Stolen, Damaged or Destroyed Property (RLSDDP, RLSDDSP; (6), (25));</li>
 * <li>Inventory and Inspection Report of Unserviceable Property (IIRUP, IIRUSP; (8), (26)), with the disposal of each;</li>
 * <li>Waste Material Report (WMR; (5)): what approved disposals let go, and the record of sale;</li>
 * <li>Report on Semi-expendable Property Issued (RSPI; (23)): the ICS issued in a period;</li>
 * <li>Receipt of Returned Property and of Returned Semi-expendable Property (RRP, RRSP; (12), (22));</li>
 * <li>Semi-expendable Property Ledger Card (SPLC; (19)): receipts, issues and the balance in store, per class;</li>
 * <li>the Report on Lease of Real Properties ((16)), over the lease register kept here.</li>
 * </ul>
 * Amounts: the carrying amount is cost less accumulated depreciation and impairment as they stand now.
 */
@Service
class PropertyForms {

    private final JdbcClient jdbc;
    private final EmployeeDirectory employees;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    PropertyForms(JdbcClient jdbc, EmployeeDirectory employees, OrgDirectory org, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit) {
        this.jdbc = jdbc;
        this.employees = employees;
        this.org = org;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record LossRow(LocalDate reported, String propertyNo, String description, String classCode, String kind, String status, String custodian,
            String orgUnitCode, BigDecimal cost, BigDecimal carryingAmount, String circumstances) {
    }

    record UnserviceableRow(LocalDate acquired, String propertyNo, String description, String classCode, String kind, int quantity, BigDecimal unitCost,
            BigDecimal totalCost, BigDecimal accumulatedDepreciation, BigDecimal accumulatedImpairment, BigDecimal carryingAmount, String orgUnitCode,
            String remarks, String disposalNo, String disposalMode, LocalDate disposalDate, String disposalStatus, BigDecimal proceeds) {
    }

    record WasteRow(String disposalNo, LocalDate disposalDate, String mode, String propertyNo, String description, int quantity, String unit,
            BigDecimal cost, BigDecimal carryingAmount, BigDecimal proceeds, String reason) {
    }

    record IssuedRow(String icsNo, LocalDate issued, String orgUnitCode, String custodian, String propertyNo, String description, int quantity,
            String unit, BigDecimal unitCost, BigDecimal amount) {
    }

    record ReturnedRow(String ptrNo, LocalDate returned, String propertyNo, String description, String kind, String returnedBy, String orgUnitCode,
            BigDecimal cost, String condition, String reason) {
    }

    record LedgerLine(LocalDate date, String reference, String propertyNo, String description, int receiptQty, BigDecimal receiptAmount, int issueQty,
            BigDecimal issueAmount, int balanceQty, BigDecimal balanceAmount, String party) {
    }

    record LedgerCard(String classCode, String className, LocalDate from, LocalDate to, int openingQty, BigDecimal openingAmount, List<LedgerLine> lines,
            int closingQty, BigDecimal closingAmount) {
    }

    record Totals(BigDecimal cost, BigDecimal carryingAmount, BigDecimal proceeds) {
    }

    record Report<T>(String title, LocalDate from, LocalDate to, String kind, List<T> rows, Totals totals) {
    }

    // --- RLSDDP / RLSDDSP ---

    @Transactional(readOnly = true)
    public Report<LossRow> losses(String kind, LocalDate from, LocalDate to) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "a.org_unit_id", "a.fund_code", "sc");
        var k = kind(kind);
        var range = range(from, to);
        var rows = jdbc.sql("""
                SELECT e.event_date, a.property_no, a.description, c.code, c.kind, e.status_after, e.custodian_id, e.org_unit_id, a.acquisition_cost,
                    a.acquisition_cost - a.accumulated_depreciation - a.accumulated_impairment, e.remarks
                FROM fa.asset_event e JOIN fa.asset a ON a.id = e.asset_id JOIN fa.asset_class c ON c.id = a.class_id
                WHERE e.event_type = 'STATUS' AND e.status_after IN ('LOST', 'STOLEN', 'DAMAGED', 'DESTROYED') AND e.event_date BETWEEN :from AND :to
                  AND (:kind IS NULL OR c.kind = :kind) AND\s""" + f.sql()
                + " ORDER BY e.event_date, a.property_no").param("from", range[0]).param("to", range[1]).param("kind", k).params(f.params())
                .query((rs, n) -> new LossRow(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), employee(rs.getObject(7, Long.class)), unit(rs.getObject(8, Long.class)), s(rs.getBigDecimal(9)), s(rs.getBigDecimal(10)),
                        rs.getString(11))).list();
        return new Report<>(title("SEMI_EXPENDABLE".equals(k) ? "RLSDDSP" : "RLSDDP"), range[0], range[1], k, rows,
                new Totals(sum(rows, LossRow::cost), sum(rows, LossRow::carryingAmount), null));
    }

    // --- IIRUP / IIRUSP ---

    @Transactional(readOnly = true)
    public Report<UnserviceableRow> unserviceable(String kind, LocalDate asOf) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "a.org_unit_id", "a.fund_code", "sc");
        var k = kind(kind);
        var date = asOf == null ? clock.today() : asOf;
        // unserviceable now, or disposed in the year after being reported unserviceable
        var rows = jdbc.sql("""
                SELECT a.acquisition_date, a.property_no, a.description, c.code, c.kind, a.acquisition_cost, a.accumulated_depreciation,
                    a.accumulated_impairment, a.org_unit_id,
                    (SELECT TOP 1 e.remarks FROM fa.asset_event e WHERE e.asset_id = a.id AND e.event_type = 'STATUS' AND e.status_after = 'UNSERVICEABLE'
                     ORDER BY e.event_date DESC, e.id DESC),
                    d.doc_no, d.mode, d.disposal_date, d.status, dl.proceeds
                FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id
                OUTER APPLY (SELECT TOP 1 x.* FROM fa.disposal_line x JOIN fa.disposal y ON y.id = x.disposal_id
                             WHERE x.asset_id = a.id AND y.status IN ('DRAFT', 'PENDING', 'APPROVED') ORDER BY y.id DESC) dl
                LEFT JOIN fa.disposal d ON d.id = dl.disposal_id
                WHERE (:kind IS NULL OR c.kind = :kind)
                  AND (a.status = 'UNSERVICEABLE'
                       OR (a.status = 'DISPOSED' AND YEAR(d.disposal_date) = YEAR(:asOf) AND EXISTS (SELECT 1 FROM fa.asset_event e WHERE e.asset_id = a.id
                           AND e.event_type = 'STATUS' AND e.status_after = 'UNSERVICEABLE'))) AND\s""" + f.sql()
                + " ORDER BY a.property_no").param("kind", k).param("asOf", date).params(f.params())
                .query((rs, n) -> {
                    var cost = s(rs.getBigDecimal(6));
                    var accum = s(rs.getBigDecimal(7));
                    var imp = s(rs.getBigDecimal(8));
                    return new UnserviceableRow(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), 1, cost,
                            cost, accum, imp, cost.subtract(accum).subtract(imp), unit(rs.getLong(9)), rs.getString(10), rs.getString(11), rs.getString(12),
                            rs.getObject(13, LocalDate.class), rs.getString(14), rs.getBigDecimal(15) == null ? null : s(rs.getBigDecimal(15)));
                }).list();
        return new Report<>(title("SEMI_EXPENDABLE".equals(k) ? "IIRUSP" : "IIRUP"), null, date, k, rows,
                new Totals(sum(rows, UnserviceableRow::totalCost), sum(rows, UnserviceableRow::carryingAmount),
                        rows.stream().map(UnserviceableRow::proceeds).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2)));
    }

    // --- WMR ---

    @Transactional(readOnly = true)
    public Report<WasteRow> wasteMaterials(LocalDate from, LocalDate to) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "a.org_unit_id", "a.fund_code", "sc");
        var range = range(from, to);
        var rows = jdbc.sql("""
                SELECT d.doc_no, d.disposal_date, d.mode, a.property_no, a.description, a.unit, COALESCE(dl.cost, a.acquisition_cost),
                    COALESCE(dl.cost - dl.accumulated, a.acquisition_cost - a.accumulated_depreciation - a.accumulated_impairment), dl.proceeds, d.reason
                FROM fa.disposal d JOIN fa.disposal_line dl ON dl.disposal_id = d.id JOIN fa.asset a ON a.id = dl.asset_id
                WHERE d.status = 'APPROVED' AND d.disposal_date BETWEEN :from AND :to AND\s""" + f.sql()
                + " ORDER BY d.disposal_date, d.doc_no, a.property_no").param("from", range[0]).param("to", range[1]).params(f.params())
                .query((rs, n) -> new WasteRow(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4), rs.getString(5), 1,
                        rs.getString(6), s(rs.getBigDecimal(7)), s(rs.getBigDecimal(8)), s(rs.getBigDecimal(9)), rs.getString(10))).list();
        return new Report<>(title("WMR"), range[0], range[1], null, rows,
                new Totals(sum(rows, WasteRow::cost), sum(rows, WasteRow::carryingAmount), sum(rows, WasteRow::proceeds)));
    }

    // --- RSPI ---

    @Transactional(readOnly = true)
    public Report<IssuedRow> semiExpendableIssued(LocalDate from, LocalDate to) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "acc.org_unit_id", "acc.fund_code", "sc");
        var range = range(from, to);
        var rows = jdbc.sql("""
                SELECT acc.doc_no, acc.issue_date, acc.org_unit_id, acc.employee_id, a.property_no, a.description, a.unit, a.acquisition_cost
                FROM fa.accountability acc JOIN fa.accountability_line l ON l.accountability_id = acc.id JOIN fa.asset a ON a.id = l.asset_id
                WHERE acc.doc_type = 'ICS' AND acc.status IN ('ISSUED', 'ACKNOWLEDGED', 'CLOSED') AND acc.issue_date BETWEEN :from AND :to AND\s""" + f.sql()
                + " ORDER BY acc.issue_date, acc.doc_no, a.property_no").param("from", range[0]).param("to", range[1]).params(f.params())
                .query((rs, n) -> new IssuedRow(rs.getString(1), rs.getObject(2, LocalDate.class), unit(rs.getLong(3)), employee(rs.getLong(4)),
                        rs.getString(5), rs.getString(6), 1, rs.getString(7), s(rs.getBigDecimal(8)), s(rs.getBigDecimal(8)))).list();
        return new Report<>(title("RSPI"), range[0], range[1], "SEMI_EXPENDABLE", rows, new Totals(sum(rows, IssuedRow::amount), null, null));
    }

    // --- RRP / RRSP ---

    @Transactional(readOnly = true)
    public Report<ReturnedRow> returned(String kind, LocalDate from, LocalDate to) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "a.org_unit_id", "a.fund_code", "sc");
        var k = kind(kind);
        var range = range(from, to);
        var rows = jdbc.sql("""
                SELECT e.doc_no, e.event_date, a.property_no, a.description, c.kind, t.from_employee_id, e.org_unit_id, a.acquisition_cost, e.status_after,
                    e.remarks
                FROM fa.asset_event e JOIN fa.asset a ON a.id = e.asset_id JOIN fa.asset_class c ON c.id = a.class_id
                LEFT JOIN fa.property_transfer t ON t.doc_no = e.doc_no
                WHERE e.event_type = 'RETURNED' AND e.event_date BETWEEN :from AND :to AND (:kind IS NULL OR c.kind = :kind) AND\s""" + f.sql()
                + " ORDER BY e.event_date, e.doc_no, a.property_no").param("from", range[0]).param("to", range[1]).param("kind", k).params(f.params())
                .query((rs, n) -> new ReturnedRow(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4), rs.getString(5),
                        employee(rs.getObject(6, Long.class)), unit(rs.getObject(7, Long.class)), s(rs.getBigDecimal(8)), rs.getString(9), rs.getString(10)))
                .list();
        return new Report<>(title("SEMI_EXPENDABLE".equals(k) ? "RRSP" : "RRP"), range[0], range[1], k, rows,
                new Totals(sum(rows, ReturnedRow::cost), null, null));
    }

    // --- SPLC ---

    /** Receipts (acquired, returned) and issues (ICS, disposals) of one semi-expendable class, with the balance in store. */
    @Transactional(readOnly = true)
    public LedgerCard ledgerCard(String classCode, LocalDate from, LocalDate to) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "a.org_unit_id", "a.fund_code", "sc");
        var range = range(from, to);
        var cls = jdbc.sql("SELECT id, code, name, kind FROM fa.asset_class WHERE code = :c").param("c", classCode == null ? "" : classCode.trim())
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Asset class " + classCode));
        if (!"SEMI_EXPENDABLE".equals(cls[3])) {
            throw new Errors.RuleViolation("NOT_SEMI_EXPENDABLE", "The ledger card is for a semi-expendable class");
        }
        // +1 into store, -1 out of it
        var moves = jdbc.sql("""
                SELECT e.event_date, e.event_type, e.doc_type, e.doc_no, a.property_no, a.description, a.acquisition_cost, e.custodian_id, e.id
                FROM fa.asset_event e JOIN fa.asset a ON a.id = e.asset_id
                WHERE a.class_id = :cls AND e.event_type IN ('ACQUIRED', 'ISSUED', 'RETURNED', 'DISPOSED', 'VOIDED') AND e.event_date <= :to AND\s""" + f.sql()
                + " ORDER BY e.event_date, e.id").param("cls", cls[0]).param("to", range[1]).params(f.params())
                .query((rs, n) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getBigDecimal(7), rs.getObject(8, Long.class)}).list();
        int qty = 0;
        var amount = BigDecimal.ZERO;
        int openQty = 0;
        var openAmount = BigDecimal.ZERO;
        var lines = new ArrayList<LedgerLine>();
        for (var m : moves) {
            var date = (LocalDate) m[0];
            var type = (String) m[1];
            var cost = s((BigDecimal) m[6]);
            // a voided ICS brings the item back into store; a disposal from store takes it out
            int sign = switch (type) {
                case "ACQUIRED", "RETURNED", "VOIDED" -> 1;
                default -> -1;
            };
            if ("VOIDED".equals(type) && !"ICS".equals(m[2])) {
                continue;
            }
            qty += sign;
            amount = amount.add(cost.multiply(BigDecimal.valueOf(sign)));
            if (date.isBefore(range[0])) {
                openQty = qty;
                openAmount = amount;
                continue;
            }
            lines.add(new LedgerLine(date, (m[2] == null ? "" : m[2] + " ") + (m[3] == null ? "" : m[3]), (String) m[4], (String) m[5], sign > 0 ? 1 : 0,
                    sign > 0 ? cost : BigDecimal.ZERO.setScale(2), sign < 0 ? 1 : 0, sign < 0 ? cost : BigDecimal.ZERO.setScale(2), qty, amount.setScale(2),
                    "ISSUED".equals(type) ? employee((Long) m[7]) : null));
        }
        return new LedgerCard((String) cls[1], (String) cls[2], range[0], range[1], openQty, openAmount.setScale(2), lines, qty, amount.setScale(2));
    }

    // --- leases of real property ---

    record LeaseInput(String role, String property, String location, BigDecimal areaSqm, UUID assetId, String party, String contractNo, LocalDate startDate,
            LocalDate endDate, BigDecimal monthlyRental, BigDecimal deposit, String escalation, String fundCode, UUID orgUnitId, String remarks) {
    }

    record LeaseRow(UUID id, String role, String property, String location, BigDecimal areaSqm, String propertyNo, String party, String contractNo,
            LocalDate startDate, LocalDate endDate, BigDecimal monthlyRental, BigDecimal annualRental, BigDecimal deposit, String escalation, String fundCode,
            String orgUnitCode, String status, LocalDate terminatedOn, long monthsRemaining, boolean expiringSoon, String remarks) {
    }

    record LeaseReport(LocalDate asOf, List<LeaseRow> asLessor, List<LeaseRow> asLessee, BigDecimal monthlyIncome, BigDecimal monthlyExpense) {
    }

    @Transactional
    public LeaseRow createLease(LeaseInput in) {
        access.requireAny(Fa.MANAGE);
        var p = new ArrayList<DomainException.Violation>();
        var role = in.role() == null ? "" : in.role().trim().toUpperCase(Locale.ROOT);
        if (!role.equals("LESSOR") && !role.equals("LESSEE")) {
            p.add(v("role", "INVALID_ROLE", "PCSO is the LESSOR or the LESSEE"));
        }
        for (var f : List.of(new String[] {"property", in.property()}, new String[] {"location", in.location()}, new String[] {"party", in.party()},
                new String[] {"contractNo", in.contractNo()})) {
            if (f[1] == null || f[1].isBlank()) {
                p.add(v(f[0], "REQUIRED", "Give the " + f[0]));
            }
        }
        if (in.startDate() == null || in.endDate() == null || in.endDate().isBefore(in.startDate())) {
            p.add(v("endDate", "INVALID_TERM", "The lease starts on or before it ends"));
        }
        if (in.monthlyRental() == null || in.monthlyRental().signum() < 0 || in.monthlyRental().stripTrailingZeros().scale() > 2) {
            p.add(v("monthlyRental", "INVALID_AMOUNT", "A monthly rental in centavos"));
        }
        var fund = in.fundCode() == null ? null : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (fund == null || !org.fundIsActive(fund)) {
            p.add(v("fundCode", "UNKNOWN_FUND", "Choose an active fund"));
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), clock.today());
        if (unit.isEmpty()) {
            p.add(v("orgUnitId", "UNKNOWN_ORG_UNIT", "Choose the office responsible"));
        }
        Long assetId = null;
        if (in.assetId() != null) {
            assetId = jdbc.sql("SELECT id FROM fa.asset WHERE public_id = :id").param("id", in.assetId()).query(Long.class).optional().orElse(null);
            if (assetId == null) {
                p.add(v("assetId", "UNKNOWN_ASSET", "The property does not exist"));
            }
        }
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_LEASE", "The lease has errors", p);
        }
        access.require(Fa.MANAGE, AccessGuard.Scope.of(unit.get().id(), fund));
        var id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO fa.lease (public_id, role, property, location, area_sqm, asset_id, party, contract_no, start_date, end_date, monthly_rental,
                        deposit, escalation, fund_code, org_unit_id, status, remarks, created_by, created_at, row_version)
                    VALUES (:id, :role, :p, :loc, :area, :asset, :party, :no, :start, :end, :rent, :dep, :esc, :fund, :unit, 'ACTIVE', :rem, :by, :at, 0)
                    """).param("id", id).param("role", role).param("p", in.property().trim()).param("loc", in.location().trim()).param("area", in.areaSqm())
                    .param("asset", assetId).param("party", in.party().trim()).param("no", in.contractNo().trim()).param("start", in.startDate())
                    .param("end", in.endDate()).param("rent", in.monthlyRental()).param("dep", in.deposit()).param("esc", blank(in.escalation()))
                    .param("fund", fund).param("unit", unit.get().id()).param("rem", blank(in.remarks())).param("by", currentUser.requireId())
                    .param("at", utc(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("LEASE_EXISTS", "Contract " + in.contractNo().trim() + " is already registered");
        }
        audit.record(AuditEntry.of(Fa.MODULE, "lease", "LEASE_REGISTERED").object("Lease", id).transactionRef(in.contractNo().trim())
                .after(Map.of("role", role, "rental", in.monthlyRental().toPlainString())).build());
        return lease(id, clock.today());
    }

    @Transactional
    public LeaseRow terminateLease(UUID id, LocalDate on, String reason) {
        access.requireAny(Fa.MANAGE);
        var owner = jdbc.sql("SELECT org_unit_id, fund_code FROM fa.lease WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional().orElseThrow(() -> new Errors.NotFound("Lease"));
        access.requireRecord(Fa.MANAGE, (Long) owner[0], (String) owner[1], "Lease");
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the lease ends early");
        }
        var date = on == null ? clock.today() : on;
        var n = jdbc.sql("""
                UPDATE fa.lease SET status = 'TERMINATED', terminated_on = :on, remarks = CONCAT(COALESCE(remarks + ' · ', ''), :why),
                    row_version = row_version + 1 WHERE public_id = :id AND status = 'ACTIVE' AND start_date <= :on""").param("on", date)
                .param("why", "Terminated: " + reason.trim()).param("id", id).update();
        if (n != 1) {
            throw new Errors.Conflict("LEASE_STATUS", "Only an active lease that has started can be terminated");
        }
        audit.record(AuditEntry.of(Fa.MODULE, "lease", "LEASE_TERMINATED").object("Lease", id).reason(reason).build());
        return lease(id, clock.today());
    }

    /** Leases in force on {@code asOf}, as lessor and as lessee; leases ending within 90 days are flagged. */
    @Transactional(readOnly = true)
    public LeaseReport leases(LocalDate asOf) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "l.org_unit_id", "l.fund_code", "sc");
        var date = asOf == null ? clock.today() : asOf;
        var rows = jdbc.sql("""
                SELECT l.public_id FROM fa.lease l WHERE l.start_date <= :d AND l.end_date >= :d AND (l.terminated_on IS NULL OR l.terminated_on > :d)
                  AND\s""" + f.sql() + " ORDER BY l.role, l.end_date").param("d", date).params(f.params()).query(UUID.class).list().stream().map(id -> lease(id, date)).toList();
        var lessor = rows.stream().filter(r -> r.role().equals("LESSOR")).toList();
        var lessee = rows.stream().filter(r -> r.role().equals("LESSEE")).toList();
        return new LeaseReport(date, lessor, lessee, lessor.stream().map(LeaseRow::monthlyRental).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2),
                lessee.stream().map(LeaseRow::monthlyRental).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2));
    }

    private LeaseRow lease(UUID id, LocalDate asOf) {
        return jdbc.sql("""
                SELECT l.role, l.property, l.location, l.area_sqm, a.property_no, l.party, l.contract_no, l.start_date, l.end_date, l.monthly_rental, l.deposit,
                    l.escalation, l.fund_code, l.org_unit_id, l.status, l.terminated_on, l.remarks
                FROM fa.lease l LEFT JOIN fa.asset a ON a.id = l.asset_id WHERE l.public_id = :id""").param("id", id).query((rs, n) -> {
                    var end = rs.getObject(9, LocalDate.class);
                    var rent = s(rs.getBigDecimal(10));
                    var remaining = Math.max(0, java.time.temporal.ChronoUnit.MONTHS.between(asOf, end));
                    return new LeaseRow(id, rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5), rs.getString(6),
                            rs.getString(7), rs.getObject(8, LocalDate.class), end, rent, rent.multiply(BigDecimal.valueOf(12)).setScale(2),
                            rs.getBigDecimal(11) == null ? null : s(rs.getBigDecimal(11)), rs.getString(12), rs.getString(13), unit(rs.getLong(14)),
                            rs.getString(15), rs.getObject(16, LocalDate.class), remaining, !end.isAfter(asOf.plusDays(90)), rs.getString(17));
                }).single();
    }

    // --- helpers ---

    private final Map<Long, String> unitCodes = new java.util.concurrent.ConcurrentHashMap<>();

    private String unit(Long id) {
        return id == null ? null : unitCodes.computeIfAbsent(id, u -> org.unit(u).map(OrgDirectory.UnitRef::code).orElse("?"));
    }

    private String employee(Long id) {
        return id == null ? null : employees.findById(id).map(EmployeeDirectory.EmployeeRef::name).orElse(null);
    }

    private static final Map<String, String> TITLES = new HashMap<>(Map.of(
            "RLSDDP", "Report of Lost, Stolen, Damaged or Destroyed Property",
            "RLSDDSP", "Report of Lost, Stolen, Damaged or Destroyed Semi-expendable Property",
            "IIRUP", "Inventory and Inspection Report of Unserviceable Property",
            "IIRUSP", "Inventory and Inspection Report of Unserviceable Semi-expendable Property",
            "WMR", "Waste Material Report",
            "RSPI", "Report on Semi-expendable Property Issued",
            "RRP", "Receipt of Returned Property",
            "RRSP", "Receipt of Returned Semi-expendable Property"));

    private static String title(String code) {
        return code + " · " + TITLES.get(code);
    }

    private static String kind(String kind) {
        if (kind == null || kind.isBlank()) {
            return null;
        }
        var k = kind.trim().toUpperCase(Locale.ROOT);
        if (!k.equals("PPE") && !k.equals("SEMI_EXPENDABLE")) {
            throw new Errors.RuleViolation("INVALID_KIND", "Choose PPE or SEMI_EXPENDABLE");
        }
        return k;
    }

    private LocalDate[] range(LocalDate from, LocalDate to) {
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfYear(1) : from;
        if (f.isAfter(t)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The first date is on or before the last");
        }
        return new LocalDate[] {f, t};
    }

    private static <T> BigDecimal sum(List<T> rows, java.util.function.Function<T, BigDecimal> f) {
        return rows.stream().map(f).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal s(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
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
