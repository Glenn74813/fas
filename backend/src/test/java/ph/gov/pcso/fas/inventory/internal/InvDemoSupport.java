package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Inventory steps one at a time for the local demo portal, so its records can stop at any status: items and
 * warehouses, deliveries (IAR), requisitions (RIS), transfers, adjustments, returns and counts. Each step runs as the
 * given user; approvals go through the workflow.
 */
public final class InvDemoSupport {

    private final ApplicationContext ctx;
    private final MasterDataService master;
    private final ReceivingService receiving;
    private final IssueService issues;
    private final StockMovementService movements;
    private final CountService counts;

    public InvDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.master = ctx.getBean(MasterDataService.class);
        this.receiving = ctx.getBean(ReceivingService.class);
        this.issues = ctx.getBean(IssueService.class);
        this.movements = ctx.getBean(StockMovementService.class);
        this.counts = ctx.getBean(CountService.class);
    }

    // --- master data ---

    /** A category with its costing method (FIFO or WEIGHTED_AVERAGE). */
    public void category(long supplyOfficer, String code, String name, String method) {
        Actors.as(supplyOfficer, () -> master.createCategory(code, name, method));
    }

    public void item(long supplyOfficer, String code, String name, String category, String unit, String reorderPoint, String criticalLevel) {
        Actors.as(supplyOfficer, () -> master.saveItem(null, new MasterDataService.ItemInput(code, name, null, category, unit, new BigDecimal(reorderPoint),
                new BigDecimal(criticalLevel), null)));
    }

    public UUID warehouse(long supplyOfficer, String code, String name, UUID office) {
        return Actors.as(supplyOfficer, () -> master.saveWarehouse(null, new MasterDataService.WarehouseInput(code, name, office, null, null))).id();
    }

    // --- receiving ---

    /** A delivery against a PO: the PO line, the quantity delivered and the quantity accepted (null = all). */
    public record Delivery(long poLineId, String delivered, String accepted) {
    }

    /** Drafts an IAR and, when {@code submit}, sends it for inspection; returns its ID. */
    public UUID iar(long supplyOfficer, UUID poId, UUID warehouse, LocalDate date, String drNo, String remarks, List<Delivery> lines, boolean submit) {
        var iar = Actors.as(supplyOfficer, () -> receiving.draft(new ReceivingService.IarInput(poId, warehouse, date, drNo, "SI-" + drNo, remarks,
                lines.stream().map(l -> new ReceivingService.LineInput(l.poLineId(), new BigDecimal(l.delivered()),
                        l.accepted() == null ? null : new BigDecimal(l.accepted()), null, null)).toList())));
        if (submit) {
            Actors.as(supplyOfficer, () -> receiving.submit(iar.id()));
        }
        return iar.id();
    }

    public void acceptIar(UUID iarId, long inspector) {
        new WorkflowFixtures(ctx).approve(ReceivingService.WORKFLOW, iarId, inspector);
    }

    // --- requisitions ---

    /** A draft RIS for the office from the warehouse; {@code lines} maps item code to quantity. Returns its ID. */
    public UUID ris(long requisitioner, UUID office, UUID warehouse, String fund, String purpose, Map<String, String> lines) {
        return Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, fund, purpose, lines.entrySet().stream()
                .map(e -> new IssueService.LineInput(e.getKey(), new BigDecimal(e.getValue()))).toList()))).id();
    }

    public void submitRis(long requisitioner, UUID risId) {
        Actors.as(requisitioner, () -> issues.submit(risId));
    }

    public void approveRis(UUID risId, long approver) {
        new WorkflowFixtures(ctx).approve(IssueService.WORKFLOW, risId, approver);
    }

    /** Issues everything approved on the RIS. */
    public void issueRis(long supplyOfficer, UUID risId) {
        Actors.as(supplyOfficer, () -> issues.issue(risId, null));
    }

    // --- transfers, adjustments and returns ---

    /** A draft transfer; {@code lines} maps item code to quantity. Returns its ID. */
    public UUID transfer(long supplyOfficer, UUID from, UUID to, String fund, LocalDate date, String reason, Map<String, String> lines) {
        return Actors.as(supplyOfficer, () -> movements.createTransfer(new StockMovementService.TransferInput(from, to, fund, date, reason,
                lines.entrySet().stream().map(e -> new StockMovementService.ItemQty(e.getKey(), new BigDecimal(e.getValue()))).toList()))).id();
    }

    /** A draft adjustment of one item: a positive quantity found (at {@code unitCost}, or the average when null) or a negative one lost. */
    public UUID adjustment(long supplyOfficer, UUID warehouse, String fund, LocalDate date, String reason, String itemCode, String quantity, String unitCost) {
        return Actors.as(supplyOfficer, () -> movements.createAdjustment(new StockMovementService.AdjustmentInput(warehouse, fund, date, reason,
                List.of(new StockMovementService.AdjustmentLineInput(itemCode, new BigDecimal(quantity), unitCost == null ? null : new BigDecimal(unitCost))))))
                .id();
    }

    /** A draft return to the supplier of part of one IAR line. Returns its ID. */
    public UUID purchaseReturn(long supplyOfficer, UUID iarId, LocalDate date, String reason, int iarLineNo, String quantity) {
        return Actors.as(supplyOfficer, () -> movements.createReturn(new StockMovementService.ReturnInput(iarId, date, reason,
                List.of(new StockMovementService.ReturnLineInput(iarLineNo, new BigDecimal(quantity)))))).id();
    }

    public void submitMovement(long supplyOfficer, UUID docId) {
        Actors.as(supplyOfficer, () -> movements.submit(docId));
    }

    public void approveTransfer(UUID docId, long approver) {
        new WorkflowFixtures(ctx).approve(StockMovementService.TRANSFER_WORKFLOW, docId, approver);
    }

    public void approveAdjustment(UUID docId, long approver) {
        new WorkflowFixtures(ctx).approve(StockMovementService.ADJUSTMENT_WORKFLOW, docId, approver);
    }

    public void approveReturn(UUID docId, long approver) {
        new WorkflowFixtures(ctx).approve(StockMovementService.RETURN_WORKFLOW, docId, approver);
    }

    // --- physical counts ---

    /**
     * Opens a count of the warehouse and records every item on the sheet as counted, less {@code short} of the item
     * code {@code shortItem} (null: all agree). Returns its ID; it is submitted when {@code submit}.
     */
    public UUID count(long supplyOfficer, UUID warehouse, String fund, LocalDate date, String remarks, String shortItem, String shortQty, boolean submit) {
        var c = Actors.as(supplyOfficer, () -> counts.open(new CountService.OpenInput(warehouse, fund, date, remarks)));
        var entries = c.lines().stream().map(l -> new CountService.Entry(l.itemCode(), l.itemCode().equals(shortItem)
                ? l.systemQty().subtract(new BigDecimal(shortQty)) : l.systemQty(), null, l.itemCode().equals(shortItem) ? "Short on the shelf (demo)" : null))
                .toList();
        Actors.as(supplyOfficer, () -> counts.record(c.id(), entries));
        if (submit) {
            Actors.as(supplyOfficer, () -> counts.submit(c.id()));
        }
        return c.id();
    }

    public void approveCount(UUID countId, long approver) {
        new WorkflowFixtures(ctx).approve(CountService.WORKFLOW, countId, approver);
    }
}
