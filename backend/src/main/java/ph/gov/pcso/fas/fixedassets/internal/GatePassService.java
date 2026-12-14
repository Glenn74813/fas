package ph.gov.pcso.fas.fixedassets.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;

/**
 * Gate passes: property taken out of PCSO's premises (for an inspection, training, field work, repair off site) with
 * who carries it, why, and when it is expected back (GAM Vol. I ch. 10, safekeeping of property). The item stays with
 * its accountable officer and its status does not change; its property card shows it going out and coming back. One
 * pass at a time per item. Numbered by the {@value Fa#GATE_PASS_SERIES} series.
 */
@Service
class GatePassService {

    private final GatePassRepository passes;
    private final AssetRepository assets;
    private final AssetHistory history;
    private final EmployeeDirectory employees;
    private final NumberingApi numbering;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    GatePassService(GatePassRepository passes, AssetRepository assets, AssetHistory history, EmployeeDirectory employees, NumberingApi numbering,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.passes = passes;
        this.assets = assets;
        this.history = history;
        this.employees = employees;
        this.numbering = numbering;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** {@code carriedBy}: the person who takes the item out (blank: its accountable officer); {@code expectedBack} null: not coming back on this pass. */
    record ReleaseInput(UUID assetId, LocalDate releasedOn, String carriedBy, String purpose, LocalDate expectedBack, String remarks) {
    }

    record ReturnInput(LocalDate returnedOn, String remarks) {
    }

    record GatePassView(UUID id, String passNo, UUID assetId, String propertyNo, String description, String custodian, LocalDate releasedOn,
            String carriedBy, String purpose, LocalDate expectedBack, LocalDate returnedOn, String remarks, String status, boolean overdue) {
    }

    @Transactional
    public GatePassView release(ReleaseInput in) {
        access.requireAny(Fa.MANAGE);
        var a = assets.findByPublicId(in.assetId() == null ? new UUID(0, 0) : in.assetId()).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        if (a.getStatus() != Asset.Status.IN_STORAGE && a.getStatus() != Asset.Status.ISSUED) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')
                    + "; only property in storage or issued can go out on a gate pass");
        }
        if (passes.findByAssetIdAndStatus(a.getId(), GatePass.Status.RELEASED).isPresent()) {
            throw new Errors.Conflict("GATE_PASS_OPEN", a.getPropertyNo() + " is already out on a gate pass");
        }
        if (in.purpose() == null || in.purpose().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the purpose of taking the item out");
        }
        var released = in.releasedOn() == null ? clock.today() : in.releasedOn();
        if (released.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The release date cannot be in the future");
        }
        if (in.expectedBack() != null && in.expectedBack().isBefore(released)) {
            throw new Errors.RuleViolation("INVALID_DATE", "The expected return is before the release date");
        }
        var carrier = in.carriedBy() == null || in.carriedBy().isBlank() ? custodian(a) : in.carriedBy().trim();
        if (carrier == null) {
            throw new Errors.RuleViolation("REQUIRED", a.getPropertyNo() + " has no accountable officer; give who carries it out");
        }
        var no = numbering.allocate(Fa.GATE_PASS_SERIES, Map.of("FUND", a.getFundCode()), released, Fa.GATE_PASS_SERIES, a.getPublicId().toString());
        var p = passes.save(new GatePass(no.number(), no.id(), a.getId(), released, carrier, in.purpose().trim(), in.expectedBack(), blank(in.remarks()),
                currentUser.requireId(), clock.now()));
        history.record(a, released, "GATE_PASS", "GATE_PASS", p.getPassNo(), null, "Out on gate pass with " + carrier + ": " + p.getPurpose(),
                currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "gate-passes", "GATE_PASS_RELEASED").object("Gate pass", p.getPassNo())
                .after(Map.of("propertyNo", a.getPropertyNo(), "carriedBy", carrier)).reason(p.getPurpose()).build());
        return view(p);
    }

    @Transactional
    public GatePassView returned(UUID id, ReturnInput in) {
        access.requireAny(Fa.MANAGE);
        var p = passes.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Gate pass"));
        var item = assets.findById(p.getAssetId()).orElseThrow();
        access.requireRecord(Fa.MANAGE, item.getOrgUnitId(), item.getFundCode(), "Gate pass");
        var on = in == null || in.returnedOn() == null ? clock.today() : in.returnedOn();
        if (on.isBefore(p.getReleasedOn()) || on.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The return date must be between the release date and today");
        }
        p.returned(on, in == null ? null : blank(in.remarks()), currentUser.requireId());
        var a = assets.findById(p.getAssetId()).orElseThrow();
        history.record(a, on, "GATE_PASS", "GATE_PASS", p.getPassNo(), null, "Back from gate pass" + (p.getRemarks() == null ? "" : ": " + p.getRemarks()),
                currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "gate-passes", "GATE_PASS_RETURNED").object("Gate pass", p.getPassNo()).build());
        return view(p);
    }

    /** Passes released in the period, in release order; {@code status} RELEASED or RETURNED to limit them. */
    @Transactional(readOnly = true)
    public List<GatePassView> list(LocalDate from, LocalDate to, String status) {
        var visible = access.requireAny(Fa.READ);
        var end = to == null ? clock.today() : to;
        var start = from == null ? end.withDayOfYear(1) : from;
        return passes.released(start, end).stream().filter(p -> status == null || status.isBlank() || p.getStatus().name().equalsIgnoreCase(status.trim()))
                .filter(p -> {
                    var a = assets.findById(p.getAssetId()).orElseThrow();
                    return visible.allows(a.getOrgUnitId(), a.getFundCode());
                })
                .map(this::view).toList();
    }

    GatePassView view(GatePass p) {
        var a = assets.findById(p.getAssetId()).orElseThrow();
        var overdue = p.getStatus() == GatePass.Status.RELEASED && p.getExpectedBack() != null && p.getExpectedBack().isBefore(clock.today());
        return new GatePassView(p.getPublicId(), p.getPassNo(), a.getPublicId(), a.getPropertyNo(), a.getDescription(), custodian(a), p.getReleasedOn(),
                p.getCarriedBy(), p.getPurpose(), p.getExpectedBack(), p.getReturnedOn(), p.getRemarks(), p.getStatus().name(), overdue);
    }

    private String custodian(Asset a) {
        return a.getCustodianId() == null ? null : employees.findById(a.getCustodianId()).map(EmployeeDirectory.EmployeeRef::name).orElse(null);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

/** A gate pass: an item of property out of the premises (see {@link GatePassService}). */
@Entity
@Table(name = "gate_pass", schema = "fa")
class GatePass extends BaseEntity {

    enum Status { RELEASED, RETURNED }

    @Column(name = "pass_no", nullable = false, updatable = false, length = 50)
    private String passNo;
    @Column(name = "number_allocation_id", updatable = false)
    private UUID numberAllocationId;
    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "released_on", nullable = false, updatable = false)
    private LocalDate releasedOn;
    @Column(name = "carried_by", nullable = false, updatable = false, length = 300)
    private String carriedBy;
    @Column(name = "purpose", nullable = false, updatable = false, length = 1000)
    private String purpose;
    @Column(name = "expected_back", updatable = false)
    private LocalDate expectedBack;
    @Column(name = "returned_on")
    private LocalDate returnedOn;
    @Column(name = "remarks", length = 1000)
    private String remarks;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "returned_by")
    private Long returnedBy;

    protected GatePass() {
    }

    GatePass(String passNo, UUID allocation, long assetId, LocalDate releasedOn, String carriedBy, String purpose, LocalDate expectedBack, String remarks,
            long by, Instant now) {
        this.passNo = passNo;
        this.numberAllocationId = allocation;
        this.assetId = assetId;
        this.releasedOn = releasedOn;
        this.carriedBy = carriedBy;
        this.purpose = purpose;
        this.expectedBack = expectedBack;
        this.remarks = remarks;
        this.status = Status.RELEASED;
        this.createdBy = by;
        this.createdAt = now;
    }

    void returned(LocalDate on, String remarks, long by) {
        if (status != Status.RELEASED) {
            throw new Errors.Conflict("GATE_PASS_CLOSED", "Gate pass " + passNo + " is already closed");
        }
        this.returnedOn = on;
        if (remarks != null) {
            this.remarks = this.remarks == null ? remarks : this.remarks + "; " + remarks;
        }
        this.returnedBy = by;
        this.status = Status.RETURNED;
    }

    String getPassNo() {
        return passNo;
    }

    long getAssetId() {
        return assetId;
    }

    LocalDate getReleasedOn() {
        return releasedOn;
    }

    String getCarriedBy() {
        return carriedBy;
    }

    String getPurpose() {
        return purpose;
    }

    LocalDate getExpectedBack() {
        return expectedBack;
    }

    LocalDate getReturnedOn() {
        return returnedOn;
    }

    String getRemarks() {
        return remarks;
    }

    Status getStatus() {
        return status;
    }
}

interface GatePassRepository extends JpaRepository<GatePass, Long> {

    Optional<GatePass> findByPublicId(UUID id);

    Optional<GatePass> findByAssetIdAndStatus(long assetId, GatePass.Status status);

    @Query("select p from GatePass p where p.releasedOn between :from and :to order by p.releasedOn, p.passNo")
    List<GatePass> released(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
