package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Property reports: the asset master list (TOR 22.1.2), property cards (PC/SEPC, TOR 22.9.1(2), (18)), each employee's
 * accountability and its history (TOR 22.4.15), and lists by status: for repair, unserviceable (IIRUP), lost, stolen,
 * damaged or destroyed (RLSDDP) and under warranty (TOR 22.9.1(6), (8), (13), (14)); inactive property (TOR 22.4.12) and
 * the signed-in employee's own accountability (TOR 22.3.3).
 */
@Service
class FaReports {

    private final AssetRepository assets;
    private final AssetEventRepository events;
    private final AccountabilityRepository accountabilities;
    private final RegisterService register;
    private final EmployeeDirectory employees;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final ReportingDimensions dimensions;

    FaReports(AssetRepository assets, AssetEventRepository events, AccountabilityRepository accountabilities, RegisterService register,
            EmployeeDirectory employees, OrgDirectory org, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.currentUser = currentUser;
        this.assets = assets;
        this.events = events;
        this.accountabilities = accountabilities;
        this.register = register;
        this.employees = employees;
        this.org = org;
        this.access = access;
        this.clock = clock;
    }

    /** {@code coverage}: the reporting dimension covered (TOR 1.2; assets by their accountable office), empty for all offices. */
    record MasterList(List<RegisterService.AssetView> rows, BigDecimal cost, BigDecimal accumulated, BigDecimal bookValue, String coverage) {
    }

    /** Every registered asset; filters are optional (status, class, kind, office, text in number/description/serial). */
    @Transactional(readOnly = true)
    public MasterList masterList(String status, String classCode, String kind, String orgUnitCode, String q) {
        return masterList(status, classCode, kind, orgUnitCode, q, ReportingDimensions.By.ALL, null);
    }

    /** As above for the assets of the offices under a unit of a reporting dimension (TOR 1.2) as the structure stood on {@code asOf}. */
    @Transactional(readOnly = true)
    public MasterList masterList(String status, String classCode, String kind, String orgUnitCode, String q, ReportingDimensions.By dimension, LocalDate asOf) {
        var visible = access.requireAny(Fa.READ);
        var by = dimensions.filter(dimension, asOf == null ? clock.today() : asOf);
        var text = q == null || q.isBlank() ? null : q.trim().toLowerCase(Locale.ROOT);
        var rows = assets.register().stream().filter(a -> by.includes(a.getOrgUnitId()) && visible.allows(a.getOrgUnitId(), a.getFundCode())).map(register::view)
                .filter(a -> status == null || status.isBlank() ? !"DISPOSED".equals(a.status()) : a.status().equalsIgnoreCase(status))
                .filter(a -> classCode == null || classCode.isBlank() || a.classCode().equalsIgnoreCase(classCode))
                .filter(a -> kind == null || kind.isBlank() || a.kind().equalsIgnoreCase(kind))
                .filter(a -> orgUnitCode == null || orgUnitCode.isBlank() || orgUnitCode.equalsIgnoreCase(a.orgUnitCode()))
                .filter(a -> text == null || (a.propertyNo() + " " + a.description() + " " + (a.serialNo() == null ? "" : a.serialNo())).toLowerCase(Locale.ROOT)
                        .contains(text))
                .toList();
        return new MasterList(rows, rows.stream().map(RegisterService.AssetView::acquisitionCost).reduce(BigDecimal.ZERO, BigDecimal::add),
                rows.stream().map(RegisterService.AssetView::accumulatedDepreciation).reduce(BigDecimal.ZERO, BigDecimal::add),
                rows.stream().map(RegisterService.AssetView::bookValue).reduce(BigDecimal.ZERO, BigDecimal::add), by.label());
    }

    record CardLine(LocalDate date, String event, String docType, String docNo, String custodian, String orgUnitCode, BigDecimal amount,
            BigDecimal accumulated, String status, String remarks, java.time.Instant recordedAt) {
    }

    record PropertyCard(RegisterService.AssetView asset, List<CardLine> lines) {
    }

