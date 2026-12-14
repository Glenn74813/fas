package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.CurrentUser;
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
 * Deliveries against approved POs (TOR 23.10, 22.4.1, 22.4.2). The supply officer records each delivery receipt as an
 * IAR: per PO line the quantity delivered and the quantity that passed inspection, with batch and expiry. A PO line
 * cannot receive more than is still undelivered (counting IARs awaiting acceptance), and a delivery receipt is
 * received once. Acceptance by the inspection officer ({@value #WORKFLOW}, TOR 22.4.10):
 * <ul>
 * <li>stock items enter the warehouse at the PO price, in the PO's fund;</li>
 * <li>the PO lines are delivered (partially served / served);</li>
 * <li>the budget moves from commitment to actual (G §6);</li>
 * <li>the GL records Dr {@code INVENTORY/STOCK} (per category) or the PR line's account for non-stock lines / Cr
 * {@code IAR/SUSPENSE}, the goods received and not yet invoiced, cleared when the supplier is paid.</li>
 * </ul>
 */
@Service
class ReceivingService {

    static final String CREATE = "inv:iar:create";
    static final String WORKFLOW = "INV_IAR";
    static final String SERIES = "IAR";

    private final IarRepository iars;
    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final WarehouseRepository warehouses;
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
    private final WarehouseScope places;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    ReceivingService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, IarRepository iars, ItemRepository items, ItemCategoryRepository categories, WarehouseRepository warehouses, StockLedger ledger,
            PurchaseOrderApi orders, SupplierDirectory suppliers, BudgetApi budget, PostingApi posting, AccountDetermination rules, NumberingApi numbering,
            OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.validation = validation;
        this.iars = iars;
        this.items = items;
        this.categories = categories;
        this.warehouses = warehouses;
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
    }

    record PoLineView(long lineId, int lineNo, String prNo, String itemCode, boolean stockItem, String description, String unit, BigDecimal ordered,
            BigDecimal delivered, BigDecimal awaitingAcceptance, BigDecimal receivable, BigDecimal unitPrice) {
    }

    record ReceivablePo(UUID id, String poNo, String supplierCode, String supplierName, String fundCode, LocalDate expectedDelivery, String status,
            List<PoLineView> lines) {
    }

    record LineInput(long poLineId, BigDecimal qtyDelivered, BigDecimal qtyAccepted, String batchNo, LocalDate expiryDate) {
    }

    record IarInput(UUID poId, UUID warehouseId, LocalDate deliveryDate, String drNo, String siNo, String inspectionRemarks, List<LineInput> lines) {
    }

    record IarLineView(int lineNo, String itemCode, String description, String unit, BigDecimal qtyDelivered, BigDecimal qtyAccepted, BigDecimal unitCost,
            BigDecimal amount, String batchNo, LocalDate expiryDate) {
    }

    record IarView(UUID id, String iarNo, String poNo, String supplierCode, String supplierName, String fundCode, String warehouseCode, LocalDate deliveryDate,
            String drNo, String siNo, String inspectionRemarks, String status, BigDecimal acceptedAmount, boolean mine, String decisionReason, Instant createdAt,
            UUID journalId, List<IarLineView> lines) {
    }

    /** Approved POs with something left to deliver, with what each line can still receive. */
    @Transactional(readOnly = true)
    public List<ReceivablePo> receivable() {
        var visible = access.scopeOf(CREATE).isEmpty() ? access.requireAny(MasterDataService.READ) : access.scopeOf(CREATE);
        // the POs of the user's offices (Inc 166)
        return orders.receivable().stream().filter(po -> visible.allows(po.orgUnitId(), po.fundCode())).map(this::receivable).toList();
    }

    private ReceivablePo receivable(PurchaseOrderApi.Order po) {
        var pending = pendingQuantities(po.publicId(), null);
        var s = suppliers.findById(po.supplierId()).orElseThrow();
        return new ReceivablePo(po.publicId(), po.poNo(), s.code(), s.name(), po.fundCode(), po.expectedDelivery(), po.status(), po.lines().stream().map(l -> {
            var waiting = pending.getOrDefault(l.id(), BigDecimal.ZERO);
            var stock = l.itemCode() != null && items.findByItemCode(l.itemCode().toUpperCase(Locale.ROOT)).filter(Item::isStocked).isPresent();
            return new PoLineView(l.id(), l.lineNo(), l.prNo(), l.itemCode(), stock, l.description(), l.unit(), l.quantity(), l.delivered(), waiting,
                    l.undelivered().subtract(waiting).max(BigDecimal.ZERO), l.unitPrice());
        }).toList());
    }

    @Transactional
    public IarView draft(IarInput in) {
        access.requireAny(CREATE);
        var po = orders.find(in.poId()).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        access.requireRecord(CREATE, po.orgUnitId(), po.fundCode(), "Purchase order");
        if (!po.receivable()) {
            throw new Errors.RuleViolation("PO_NOT_RECEIVABLE", "PO " + po.poNo() + " is " + po.status() + "; nothing can be received on it");
        }
        var wh = in.warehouseId() == null ? null : warehouses.findByPublicId(in.warehouseId()).orElse(null);
        if (wh == null || !wh.isActive()) {
            throw new Errors.RuleViolation("UNKNOWN_WAREHOUSE", "Choose an active warehouse");
        }
        places.require(CREATE, wh.getId(), po.fundCode()); // the IAR is placed by its warehouse (Inc 166)
        var dr = in.drNo() == null ? "" : in.drNo().trim();
        if (dr.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "The supplier's delivery receipt number is required");
        }
        if (iars.existsByPoIdAndDrNoAndStatusIn(po.publicId(), dr, List.of(Iar.Status.DRAFT, Iar.Status.PENDING, Iar.Status.ACCEPTED))) {
            throw new Errors.Conflict("DELIVERY_RECEIVED", "Delivery receipt " + dr + " of PO " + po.poNo() + " already has an IAR");
        }
        var date = in.deliveryDate() == null ? clock.today() : in.deliveryDate();
        if (date.isAfter(clock.today()) || date.isBefore(po.poDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The delivery date is between the PO date and today");
        }
        var lines = lines(po, in.lines(), null);
        var iar = iars.save(new Iar(po.publicId(), po.poNo(), po.supplierId(), po.fundCode(), wh.getId(), date, dr, blank(in.siNo()),
                blank(in.inspectionRemarks()), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "receiving", "IAR_DRAFTED").object("Iar", iar.getPublicId()).transactionRef(po.poNo())
                .after(Map.of("dr", dr, "lines", lines.size(), "amount", iar.acceptedAmount().toPlainString())).build());
        return view(iar);
    }

    private List<IarLine> lines(PurchaseOrderApi.Order po, List<LineInput> input, UUID excludingIar) {
        if (input == null || input.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Record at least one delivered PO line");
        }
        var pending = pendingQuantities(po.publicId(), excludingIar);
        var problems = new ArrayList<DomainException.Violation>();
        var out = new ArrayList<IarLine>();
        var seen = new java.util.HashSet<Long>();
        for (int i = 0; i < input.size(); i++) {
            var li = input.get(i);
            var pl = po.lines().stream().filter(l -> l.id() == li.poLineId()).findFirst().orElse(null);
            var at = "lines[" + i + "]";
            if (pl == null || !seen.add(li.poLineId())) {
                problems.add(new DomainException.Violation(at, "UNKNOWN_LINE", "Line " + (i + 1) + ": a line of PO " + po.poNo() + ", once"));
                continue;
            }
            var room = pl.undelivered().subtract(pending.getOrDefault(pl.id(), BigDecimal.ZERO));
            if (li.qtyDelivered() == null || li.qtyDelivered().signum() <= 0) {
                problems.add(new DomainException.Violation(at, "INVALID_QUANTITY", "PO line " + pl.lineNo() + ": the quantity delivered"));
                continue;
            }
            var accepted = li.qtyAccepted() == null ? li.qtyDelivered() : li.qtyAccepted();
            if (accepted.signum() < 0 || accepted.compareTo(li.qtyDelivered()) > 0) {
                problems.add(new DomainException.Violation(at, "INVALID_QUANTITY", "PO line " + pl.lineNo() + ": accepted is between 0 and delivered"));
                continue;
            }
            if (accepted.compareTo(room) > 0) {
                problems.add(new DomainException.Violation(at, "EXCEEDS_PO", "PO line " + pl.lineNo() + ": only " + room.stripTrailingZeros().toPlainString()
                        + " " + pl.unit() + " remain to be received"));
                continue;
            }
            var item = pl.itemCode() == null ? null : items.findByItemCode(pl.itemCode().toUpperCase(Locale.ROOT)).orElse(null);
            if (item != null && !item.isActive()) {
                problems.add(new DomainException.Violation(at, "ITEM_INACTIVE", "PO line " + pl.lineNo() + ": item " + item.getItemCode() + " is inactive"));
                continue;
            }
            // only stocked items enter the stock ledger; catalogued property and non-stock items keep their code on the PO line (TOR 22.3.2)
            out.add(new IarLine(out.size() + 1, pl.id(), item == null || !item.isStocked() ? null : item.getId(), pl.description(), pl.unit(), li.qtyDelivered(), accepted,
                    pl.unitPrice(), blank(li.batchNo()), li.expiryDate()));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_IAR", "The IAR has errors", problems);
        }
        return out;
    }

    @Transactional
    public IarView submit(UUID id) {
        access.requireAny(CREATE);
        var iar = ownDraft(id);
        var po = orders.find(iar.getPoId()).orElseThrow();
        lines(po, iar.getLines().stream().map(l -> new LineInput(l.getPoLineId(), l.getQtyDelivered(), l.getQtyAccepted(), l.getBatchNo(), l.getExpiryDate()))
                .toList(), iar.getPublicId()); // re-checks the room left on the PO
        var wh = warehouses.findById(iar.getWarehouseId()).orElseThrow();
        var unit = org.unit(wh.getOrgUnitId()).orElseThrow();
        // TOR 1.11, 1.12: the user-defined rules for receiving reports
        validation.enforce(InvValidationTargets.RECEIVING, iar.getDeliveryDate(), InvValidationTargets.receiving(iar, wh.getCode()),
                "inspection and acceptance report");
        var no = numbering.allocate(SERIES, Map.of("FUND", iar.getFundCode(), "ORG_UNIT", unit.code()), iar.getDeliveryDate(), "IAR", iar.getPublicId().toString());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, iar.getPublicId().toString(), "IAR " + no.number() + " · PO " + iar.getPoNo() + " · DR "
                + iar.getDrNo(), iar.acceptedAmount(), "PHP", iar.getFundCode(), wh.getOrgUnitId(), Set.of()));
        iar.submitted(no.number(), no.id(), clock.now());
        audit.record(AuditEntry.of(MasterDataService.MODULE, "receiving", "IAR_SUBMITTED").object("Iar", no.number()).transactionRef(iar.getPoNo()).build());
        return view(iar);
    }

    @Transactional
    public IarView cancel(UUID id, String reason) {
        access.requireAny(CREATE);
        var iar = ownDraft(id);
        iar.cancelled(reason == null || reason.isBlank() ? "cancelled draft" : reason.trim());
        return view(iar);
    }

    /** Acceptance (TOR 22.4.1, 22.4.10): stock in, PO delivered, budget to actual, GL entry to the suspense account. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var iar = iars.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> accept(iar, e);
            case REJECTED -> {
                iar.decided(Iar.Status.REJECTED, e.actorUserId(), clock.now(), e.reason(), null);
                numbering.voidNumber(iar.getNumberAllocationId(), "IAR rejected: " + e.reason());
            }
            case RETURNED, CANCELLED -> iar.returned(e.reason());
        }
        audit.record(AuditEntry.of(MasterDataService.MODULE, "receiving", "IAR_" + e.outcome().name()).object("Iar", iar.getIarNo()).reason(e.reason()).build());
    }

    private void accept(Iar iar, WorkflowEvents.InstanceCompleted e) {
        var po = orders.find(iar.getPoId()).orElseThrow();
        var wh = warehouses.findById(iar.getWarehouseId()).orElseThrow();
        var whUnit = org.unit(wh.getOrgUnitId()).orElseThrow().publicId();
        var d = iar.getDeliveryDate();
        var fund = iar.getFundCode();
        var lines = new ArrayList<PostingApi.Line>();
        var deliveries = new ArrayList<PurchaseOrderApi.Delivery>();
        var text = "IAR " + iar.getIarNo() + " · PO " + iar.getPoNo() + " · DR " + iar.getDrNo();
        var total = BigDecimal.ZERO;
        for (var l : iar.getLines()) {
            if (l.getQtyAccepted().signum() == 0) {
                continue; // rejected at inspection: nothing received
            }
            var pl = po.lines().stream().filter(x -> x.id() == l.getPoLineId()).findFirst().orElseThrow();
            BigDecimal value;
            String debit;
            UUID unit;
            if (l.getItemId() != null) {
                var item = items.findById(l.getItemId()).orElseThrow();
                value = ledger.receive(item.getId(), wh.getId(), fund, d, l.getQtyAccepted(), l.getUnitCost(), new StockMovement.Refs("IAR", iar.getIarNo(),
                        null, pl.prNo(), iar.getPoNo(), iar.getSupplierId(), iar.getDrNo(), iar.getSiNo(), l.getBatchNo(), l.getExpiryDate()));
                debit = rules.account("INVENTORY", "STOCK", fund, categories.findById(item.getCategoryId()).orElseThrow().getCode(), d);
                unit = whUnit;
            } else {
                value = l.getAmount();
                debit = pl.accountCode();
                unit = pl.chargedOrgUnit();
            }
            budget.move(new BudgetApi.Movement(MasterDataService.MODULE, "IAR", iar.getPublicId().toString(), "ACCEPTED", "iar:" + iar.getPublicId() + ":line:"
                    + l.getLineNo(), d, fund, pl.chargedOrgUnit(), pl.accountCode(), BudgetApi.Stage.COMMITMENT, BudgetApi.Stage.ACTUAL, value, null,
                    pl.budgetLineId()));
            lines.add(new PostingApi.Line(debit, fund, unit, value, null, l.getDescription(), null, null));
            lines.add(new PostingApi.Line(rules.account("IAR", "SUSPENSE", fund, null, d), fund, unit, null, value, text, null, null));
            deliveries.add(new PurchaseOrderApi.Delivery(l.getPoLineId(), l.getQtyAccepted()));
            total = total.add(value);
        }
        UUID journal = null;
        if (!deliveries.isEmpty()) {
            orders.delivered(iar.getPoId(), deliveries);
            journal = posting.post(new PostingApi.PostingRequest(MasterDataService.MODULE, "IAR", iar.getIarNo(), "ACCEPTED", "iar:" + iar.getPublicId(), d,
                    clock.today(), false, text, lines)
                .approvedBy(iar.getPreparedBy(), iar.getCreatedAt(), e.actorUserId(), clock.now())).journalId();
        }
        iar.decided(Iar.Status.ACCEPTED, e.actorUserId(), clock.now(), e.reason(), journal);
        audit.record(AuditEntry.of(MasterDataService.MODULE, "receiving", "DELIVERY_ACCEPTED").object("Iar", iar.getIarNo()).transactionRef(iar.getPoNo())
                .severity(AuditEntry.Severity.MEDIUM).after(Map.of("value", total.toPlainString(), "lines", deliveries.size())).build());
    }

    // --- views ---

    @Transactional(readOnly = true)
    public List<IarView> list(String status) {
        var visible = access.requireAny(MasterDataService.READ);
        var s = status == null || status.isBlank() ? null : Iar.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return iars.search(s).stream().filter(i -> places.allows(visible, i.getWarehouseId(), i.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public IarView get(UUID id) {
        access.requireAny(MasterDataService.READ);
        var iar = iars.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("IAR"));
        places.requireRecord(MasterDataService.READ, iar.getWarehouseId(), iar.getFundCode(), "IAR");
        return view(iar);
    }

    /** What the printed IAR adds to the view: the PO it receives against, and when it was inspected and decided. */
    record IarPaper(UUID poId, Instant decidedAt) {
    }

    @Transactional(readOnly = true)
    IarPaper paper(UUID id) {
        var iar = iars.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("IAR"));
        return new IarPaper(iar.getPoId(), iar.getDecidedAt());
    }

    private IarView view(Iar iar) {
        var s = suppliers.findById(iar.getSupplierId()).orElseThrow();
        var codes = new HashMap<Long, String>();
        return new IarView(iar.getPublicId(), iar.getIarNo(), iar.getPoNo(), s.code(), s.name(), iar.getFundCode(),
                warehouses.findById(iar.getWarehouseId()).orElseThrow().getCode(), iar.getDeliveryDate(), iar.getDrNo(), iar.getSiNo(),
                iar.getInspectionRemarks(), iar.getStatus().name(), iar.acceptedAmount(), iar.getPreparedBy() == currentUser.requireId(),
                iar.getDecisionReason(), iar.getCreatedAt(), iar.getJournalId(), iar.getLines().stream().map(l -> new IarLineView(l.getLineNo(),
                        l.getItemId() == null ? null : codes.computeIfAbsent(l.getItemId(), k -> items.findById(k).orElseThrow().getItemCode()), l.getDescription(),
                        l.getUnit(), l.getQtyDelivered(), l.getQtyAccepted(), l.getUnitCost(), l.getAmount(), l.getBatchNo(), l.getExpiryDate())).toList());
    }

    /** Quantities accepted on IARs of the PO still in draft or awaiting acceptance, per PO line. */
    private Map<Long, BigDecimal> pendingQuantities(UUID poId, UUID excludingIar) {
        var out = new HashMap<Long, BigDecimal>();
        for (var i : iars.findByPoIdAndStatusIn(poId, List.of(Iar.Status.DRAFT, Iar.Status.PENDING))) {
            if (!i.getPublicId().equals(excludingIar)) {
                i.getLines().forEach(l -> out.merge(l.getPoLineId(), l.getQtyAccepted(), BigDecimal::add));
            }
        }
        return out;
    }

    private Iar ownDraft(UUID id) {
        var iar = iars.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("IAR"));
        places.requireRecord(CREATE, iar.getWarehouseId(), iar.getFundCode(), "IAR");
        if (iar.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this IAR");
        }
        iar.requireDraft();
        return iar;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
