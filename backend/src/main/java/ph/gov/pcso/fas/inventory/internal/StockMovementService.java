package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.inventory.ReceiptApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Stock movements other than receipt and issue, each prepared, numbered on submission and approved by someone else:
 * <ul>
 * <li><b>Transfers</b> between warehouses ({@value #TRANSFER_WORKFLOW}): stock leaves at cost and arrives at the same
 * cost; FIFO layers keep their receipt dates. When the warehouses belong to different offices the GL moves the value
 * between them (Dr/Cr {@code INVENTORY/STOCK}).</li>
 * <li><b>Adjustments</b> ({@value #ADJUSTMENT_WORKFLOW}) for losses, damage, findings or corrections: stock removed at
 * cost (Dr {@code INVENTORY/ADJUSTMENT_LOSS} / Cr {@code INVENTORY/STOCK}) or added at a stated or average cost (Dr
 * {@code INVENTORY/STOCK} / Cr {@code INVENTORY/ADJUSTMENT_GAIN}). Physical counts produce them too.</li>
 * <li><b>Purchase returns</b> ({@value #RETURN_WORKFLOW}, TOR 22.4.8) of accepted goods not yet invoiced: the goods
 * leave stock (taken from the delivery's own layers), the goods-received suspense is reversed at the PO price, the
 * PO line counts the quantity as undelivered again and its budget moves back from actual to commitment, so a
 * replacement can be received.</li>
 * </ul>
 * No budget moves for transfers or adjustments: the budget was used when the goods were bought (CL-075).
 */
@Service
class StockMovementService {

    static final String TRANSFER_CREATE = "inv:transfer:create";
    static final String ADJUST_CREATE = "inv:adjust:create";
    static final String RETURN_CREATE = "inv:return:create";
    static final String TRANSFER_WORKFLOW = "INV_TRANSFER";
    static final String ADJUSTMENT_WORKFLOW = "INV_ADJUSTMENT";
    static final String RETURN_WORKFLOW = "INV_RETURN";
    static final String TRANSFER_SERIES = "STOCK_TRANSFER";
    static final String ADJUSTMENT_SERIES = "STOCK_ADJUSTMENT";
    static final String RETURN_SERIES = "PURCHASE_RETURN";

    private final StockDocumentRepository docs;
    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final WarehouseRepository warehouses;
    private final StockBalanceRepository balances;
    private final IarRepository iars;
    private final StockLedger ledger;
    private final PurchaseOrderApi orders;
    private final SupplierDirectory suppliers;
    private final BudgetApi budget;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final WarehouseScope places;

    StockMovementService(StockDocumentRepository docs, ItemRepository items, ItemCategoryRepository categories, WarehouseRepository warehouses,
            StockBalanceRepository balances, IarRepository iars, StockLedger ledger, PurchaseOrderApi orders, SupplierDirectory suppliers, BudgetApi budget,
            PostingApi posting, AccountDetermination rules, NumberingApi numbering, OrgDirectory org, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ApplicationEventPublisher events) {
        this.docs = docs;
        this.items = items;
        this.categories = categories;
        this.warehouses = warehouses;
        this.balances = balances;
        this.iars = iars;
        this.ledger = ledger;
        this.orders = orders;
        this.suppliers = suppliers;
        this.budget = budget;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.places = new WarehouseScope(warehouses, access);
        this.events = events;
    }

    record ItemQty(String itemCode, BigDecimal quantity) {
    }

    record TransferInput(UUID fromWarehouseId, UUID toWarehouseId, String fundCode, LocalDate date, String reason, List<ItemQty> lines) {
    }

    /** @param quantity positive adds stock (found, correction), negative removes it (lost, damaged); @param unitCost for additions, optional */
    record AdjustmentLineInput(String itemCode, BigDecimal quantity, BigDecimal unitCost) {
    }

    record AdjustmentInput(UUID warehouseId, String fundCode, LocalDate date, String reason, List<AdjustmentLineInput> lines) {
    }

    record ReturnLineInput(int iarLineNo, BigDecimal quantity) {
    }

    record ReturnInput(UUID iarId, LocalDate date, String reason, List<ReturnLineInput> lines) {
    }

    record LineView(int lineNo, String itemCode, String description, String unit, BigDecimal quantity, BigDecimal unitCost, BigDecimal amount,
            BigDecimal costOut, BigDecimal onHand) {
    }

    record DocView(UUID id, String type, String docNo, String fundCode, String warehouseCode, String toWarehouseCode, LocalDate date, String reason,
            String status, boolean mine, String iarNo, String poNo, String supplierName, String countNo, String decisionReason, UUID journalId,
            Instant createdAt, List<LineView> lines) {
    }

    /** What can still be returned of an accepted IAR's lines. */
    record ReturnableLine(int iarLineNo, String itemCode, String description, String unit, BigDecimal accepted, BigDecimal returned, BigDecimal returnable,
            BigDecimal unitCost) {
    }

    record Returnable(UUID iarId, String iarNo, String poNo, String drNo, String supplierName, String warehouseCode, String fundCode, List<ReturnableLine> lines) {
    }

    // --- transfers ---

    @Transactional
    public DocView createTransfer(TransferInput in) {
        access.requireAny(TRANSFER_CREATE);
        var from = warehouse(in.fromWarehouseId(), "fromWarehouseId");
        var to = warehouse(in.toWarehouseId(), "toWarehouseId");
        if (from.getId().equals(to.getId())) {
            throw new Errors.RuleViolation("SAME_WAREHOUSE", "Transfer to a different warehouse");
        }
        var fund = fund(in.fundCode());
        places.require(TRANSFER_CREATE, from.getId(), fund); // placed by the sending warehouse (Inc 166)
        var lines = new ArrayList<StockDocLine>();
        var p = new ArrayList<DomainException.Violation>();
        var input = in.lines() == null ? List.<ItemQty>of() : in.lines();
        var seen = new HashSet<Long>();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var item = item(l.itemCode());
            if (item == null) {
                p.add(v("lines[" + i + "].itemCode", "UNKNOWN_ITEM", "Line " + (i + 1) + ": an active item from the item master"));
            } else if (!seen.add(item.getId())) {
                p.add(v("lines[" + i + "].itemCode", "DUPLICATE_ITEM", "Line " + (i + 1) + ": " + item.getItemCode() + " is listed twice"));
            } else if (!positive(l.quantity())) {
                p.add(v("lines[" + i + "].quantity", "INVALID_QUANTITY", "Line " + (i + 1) + ": a positive quantity"));
            } else if (onHand(item.getId(), from.getId(), fund).compareTo(l.quantity()) < 0) {
                p.add(v("lines[" + i + "].quantity", "OUT_OF_STOCK", "Line " + (i + 1) + ": only " + plain(onHand(item.getId(), from.getId(), fund)) + " "
                        + item.getUnit() + " of " + item.getItemCode() + " in " + from.getCode()));
            } else {
                lines.add(new StockDocLine(lines.size() + 1, item.getId(), null, item.getName(), l.quantity(), null));
            }
        }
        requireLines(input, p);
        var d = docs.save(StockDocument.transfer(fund, from.getId(), to.getId(), date(in.date()), reason(in.reason()), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "movements", "TRANSFER_DRAFTED").object("StockDocument", d.getPublicId()).build());
        return view(d);
    }

    // --- adjustments ---

    @Transactional
    public DocView createAdjustment(AdjustmentInput in) {
        access.requireAny(ADJUST_CREATE);
        var wh = warehouse(in.warehouseId(), "warehouseId");
        var fund = fund(in.fundCode());
        places.require(ADJUST_CREATE, wh.getId(), fund);
        var lines = new ArrayList<StockDocLine>();
        var p = new ArrayList<DomainException.Violation>();
        var input = in.lines() == null ? List.<AdjustmentLineInput>of() : in.lines();
        var seen = new HashSet<Long>();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var item = item(l.itemCode());
            if (item == null) {
                p.add(v("lines[" + i + "].itemCode", "UNKNOWN_ITEM", "Line " + (i + 1) + ": an active item from the item master"));
                continue;
            }
            if (!seen.add(item.getId())) {
                p.add(v("lines[" + i + "].itemCode", "DUPLICATE_ITEM", "Line " + (i + 1) + ": " + item.getItemCode() + " is listed twice"));
                continue;
            }
            if (l.quantity() == null || l.quantity().signum() == 0 || l.quantity().stripTrailingZeros().scale() > 4) {
                p.add(v("lines[" + i + "].quantity", "INVALID_QUANTITY", "Line " + (i + 1) + ": a quantity to add (positive) or remove (negative)"));
                continue;
            }
            if (l.quantity().signum() < 0 && onHand(item.getId(), wh.getId(), fund).compareTo(l.quantity().negate()) < 0) {
                p.add(v("lines[" + i + "].quantity", "OUT_OF_STOCK", "Line " + (i + 1) + ": only " + plain(onHand(item.getId(), wh.getId(), fund)) + " "
                        + item.getUnit() + " of " + item.getItemCode() + " on hand"));
                continue;
            }
            BigDecimal cost = null;
            if (l.quantity().signum() > 0) {
                cost = l.unitCost() != null ? l.unitCost() : averageCost(item.getId(), wh.getId(), fund).orElse(null);
                if (cost == null || cost.signum() < 0) {
                    p.add(v("lines[" + i + "].unitCost", "COST_REQUIRED", "Line " + (i + 1) + ": none is on hand to value it at; give the unit cost"));
                    continue;
                }
            }
            lines.add(new StockDocLine(lines.size() + 1, item.getId(), null, item.getName(), l.quantity(), cost));
        }
        requireLines(input, p);
        var d = docs.save(StockDocument.adjustment(fund, wh.getId(), date(in.date()), reason(in.reason()), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "movements", "ADJUSTMENT_DRAFTED").object("StockDocument", d.getPublicId()).build());
        return view(d);
    }

    // --- purchase returns (TOR 22.4.8) ---

    @Transactional(readOnly = true)
    public Returnable returnable(UUID iarId) {
        access.requireAny(MasterDataService.READ);
        var iar = iars.findByPublicId(iarId).orElseThrow(() -> new Errors.NotFound("IAR"));
        places.requireRecord(MasterDataService.READ, iar.getWarehouseId(), iar.getFundCode(), "IAR");
        var returned = returnedQty(iar, null);
        var lines = new ArrayList<ReturnableLine>();
        for (var l : iar.getLines()) {
            if (l.getQtyAccepted().signum() == 0) {
                continue;
            }
            var r = returned.getOrDefault(l.getId(), BigDecimal.ZERO);
            lines.add(new ReturnableLine(l.getLineNo(), l.getItemId() == null ? null : items.findById(l.getItemId()).orElseThrow().getItemCode(),
                    l.getDescription(), l.getUnit(), l.getQtyAccepted(), r, l.getQtyAccepted().subtract(r), l.getUnitCost()));
        }
        return new Returnable(iar.getPublicId(), iar.getIarNo(), iar.getPoNo(), iar.getDrNo(), suppliers.findById(iar.getSupplierId()).orElseThrow().name(),
                warehouses.findById(iar.getWarehouseId()).orElseThrow().getCode(), iar.getFundCode(), lines);
    }

    @Transactional
    public DocView createReturn(ReturnInput in) {
        access.requireAny(RETURN_CREATE);
        var iar = in.iarId() == null ? null : iars.findByPublicId(in.iarId()).orElse(null);
        if (iar != null) {
            places.requireRecord(RETURN_CREATE, iar.getWarehouseId(), iar.getFundCode(), "IAR");
        }
        if (iar == null || iar.getStatus() != Iar.Status.ACCEPTED) {
            throw new Errors.RuleViolation("IAR_NOT_ACCEPTED", "Choose an accepted IAR; only accepted goods can be returned");
        }
        var returned = returnedQty(iar, null);
        var lines = new ArrayList<StockDocLine>();
        var p = new ArrayList<DomainException.Violation>();
        var input = in.lines() == null ? List.<ReturnLineInput>of() : in.lines();
        var seen = new HashSet<Integer>();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var il = iar.getLines().stream().filter(x -> x.getLineNo() == l.iarLineNo()).findFirst().orElse(null);
            if (il == null || !seen.add(l.iarLineNo())) {
                p.add(v("lines[" + i + "].iarLineNo", "NOT_ON_IAR", "Line " + (i + 1) + ": a line of IAR " + iar.getIarNo() + ", once"));
                continue;
            }
            var open = il.getQtyAccepted().subtract(returned.getOrDefault(il.getId(), BigDecimal.ZERO));
            if (!positive(l.quantity()) || l.quantity().compareTo(open) > 0) {
                p.add(v("lines[" + i + "].quantity", "INVALID_QUANTITY", "IAR line " + il.getLineNo() + ": return between 0 and the " + plain(open)
                        + " accepted and not yet returned"));
                continue;
            }
            lines.add(new StockDocLine(lines.size() + 1, il.getItemId(), il.getId(), il.getDescription(), l.quantity(), il.getUnitCost()));
        }
        requireLines(input, p);
        var d = docs.save(StockDocument.purchaseReturn(iar.getFundCode(), iar.getWarehouseId(), date(in.date()), reason(in.reason()), iar.getPublicId(),
                iar.getIarNo(), iar.getPoId(), iar.getPoNo(), iar.getSupplierId(), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "movements", "RETURN_DRAFTED").object("StockDocument", d.getPublicId())
                .transactionRef(iar.getIarNo()).build());
        return view(d);
    }

    /** Accepted quantity already returned (approved) or being returned (pending) per IAR line, other than {@code self}. */
    private Map<Long, BigDecimal> returnedQty(Iar iar, Long self) {
        var out = new HashMap<Long, BigDecimal>();
        for (var d : docs.findByTypeAndStatus(StockDocument.Type.RETURN, StockDocument.Status.APPROVED)) {
            add(out, d, iar, self);
        }
        for (var d : docs.findByTypeAndStatus(StockDocument.Type.RETURN, StockDocument.Status.PENDING)) {
            add(out, d, iar, self);
        }
        return out;
    }

    private static void add(Map<Long, BigDecimal> out, StockDocument d, Iar iar, Long self) {
        if (!iar.getPublicId().equals(d.getIarId()) || d.getId().equals(self)) {
            return;
        }
        d.getLines().forEach(l -> out.merge(l.getIarLineId(), l.getQuantity(), BigDecimal::add));
    }

    // --- submission and approval ---

    @Transactional
    public DocView submit(UUID id) {
        var d = own(id);
        var wh = warehouses.findById(d.getWarehouseId()).orElseThrow();
        var unit = org.unit(wh.getOrgUnitId()).orElseThrow();
        if (d.getType() == StockDocument.Type.RETURN) {
            // the quantities may have been returned or invoiced meanwhile
            var iar = iars.findByPublicId(d.getIarId()).orElseThrow();
            var returned = returnedQty(iar, d.getId());
            for (var l : d.getLines()) {
                var il = iar.getLines().stream().filter(x -> x.getId().equals(l.getIarLineId())).findFirst().orElseThrow();
                if (l.getQuantity().compareTo(il.getQtyAccepted().subtract(returned.getOrDefault(il.getId(), BigDecimal.ZERO))) > 0) {
                    throw new Errors.RuleViolation("INVALID_QUANTITY", "IAR line " + il.getLineNo() + " has less left to return than this return asks");
                }
                events.publishEvent(new ReceiptApi.ReturningGoods(d.getPoId(), il.getId(), iar.getIarNo(), l.getQuantity(), "draft return"));
            }
        }
        var series = switch (d.getType()) {
            case TRANSFER -> TRANSFER_SERIES;
            case ADJUSTMENT -> ADJUSTMENT_SERIES;
            case RETURN -> RETURN_SERIES;
        };
        var no = d.getDocNo() != null ? null : numbering.allocate(series, Map.of("FUND", d.getFundCode(), "ORG_UNIT", unit.code()), d.getDocDate(), series,
                d.getPublicId().toString());
        var number = no == null ? d.getDocNo() : no.number();
        var flow = switch (d.getType()) {
            case TRANSFER -> TRANSFER_WORKFLOW;
            case ADJUSTMENT -> ADJUSTMENT_WORKFLOW;
            case RETURN -> RETURN_WORKFLOW;
        };
        workflow.start(new WorkflowApi.StartRequest(flow, d.getPublicId().toString(), label(d.getType()) + " " + number + " · " + wh.getCode() + " · "
                + abbreviate(d.getReason()), null, null, d.getFundCode(), wh.getOrgUnitId(), Set.of()));
        d.submitted(number, no == null ? null : no.id(), clock.now());
        audit.record(AuditEntry.of(MasterDataService.MODULE, "movements", d.getType().name() + "_SUBMITTED").object("StockDocument", number).build());
        return view(d);
    }

    @Transactional
    public DocView cancel(UUID id, String reason) {
        var d = own(id);
        d.cancelled(reason == null || reason.isBlank() ? "cancelled draft" : reason.trim());
        if (d.getNumberAllocationId() != null) {
            numbering.voidNumber(d.getNumberAllocationId(), "Cancelled: " + d.getDecisionReason());
        }
        return view(d);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var d = docs.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                apply(d); // while still pending, so the receipts it reverses do not count it yet
                d.decided(StockDocument.Status.APPROVED, e.actorUserId(), clock.now(), e.reason());
            }
            case REJECTED -> {
                d.decided(StockDocument.Status.REJECTED, e.actorUserId(), clock.now(), e.reason());
                numbering.voidNumber(d.getNumberAllocationId(), "Rejected: " + e.reason());
            }
            case RETURNED, CANCELLED -> d.returned(e.reason());
        }
        audit.record(AuditEntry.of(MasterDataService.MODULE, "movements", d.getType().name() + "_" + e.outcome().name()).object("StockDocument", d.getDocNo())
                .severity(e.outcome() == WorkflowEvents.Outcome.APPROVED ? AuditEntry.Severity.MEDIUM : AuditEntry.Severity.LOW).reason(e.reason()).build());
    }

    /** Moves the stock and posts the entry of an approved document, on the approval date. */
    void apply(StockDocument d) {
        switch (d.getType()) {
            case TRANSFER -> applyTransfer(d);
            case ADJUSTMENT -> applyAdjustment(d);
            case RETURN -> applyReturn(d);
        }
    }

    private void applyTransfer(StockDocument d) {
        var day = clock.today();
        var from = warehouses.findById(d.getWarehouseId()).orElseThrow();
        var to = warehouses.findById(d.getToWarehouseId()).orElseThrow();
        var byCategory = new TreeMap<String, BigDecimal>();
        for (var l : d.getLines()) {
            var item = items.findById(l.getItemId()).orElseThrow();
            var out = ledger.take(item.getId(), from.getId(), d.getFundCode(), day, l.getQuantity(), refs("TRANSFER", d, to.getOrgUnitId()), StockLedger.TRANSFER,
                    null);
            for (var piece : out.pieces()) {
                ledger.add(item.getId(), to.getId(), d.getFundCode(), day, piece.receivedOn(), piece.qty(), piece.unitCost(), piece.cost(), StockLedger.TRANSFER,
                        new StockMovement.Refs("TRANSFER", d.getDocNo(), from.getOrgUnitId(), null, null, piece.supplierId(), piece.drNo(), piece.siNo(),
                                piece.batchNo(), piece.expiryDate()));
            }
            l.valued(out.unitCost(), out.totalCost(), null);
            byCategory.merge(category(item), out.totalCost(), BigDecimal::add);
        }
        if (from.getOrgUnitId() != to.getOrgUnitId()) {
            var fromUnit = org.unit(from.getOrgUnitId()).orElseThrow().publicId();
            var toUnit = org.unit(to.getOrgUnitId()).orElseThrow().publicId();
            var text = "Transfer " + d.getDocNo() + " · " + from.getCode() + " to " + to.getCode();
            var lines = new ArrayList<PostingApi.Line>();
            byCategory.forEach((cat, amount) -> {
                var account = rules.account("INVENTORY", "STOCK", d.getFundCode(), cat, day);
                lines.add(new PostingApi.Line(account, d.getFundCode(), toUnit, amount, null, text, null, null));
                lines.add(new PostingApi.Line(account, d.getFundCode(), fromUnit, null, amount, text, null, null));
            });
            d.applied(post(d, "TRANSFERRED", text, lines));
        }
    }

    private void applyAdjustment(StockDocument d) {
        var day = clock.today();
        var wh = warehouses.findById(d.getWarehouseId()).orElseThrow();
        var unit = org.unit(wh.getOrgUnitId()).orElseThrow().publicId();
        var text = "Adjustment " + d.getDocNo() + " · " + wh.getCode() + " · " + abbreviate(d.getReason());
        var lines = new ArrayList<PostingApi.Line>();
        for (var l : d.getLines()) {
            var item = items.findById(l.getItemId()).orElseThrow();
            var cat = category(item);
            var stock = rules.account("INVENTORY", "STOCK", d.getFundCode(), cat, day);
            if (l.getQuantity().signum() > 0) {
                var value = cents(l.getQuantity().multiply(l.getUnitCost()));
                ledger.add(item.getId(), wh.getId(), d.getFundCode(), day, day, l.getQuantity(), l.getUnitCost(), value, StockLedger.ADJUST,
                        refs("ADJUSTMENT", d, null));
                l.valued(l.getUnitCost(), value, null);
                if (value.signum() > 0) {
                    lines.add(new PostingApi.Line(stock, d.getFundCode(), unit, value, null, item.getItemCode() + " added", null, null));
                    lines.add(new PostingApi.Line(rules.account("INVENTORY", "ADJUSTMENT_GAIN", d.getFundCode(), cat, day), d.getFundCode(), unit, null, value,
                            item.getItemCode() + " added", null, null));
                }
            } else {
                var out = ledger.take(item.getId(), wh.getId(), d.getFundCode(), day, l.getQuantity().negate(), refs("ADJUSTMENT", d, null), StockLedger.ADJUST,
                        null);
                l.valued(out.unitCost(), out.totalCost(), null);
                if (out.totalCost().signum() > 0) {
                    lines.add(new PostingApi.Line(rules.account("INVENTORY", "ADJUSTMENT_LOSS", d.getFundCode(), cat, day), d.getFundCode(), unit,
                            out.totalCost(), null, item.getItemCode() + " removed", null, null));
                    lines.add(new PostingApi.Line(stock, d.getFundCode(), unit, null, out.totalCost(), item.getItemCode() + " removed", null, null));
                }
            }
        }
        if (!lines.isEmpty()) {
            d.applied(post(d, "ADJUSTED", text, lines));
        }
    }

    private void applyReturn(StockDocument d) {
        var day = clock.today();
        var iar = iars.findByPublicId(d.getIarId()).orElseThrow();
        var po = orders.find(d.getPoId()).orElseThrow();
        var wh = warehouses.findById(d.getWarehouseId()).orElseThrow();
        var whUnit = org.unit(wh.getOrgUnitId()).orElseThrow().publicId();
        var priorQty = new HashMap<Long, BigDecimal>();
        var priorValue = new HashMap<Long, BigDecimal>();
        for (var r : docs.findByTypeAndStatus(StockDocument.Type.RETURN, StockDocument.Status.APPROVED)) {
            if (d.getIarId().equals(r.getIarId()) && !r.getId().equals(d.getId())) {
                r.getLines().forEach(x -> {
                    priorQty.merge(x.getIarLineId(), x.getQuantity(), BigDecimal::add);
                    priorValue.merge(x.getIarLineId(), x.getAmount(), BigDecimal::add);
                });
            }
        }
        var text = "Purchase return " + d.getDocNo() + " · IAR " + iar.getIarNo() + " · PO " + iar.getPoNo();
        var lines = new ArrayList<PostingApi.Line>();
        var returns = new ArrayList<PurchaseOrderApi.Delivery>();
        var suspense = rules.account("IAR", "SUSPENSE", d.getFundCode(), null, day);
        for (var l : d.getLines()) {
            var il = iar.getLines().stream().filter(x -> x.getId().equals(l.getIarLineId())).findFirst().orElseThrow();
            events.publishEvent(new ReceiptApi.ReturningGoods(d.getPoId(), il.getId(), iar.getIarNo(), l.getQuantity(), d.getDocNo()));
            var pl = po.lines().stream().filter(x -> x.id() == il.getPoLineId()).findFirst().orElseThrow();
            var left = il.getQtyAccepted().subtract(priorQty.getOrDefault(il.getId(), BigDecimal.ZERO));
            if (l.getQuantity().compareTo(left) > 0) {
                throw new Errors.RuleViolation("INVALID_QUANTITY", "IAR line " + il.getLineNo() + ": only " + plain(left) + " left to return");
            }
            // returning all that is left gives back exactly what is left of the receipt's value
            var value = l.getQuantity().compareTo(left) == 0 ? il.getAmount().subtract(priorValue.getOrDefault(il.getId(), BigDecimal.ZERO))
                    : cents(l.getQuantity().multiply(il.getUnitCost()));
            if (l.getItemId() != null) {
                var item = items.findById(l.getItemId()).orElseThrow();
                var cat = category(item);
                var out = ledger.take(item.getId(), wh.getId(), d.getFundCode(), day, l.getQuantity(), refs("RETURN", d, null), StockLedger.RETURN,
                        iar.getIarNo());
                l.valued(il.getUnitCost(), value, out.totalCost());
                lines.add(new PostingApi.Line(suspense, d.getFundCode(), whUnit, value, null, text, null, null));
                lines.add(new PostingApi.Line(rules.account("INVENTORY", "STOCK", d.getFundCode(), cat, day), d.getFundCode(), whUnit, null, out.totalCost(),
                        item.getItemCode() + " returned", null, null));
                var diff = value.subtract(out.totalCost());
                if (diff.signum() > 0) {
                    lines.add(new PostingApi.Line(rules.account("INVENTORY", "ADJUSTMENT_GAIN", d.getFundCode(), cat, day), d.getFundCode(), whUnit, null, diff,
                            "Returned at the PO price above average cost", null, null));
                } else if (diff.signum() < 0) {
                    lines.add(new PostingApi.Line(rules.account("INVENTORY", "ADJUSTMENT_LOSS", d.getFundCode(), cat, day), d.getFundCode(), whUnit,
                            diff.negate(), null, "Returned at the PO price below average cost", null, null));
                }
            } else {
                l.valued(il.getUnitCost(), value, null);
                lines.add(new PostingApi.Line(suspense, d.getFundCode(), pl.chargedOrgUnit(), value, null, text, null, null));
                lines.add(new PostingApi.Line(pl.accountCode(), d.getFundCode(), pl.chargedOrgUnit(), null, value, il.getDescription() + " returned", null, null));
            }
            if (pl.budgetLineId() != null && value.signum() > 0) {
                budget.move(new BudgetApi.Movement(MasterDataService.MODULE, "PURCHASE_RETURN", d.getPublicId().toString(), "RETURNED",
                        "ret:" + d.getPublicId() + ":line:" + l.getLineNo(), day, d.getFundCode(), pl.chargedOrgUnit(), pl.accountCode(), BudgetApi.Stage.ACTUAL,
                        BudgetApi.Stage.COMMITMENT, value, null, pl.budgetLineId()));
            }
            returns.add(new PurchaseOrderApi.Delivery(il.getPoLineId(), l.getQuantity()));
        }
        orders.returned(d.getPoId(), returns);
        d.applied(post(d, "RETURNED", text, lines));
    }

    private UUID post(StockDocument d, String event, String text, List<PostingApi.Line> lines) {
        return posting.post(new PostingApi.PostingRequest(MasterDataService.MODULE, d.getType().name(), d.getDocNo(), event, "sdoc:" + d.getPublicId(),
                clock.today(), clock.today(), false, text, lines)).journalId();
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public List<DocView> list(String type, String status) {
        var visible = access.requireAny(MasterDataService.READ);
        var t = StockDocument.Type.valueOf(type.trim().toUpperCase(Locale.ROOT));
        var s = status == null || status.isBlank() ? null : StockDocument.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return docs.search(t, s).stream().filter(d -> visible(visible, d)).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public DocView get(UUID id) {
        var visible = access.requireAny(MasterDataService.READ);
        var d = docs.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Stock document"));
        if (!visible(visible, d)) {
            throw access.outOfScope(MasterDataService.READ, "Stock document");
        }
        return view(d);
    }

    /** A stock document is seen by its warehouse's office and, for a transfer, the receiving warehouse's (Inc 166). */
    private boolean visible(ph.gov.pcso.fas.shared.security.DataScope visible, StockDocument d) {
        return places.allows(visible, d.getWarehouseId(), d.getFundCode())
                || d.getToWarehouseId() != null && places.allows(visible, d.getToWarehouseId(), d.getFundCode());
    }

    DocView view(StockDocument d) {
        var wh = warehouses.findById(d.getWarehouseId()).orElseThrow();
        var lines = d.getLines().stream().map(l -> {
            var item = l.getItemId() == null ? null : items.findById(l.getItemId()).orElseThrow();
            return new LineView(l.getLineNo(), item == null ? null : item.getItemCode(), l.getDescription(), item == null ? null : item.getUnit(), l.getQuantity(),
                    l.getUnitCost(), l.getAmount(), l.getCostOut(), item == null ? null : onHand(item.getId(), wh.getId(), d.getFundCode()));
        }).toList();
        return new DocView(d.getPublicId(), d.getType().name(), d.getDocNo(), d.getFundCode(), wh.getCode(),
                d.getToWarehouseId() == null ? null : warehouses.findById(d.getToWarehouseId()).orElseThrow().getCode(), d.getDocDate(), d.getReason(),
                d.getStatus().name(), d.getPreparedBy() == currentUser.requireId(), d.getIarNo(), d.getPoNo(),
                d.getSupplierId() == null ? null : suppliers.findById(d.getSupplierId()).orElseThrow().name(), null, d.getDecisionReason(), d.getJournalId(),
                d.getCreatedAt(), lines);
    }

    // --- helpers ---

    private StockDocument own(UUID id) {
        var d = docs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Stock document"));
        var perm = switch (d.getType()) {
            case TRANSFER -> TRANSFER_CREATE;
            case ADJUSTMENT -> ADJUST_CREATE;
            case RETURN -> RETURN_CREATE;
        };
        access.requireAny(perm);
        places.requireRecord(perm, d.getWarehouseId(), d.getFundCode(), "Stock document");
        if (d.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this document");
        }
        return d;
    }

    private Warehouse warehouse(UUID id, String field) {
        var wh = id == null ? null : warehouses.findByPublicId(id).orElse(null);
        if (wh == null || !wh.isActive()) {
            throw new Errors.RuleViolation("UNKNOWN_WAREHOUSE", "Choose an active warehouse (" + field + ")");
        }
        return wh;
    }

    private String fund(String code) {
        var fund = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        return fund;
    }

    private Item item(String code) {
        var item = code == null ? null : items.findByItemCode(code.trim().toUpperCase(Locale.ROOT)).orElse(null);
        return item == null || !item.isActive() ? null : item;
    }

    private String category(Item item) {
        return categories.findById(item.getCategoryId()).orElseThrow().getCode();
    }

    BigDecimal onHand(long itemId, long warehouseId, String fund) {
        return balances.findByItemIdAndWarehouseIdAndFundCode(itemId, warehouseId, fund).map(StockBalance::getQuantity).orElse(BigDecimal.ZERO);
    }

    Optional<BigDecimal> averageCost(long itemId, long warehouseId, String fund) {
        return balances.findByItemIdAndWarehouseIdAndFundCode(itemId, warehouseId, fund).filter(b -> b.getQuantity().signum() > 0)
                .map(b -> b.getTotalCost().divide(b.getQuantity(), 4, RoundingMode.HALF_UP));
    }

    private LocalDate date(LocalDate d) {
        var day = d == null ? clock.today() : d;
        if (day.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "The date cannot be in the future");
        }
        return day;
    }

    private static String reason(String r) {
        if (r == null || r.isBlank() || r.length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason (up to 1,000 characters)");
        }
        return r.trim();
    }

    private static void requireLines(List<?> input, List<DomainException.Violation> p) {
        if (input.isEmpty()) {
            p.add(v("lines", "REQUIRED", "Add at least one line"));
        }
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_DOCUMENT", "The document has errors", p);
        }
    }

    private static StockMovement.Refs refs(String type, StockDocument d, Long orgUnitId) {
        return new StockMovement.Refs(type, d.getDocNo(), orgUnitId, null, d.getPoNo(), d.getSupplierId(), null, null, null, null);
    }

    static String label(StockDocument.Type t) {
        return switch (t) {
            case TRANSFER -> "Transfer";
            case ADJUSTMENT -> "Adjustment";
            case RETURN -> "Purchase return";
        };
    }

    private static boolean positive(BigDecimal q) {
        return q != null && q.signum() > 0 && q.stripTrailingZeros().scale() <= 4;
    }

    static BigDecimal cents(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String abbreviate(String s) {
        return s.length() <= 60 ? s : s.substring(0, 57) + "...";
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }
}
