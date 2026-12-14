package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * Repair and maintenance of property (MP-10.3-06; TOR 22.9.1(13)). Sending an item to repair puts it under repair; when
 * it comes back it is in service again (in storage, or with its custodian) or, beyond repair, unserviceable for an IIRUP.
 * The cost is recorded for the report; it is paid and posted through accounts payable like any other service.
 */
@Service
class RepairService {

    private final RepairRepository repairs;
    private final AssetRepository assets;
    private final AssetHistory history;
    private final SupplierDirectory suppliers;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    RepairService(RepairRepository repairs, AssetRepository assets, AssetHistory history, SupplierDirectory suppliers, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.repairs = repairs;
        this.assets = assets;
        this.history = history;
        this.suppliers = suppliers;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record SendInput(UUID assetId, LocalDate sentDate, String repairer, UUID supplierId, String problem, String reference, BigDecimal estimatedCost) {
    }

    record ReturnInput(LocalDate returnedDate, String outcome, BigDecimal actualCost, String remarks) {
    }

    record RepairView(UUID id, UUID assetId, String propertyNo, String description, LocalDate sentDate, String repairer, String supplierName, String problem,
            String reference, BigDecimal estimatedCost, BigDecimal actualCost, LocalDate returnedDate, String outcome, String remarks, String status,
            long days) {
    }

    record RepairReport(LocalDate from, LocalDate to, List<RepairView> rows, BigDecimal actualCost, int open) {
    }

    @Transactional
    public RepairView send(SendInput in) {
        access.requireAny(Fa.MANAGE);
        var a = assets.findByPublicId(in.assetId() == null ? new UUID(0, 0) : in.assetId()).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        if (a.getStatus() != Asset.Status.IN_STORAGE && a.getStatus() != Asset.Status.ISSUED && a.getStatus() != Asset.Status.FOR_REPAIR) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus() + "; it cannot be sent for repair");
        }
        if (repairs.findByAssetIdAndStatus(a.getId(), Repair.Status.OPEN).isPresent()) {
            throw new Errors.Conflict("REPAIR_OPEN", a.getPropertyNo() + " is already out for repair");
        }
        if (in.repairer() == null || in.repairer().isBlank() || in.problem() == null || in.problem().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the repairer and the problem");
        }
        var sent = in.sentDate() == null ? clock.today() : in.sentDate();
        if (sent.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The item cannot be sent in the future");
        }
        Long supplier = null;
        if (in.supplierId() != null) {
            supplier = suppliers.find(in.supplierId()).map(SupplierDirectory.SupplierRef::id)
                    .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_SUPPLIER", "Choose the repairer from the supplier master"));
        }
        var r = repairs.save(new Repair(a.getId(), sent, in.repairer().trim(), supplier, in.problem().trim(), blank(in.reference()), amount(in.estimatedCost()),
                currentUser.requireId(), clock.now()));
        a.status(Asset.Status.FOR_REPAIR);
        history.record(a, sent, "REPAIR", "REPAIR", in.reference(), r.getEstimatedCost(), "Sent to " + r.getRepairer() + ": " + r.getProblem(),
                currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "repairs", "REPAIR_SENT").object("Asset", a.getPropertyNo()).reason(r.getProblem()).build());
        return view(r);
    }

    @Transactional
    public RepairView close(UUID repairId, ReturnInput in) {
        access.requireAny(Fa.MANAGE);
        var r = repairs.findByPublicId(repairId).orElseThrow(() -> new Errors.NotFound("Repair"));
        var item = assets.findById(r.getAssetId()).orElseThrow();
        access.requireRecord(Fa.MANAGE, item.getOrgUnitId(), item.getFundCode(), "Repair");
        Repair.Outcome outcome;
        try {
            outcome = Repair.Outcome.valueOf(in.outcome() == null ? "" : in.outcome().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_OUTCOME", "The outcome is REPAIRED or BEYOND_REPAIR");
        }
        var returned = in.returnedDate() == null ? clock.today() : in.returnedDate();
        if (returned.isBefore(r.getSentDate()) || returned.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The return date must be between the date sent and today");
        }
        if (outcome == Repair.Outcome.BEYOND_REPAIR && (in.remarks() == null || in.remarks().isBlank())) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the repairer's finding (it supports the IIRUP)");
        }
        r.closed(returned, outcome, amount(in.actualCost()), blank(in.remarks()), currentUser.requireId());
        var a = assets.findById(r.getAssetId()).orElseThrow();
        if (a.getStatus() == Asset.Status.FOR_REPAIR) {
            a.status(outcome == Repair.Outcome.BEYOND_REPAIR ? Asset.Status.UNSERVICEABLE
                    : a.getCustodianId() == null ? Asset.Status.IN_STORAGE : Asset.Status.ISSUED);
        }
        history.record(a, returned, "REPAIR", "REPAIR", r.getReference(), r.getActualCost(), (outcome == Repair.Outcome.REPAIRED ? "Repaired" : "Beyond repair")
                + (r.getRemarks() == null ? "" : ": " + r.getRemarks()), currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "repairs", "REPAIR_" + outcome.name()).object("Asset", a.getPropertyNo())
                .after(Map.of("status", a.getStatus().name())).reason(in.remarks()).build());
        return view(r);
    }

    /** Repairs open at any time in the period (TOR 22.9.1(13)); without dates, the current year to date. */
    @Transactional(readOnly = true)
    public RepairReport report(LocalDate from, LocalDate to) {
        var visible = access.requireAny(Fa.READ);
        var end = to == null ? clock.today() : to;
        var start = from == null ? end.withDayOfYear(1) : from;
        var rows = repairs.during(start, end).stream().filter(r -> {
            var a = assets.findById(r.getAssetId()).orElseThrow();
            return visible.allows(a.getOrgUnitId(), a.getFundCode());
        }).map(this::view).toList();
        return new RepairReport(start, end, rows, rows.stream().map(RepairView::actualCost).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add),
                (int) rows.stream().filter(v -> v.status().equals("OPEN")).count());
    }

    @Transactional(readOnly = true)
    public List<RepairView> forAsset(UUID assetId) {
        access.requireAny(Fa.READ);
        var a = assets.findByPublicId(assetId).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.READ, a.getOrgUnitId(), a.getFundCode(), "Asset");
        return repairs.findByAssetIdOrderBySentDateAsc(a.getId()).stream().map(this::view).toList();
    }

    RepairView view(Repair r) {
        var a = assets.findById(r.getAssetId()).orElseThrow();
        var end = r.getReturnedDate() == null ? clock.today() : r.getReturnedDate();
        return new RepairView(r.getPublicId(), a.getPublicId(), a.getPropertyNo(), a.getDescription(), r.getSentDate(), r.getRepairer(),
                r.getSupplierId() == null ? null : suppliers.findById(r.getSupplierId()).map(SupplierDirectory.SupplierRef::name).orElse(null), r.getProblem(),
                r.getReference(), r.getEstimatedCost(), r.getActualCost(), r.getReturnedDate(), r.getOutcome() == null ? null : r.getOutcome().name(),
                r.getRemarks(), r.getStatus().name(), java.time.temporal.ChronoUnit.DAYS.between(r.getSentDate(), end));
    }

    private static BigDecimal amount(BigDecimal v) {
        if (v == null) {
            return null;
        }
        if (v.signum() < 0 || v.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the cost in pesos and centavos");
        }
        return v.setScale(2);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
