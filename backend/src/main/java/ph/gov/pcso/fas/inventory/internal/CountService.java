package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Physical count of a warehouse for a fund (TOR 23.20; the count sheet is the Report on the Physical Count of
 * Inventories, TOR 23.22(1)). Opening a count records what the system holds of every item there; the count team enters
 * what they found. On submission it is numbered ({@value #SERIES}) and goes for approval ({@value #WORKFLOW}). Approval
 * turns every difference into one stock adjustment, numbered from the adjustment series and posted at once (shortages
 * at cost to {@code INVENTORY/ADJUSTMENT_LOSS}, overages at average or stated cost to {@code INVENTORY/ADJUSTMENT_GAIN}).
 * If stock of a counted item moved after the count opened, approval is refused: the count no longer describes it.
 */
@Service
class CountService {

    static final String WORKFLOW = "INV_COUNT";
    static final String SERIES = "PHYSICAL_COUNT";

    private final PhysicalCountRepository counts;
    private final StockDocumentRepository docs;
    private final StockBalanceRepository balances;
    private final ItemRepository items;
    private final WarehouseRepository warehouses;
    private final StockMovementService movements;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final StockMovementRepository movementLog;

    CountService(PhysicalCountRepository counts, StockDocumentRepository docs, StockBalanceRepository balances, ItemRepository items,
            WarehouseRepository warehouses, StockMovementService movements, NumberingApi numbering, OrgDirectory org, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, StockMovementRepository movementLog) {
        this.counts = counts;
        this.docs = docs;
        this.balances = balances;
        this.items = items;
        this.warehouses = warehouses;
        this.movements = movements;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.movementLog = movementLog;
        this.places = new WarehouseScope(warehouses, access);
    }

    private final WarehouseScope places;

    record OpenInput(UUID warehouseId, String fundCode, LocalDate countDate, String remarks) {
    }

    /** @param unitCost only for an item found that the system shows none of */
    record Entry(String itemCode, BigDecimal countedQty, BigDecimal unitCost, String remarks) {
    }

    record LineView(String itemCode, String itemName, String unit, BigDecimal systemQty, BigDecimal systemCost, BigDecimal countedQty, BigDecimal variance,
            BigDecimal unitCost, BigDecimal varianceValue, String remarks) {
    }

    record CountView(UUID id, String countNo, String warehouseCode, String fundCode, LocalDate countDate, Instant openedAt, String status, boolean mine,
            String remarks, String decisionReason, UUID adjustmentId, String adjustmentNo, int uncounted, BigDecimal shortageValue, BigDecimal overageValue,
            List<LineView> lines) {
    }

    @Transactional
    public CountView open(OpenInput in) {
        access.requireAny(StockMovementService.ADJUST_CREATE);
        var wh = in.warehouseId() == null ? null : warehouses.findByPublicId(in.warehouseId()).orElse(null);
        if (wh == null || !wh.isActive()) {
            throw new Errors.RuleViolation("UNKNOWN_WAREHOUSE", "Choose an active warehouse");
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        places.require(StockMovementService.ADJUST_CREATE, wh.getId(), fund); // placed by its warehouse (Inc 166)
        if (counts.existsByWarehouseIdAndFundCodeAndStatusIn(wh.getId(), fund, List.of(PhysicalCount.Status.OPEN, PhysicalCount.Status.PENDING))) {
            throw new Errors.Conflict("COUNT_IN_PROGRESS", "A count of " + wh.getCode() + " for the " + fund + " fund is already in progress");
        }
        var date = in.countDate() == null ? clock.today() : in.countDate();
        var lines = balances.findByWarehouseIdAndFundCode(wh.getId(), fund).stream().filter(b -> b.getQuantity().signum() > 0)
                .map(b -> new CountLine(b.getItemId(), b.getQuantity(), b.getTotalCost())).toList();
        var c = counts.save(new PhysicalCount(wh.getId(), fund, date, blank(in.remarks()), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "counts", "COUNT_OPENED").object("PhysicalCount", c.getPublicId())
                .after(Map.of("warehouse", wh.getCode(), "fund", fund, "items", lines.size())).build());
        return view(c);
    }

    /** Records what was counted; an item not on the sheet is added with nothing expected. */
    @Transactional
    public CountView record(UUID id, List<Entry> entries) {
        var c = own(id);
        c.requireOpen();
        for (var e : entries == null ? List.<Entry>of() : entries) {
            var item = e.itemCode() == null ? null : items.findByItemCode(e.itemCode().trim().toUpperCase(Locale.ROOT)).orElse(null);
            if (item == null) {
                throw new Errors.RuleViolation("UNKNOWN_ITEM", "Item " + e.itemCode() + " is not in the item master");
            }
            if (e.countedQty() != null && (e.countedQty().signum() < 0 || e.countedQty().stripTrailingZeros().scale() > 4)) {
                throw new Errors.RuleViolation("INVALID_QUANTITY", item.getItemCode() + ": the quantity counted (0 or more)");
            }
            if (e.unitCost() != null && e.unitCost().signum() < 0) {
                throw new Errors.RuleViolation("INVALID_COST", item.getItemCode() + ": a unit cost of 0 or more");
            }
            var line = c.getLines().stream().filter(l -> l.getItemId() == item.getId()).findFirst().orElse(null);
            if (line == null) {
                line = new CountLine(item.getId(), BigDecimal.ZERO, BigDecimal.ZERO);
                c.add(line);
            }
            line.counted(e.countedQty(), e.unitCost(), blank(e.remarks()));
        }
        return view(counts.saveAndFlush(c));
    }

    @Transactional
    public CountView submit(UUID id) {
        var c = own(id);
        c.requireOpen();
        var missing = c.getLines().stream().filter(l -> l.getCountedQty() == null).count();
        if (missing > 0) {
            throw new Errors.RuleViolation("NOT_COUNTED", missing + " item(s) have no count yet; enter 0 for what was not found");
        }
        for (var l : c.getLines()) {
            if (l.getCountedQty().compareTo(l.getSystemQty()) > 0 && l.getSystemQty().signum() == 0 && l.getUnitCost() == null) {
                throw new Errors.RuleViolation("COST_REQUIRED", items.findById(l.getItemId()).orElseThrow().getItemCode()
                        + " was found but the system shows none; give its unit cost");
            }
        }
        var wh = warehouses.findById(c.getWarehouseId()).orElseThrow();
        var unit = org.unit(wh.getOrgUnitId()).orElseThrow();
        var no = c.getCountNo() != null ? null : numbering.allocate(SERIES, Map.of("FUND", c.getFundCode(), "ORG_UNIT", unit.code()), c.getCountDate(), SERIES,
                c.getPublicId().toString());
        var number = no == null ? c.getCountNo() : no.number();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, c.getPublicId().toString(), "Physical count " + number + " · " + wh.getCode() + " · " + c.getFundCode(),
                null, null, c.getFundCode(), wh.getOrgUnitId(), Set.of()));
        c.submitted(number, no == null ? null : no.id(), clock.now());
        audit.record(AuditEntry.of(MasterDataService.MODULE, "counts", "COUNT_SUBMITTED").object("PhysicalCount", number).build());
        return view(c);
    }

    @Transactional
    public CountView cancel(UUID id, String reason) {
        var c = own(id);
        c.cancelled(blank(reason) == null ? "cancelled" : reason.trim());
        if (c.getNumberAllocationId() != null) {
            numbering.voidNumber(c.getNumberAllocationId(), "Count cancelled: " + c.getDecisionReason());
        }
        return view(c);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var c = counts.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> approve(c, e);
            case REJECTED -> {
                c.decided(PhysicalCount.Status.REJECTED, e.actorUserId(), clock.now(), e.reason(), null);
                numbering.voidNumber(c.getNumberAllocationId(), "Count rejected: " + e.reason());
            }
            case RETURNED, CANCELLED -> c.returned(e.reason());
        }
        audit.record(AuditEntry.of(MasterDataService.MODULE, "counts", "COUNT_" + e.outcome().name()).object("PhysicalCount", c.getCountNo())
                .reason(e.reason()).build());
    }

    private void approve(PhysicalCount c, WorkflowEvents.InstanceCompleted e) {
        var moved = movementLog.movedSince(c.getWarehouseId(), c.getFundCode(), c.getOpenedAt(), c.getLines().stream().map(CountLine::getItemId).toList())
                .stream().map(i -> items.findById(i).orElseThrow().getItemCode()).sorted().toList();
        if (!moved.isEmpty()) {
            throw new Errors.RuleViolation("STOCK_MOVED", "Stock of " + String.join(", ", moved) + " moved after the count opened; return the count, "
                    + "cancel it and count again");
        }
        var lines = new ArrayList<StockDocLine>();
        for (var l : c.getLines()) {
            var change = l.getCountedQty().subtract(l.getSystemQty());
            if (change.signum() == 0) {
                continue;
            }
            var item = items.findById(l.getItemId()).orElseThrow();
            BigDecimal cost = null;
            if (change.signum() > 0) {
                cost = l.getUnitCost() != null ? l.getUnitCost() : l.getSystemCost().divide(l.getSystemQty(), 4, RoundingMode.HALF_UP);
            }
            lines.add(new StockDocLine(lines.size() + 1, item.getId(), null, item.getName(), change, cost));
        }
        Long adjustment = null;
        if (!lines.isEmpty()) {
            var wh = warehouses.findById(c.getWarehouseId()).orElseThrow();
            var unit = org.unit(wh.getOrgUnitId()).orElseThrow();
            var d = docs.save(StockDocument.fromCount(c, "Physical count " + c.getCountNo(), lines, c.getPreparedBy(), clock.now()));
            var no = numbering.allocate(StockMovementService.ADJUSTMENT_SERIES, Map.of("FUND", c.getFundCode(), "ORG_UNIT", unit.code()), c.getCountDate(),
                    StockMovementService.ADJUSTMENT_SERIES, d.getPublicId().toString());
            d.approvedWith(no.number(), no.id(), e.actorUserId(), clock.now());
            movements.apply(d);
            adjustment = d.getId();
        }
        c.decided(PhysicalCount.Status.APPROVED, e.actorUserId(), clock.now(), e.reason(), adjustment);
    }

    @Transactional(readOnly = true)
    public List<CountView> list(String status) {
        var visible = access.requireAny(MasterDataService.READ);
        var s = blank(status) == null ? null : PhysicalCount.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return counts.search(s).stream().filter(c -> places.allows(visible, c.getWarehouseId(), c.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public CountView get(UUID id) {
        access.requireAny(MasterDataService.READ);
        var c = counts.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Physical count"));
        places.requireRecord(MasterDataService.READ, c.getWarehouseId(), c.getFundCode(), "Physical count");
        return view(c);
    }

    private CountView view(PhysicalCount c) {
        var shortage = BigDecimal.ZERO;
        var overage = BigDecimal.ZERO;
        var lines = new ArrayList<LineView>();
        var uncounted = 0;
        for (var l : c.getLines()) {
            var item = items.findById(l.getItemId()).orElseThrow();
            var unitCost = l.getSystemQty().signum() > 0 ? l.getSystemCost().divide(l.getSystemQty(), 4, RoundingMode.HALF_UP) : l.getUnitCost();
            BigDecimal variance = null;
            BigDecimal value = null;
            if (l.getCountedQty() == null) {
                uncounted++;
            } else {
                variance = l.getCountedQty().subtract(l.getSystemQty());
                value = unitCost == null ? null : StockMovementService.cents(variance.multiply(unitCost));
                if (variance.signum() < 0 && l.getCountedQty().signum() == 0) {
                    value = l.getSystemCost().negate(); // all of it is missing: its whole cost
                }
                if (value != null) {
                    if (value.signum() < 0) {
                        shortage = shortage.add(value.negate());
                    } else {
                        overage = overage.add(value);
                    }
                }
            }
            lines.add(new LineView(item.getItemCode(), item.getName(), item.getUnit(), l.getSystemQty(), l.getSystemCost(), l.getCountedQty(), variance, unitCost,
                    value, l.getRemarks()));
        }
        lines.sort(java.util.Comparator.comparing(LineView::itemCode));
        var adj = c.getAdjustmentId() == null ? null : docs.findById(c.getAdjustmentId()).orElse(null);
        return new CountView(c.getPublicId(), c.getCountNo(), warehouses.findById(c.getWarehouseId()).orElseThrow().getCode(), c.getFundCode(), c.getCountDate(),
                c.getOpenedAt(), c.getStatus().name(), c.getPreparedBy() == currentUser.requireId(), c.getRemarks(), c.getDecisionReason(),
                adj == null ? null : adj.getPublicId(), adj == null ? null : adj.getDocNo(), uncounted, shortage, overage, lines);
    }

    private PhysicalCount own(UUID id) {
        access.requireAny(StockMovementService.ADJUST_CREATE);
        var c = counts.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Physical count"));
        places.requireRecord(StockMovementService.ADJUST_CREATE, c.getWarehouseId(), c.getFundCode(), "Physical count");
        if (c.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this count");
        }
        return c;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