    @Transactional(readOnly = true)
    public PropertyCard card(UUID assetId) {
        access.requireAny(Fa.READ);
        var a = assets.findByPublicId(assetId).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.READ, a.getOrgUnitId(), a.getFundCode(), "Asset");
        var lines = events.card(a.getId()).stream().map(e -> new CardLine(e.getEventDate(), e.getEventType(), e.getDocType(), e.getDocNo(),
                e.getCustodianId() == null ? null : employees.findById(e.getCustodianId()).map(EmployeeDirectory.EmployeeRef::name).orElse(null),
                e.getOrgUnitId() == null ? null : org.unit(e.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), e.getAmount(), e.getAccumulatedAfter(),
                e.getStatusAfter(), e.getRemarks(), e.getCreatedAt())).toList();
        return new PropertyCard(register.view(a), lines);
    }

    record EmployeeItem(String propertyNo, String description, String kind, String docType, String docNo, LocalDate issued, LocalDate released,
            String releasedBy, BigDecimal cost, String status) {
    }

    record EmployeeAccountability(String employeeNo, String name, String position, LocalDate asOf, List<EmployeeItem> held, List<EmployeeItem> history,
            BigDecimal heldCost) {
    }

    /** What an employee holds as of a date, and everything they held before (TOR 22.4.15). */
    @Transactional(readOnly = true)
    public EmployeeAccountability employee(UUID employeeId, LocalDate asOf) {
        var visible = access.requireAny(Fa.READ);
        var emp = employees.find(employeeId).orElseThrow(() -> new Errors.NotFound("Employee"));
        if (!visible.allowsUnit(emp.orgUnitId())) { // the employee's office (Inc 166)
            throw access.outOfScope(Fa.READ, "Employee");
        }
        return accountability(emp, asOf, visible);
    }

    /**
     * The signed-in employee's own accountability (TOR 22.3.3): needs no property permission, only an employee record
     * linked to the sign-in (kept in the employee master).
     */
    @Transactional(readOnly = true)
    public EmployeeAccountability mine(LocalDate asOf) {
        var emp = employees.findByUser(currentUser.requireId()).orElseThrow(() -> new Errors.RuleViolation("NO_EMPLOYEE_RECORD",
                "Your sign-in is not linked to an employee record yet; ask the keeper of the employee master to link it."));
        return accountability(emp, asOf, DataScope.all());
    }

    private EmployeeAccountability accountability(EmployeeDirectory.EmployeeRef emp, LocalDate asOf, DataScope visible) {
        var date = asOf == null ? clock.today() : asOf;
        var held = new ArrayList<EmployeeItem>();
        var past = new ArrayList<EmployeeItem>();
        for (var acc : accountabilities.findByEmployeeIdOrderByIssueDateAsc(emp.id())) {
            if (acc.getDocNo() == null || acc.getIssueDate().isAfter(date) || acc.getStatus() == Accountability.Status.VOIDED
                    || acc.getStatus() == Accountability.Status.CANCELLED || !visible.allows(acc.getOrgUnitId(), acc.getFundCode())) {
                continue;
            }
            for (var l : acc.getLines()) {
                var a = assets.findById(l.getAssetId()).orElseThrow();
                var item = new EmployeeItem(a.getPropertyNo(), a.getDescription(), acc.getType() == Accountability.Type.PAR ? "PPE" : "SEMI_EXPENDABLE",
                        acc.getType().name(), acc.getDocNo(), acc.getIssueDate(), l.getReleasedOn(), l.getReleasedByDoc(), a.getAcquisitionCost(), a.getStatus().name());
                if (l.getReleasedOn() == null || l.getReleasedOn().isAfter(date)) {
                    held.add(item);
                } else {
                    past.add(item);
                }
            }
        }
        return new EmployeeAccountability(emp.employeeNo(), emp.name(), emp.position(), date, held, past,
                held.stream().map(EmployeeItem::cost).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Property with a service warranty still valid on {@code asOf} (TOR 22.9.1(14)). */
    @Transactional(readOnly = true)
    public List<RegisterService.AssetView> underWarranty(LocalDate asOf) {
        var visible = access.requireAny(Fa.READ);
        var date = asOf == null ? clock.today() : asOf;
        return assets.register().stream().filter(a -> visible.allows(a.getOrgUnitId(), a.getFundCode()))
                .filter(a -> a.getStatus() != Asset.Status.DISPOSED && a.getWarrantyUntil() != null
                && !a.getWarrantyUntil().isBefore(date)).map(register::view).toList();
    }

    record InactiveRow(RegisterService.AssetView asset, LocalDate lastMovement) {
    }

    /**
     * Property not moved since {@code since} (TOR 22.4.12): no issue, transfer, return, status change, repair, count or
     * tag since then; depreciation and detail edits do not count as movement. Disposed items are left out.
     */
    @Transactional(readOnly = true)
    public List<InactiveRow> inactive(LocalDate since) {
        var visible = access.requireAny(Fa.READ);
        if (since == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the date from which an item without movement is inactive");
        }
        var last = new java.util.HashMap<Long, LocalDate>();
        for (var r : events.lastMovements()) {
            last.put((Long) r[0], (LocalDate) r[1]);
        }
        return assets.register().stream().filter(a -> visible.allows(a.getOrgUnitId(), a.getFundCode()))
                .filter(a -> a.getStatus() != Asset.Status.DISPOSED && a.getStatus() != Asset.Status.PENDING
                && a.getStatus() != Asset.Status.REJECTED).filter(a -> {
                    var d = last.getOrDefault(a.getId(), a.getAcquisitionDate());
                    return d.isBefore(since);
                }).map(a -> new InactiveRow(register.view(a), last.getOrDefault(a.getId(), a.getAcquisitionDate()))).toList();
    }

    /** {@code employmentType}: PLANTILLA, CONTRACT_OF_SERVICE or JOB_ORDER. */
    record EmployeeOption(UUID id, String employeeNo, String name, String orgUnitCode, String employmentType) {
    }

    @Transactional(readOnly = true)
    public List<EmployeeOption> employees() {
        access.requireAny(Fa.READ); // employee picker: shared, so property can go to another office's employee (Inc 166)
        return employees.active().stream().map(e -> new EmployeeOption(e.publicId(), e.employeeNo(), e.name(),
                org.unit(e.orgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), e.employmentType())).toList();
    }
}
