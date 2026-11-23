package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Inventory set-up for other modules' tests and the local demo portal: categories, items, warehouses, accepted deliveries (synthetic). */
public final class InvTestSupport {

    /** A PO line delivered; {@code accepted} null = all of it. */
    public record Delivered(long poLineId, String delivered, String accepted) {
    }

    private final ApplicationContext ctx;
    private final MasterDataService master;
    private final ReceivingService receiving;
    private final StockMovementService movements;

    public InvTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.master = ctx.getBean(MasterDataService.class);
        this.receiving = ctx.getBean(ReceivingService.class);
        this.movements = ctx.getBean(StockMovementService.class);
    }

    public UUID iarId(long user, String iarNo) {
        return Actors.as(user, () -> receiving.list(null)).stream().filter(i -> iarNo.equals(i.iarNo())).findFirst().orElseThrow().id();
    }

    /** Drafts and submits a purchase return of one IAR line; returns the document ID. */
    public UUID submittedReturn(long supplyOfficer, String iarNo, int iarLineNo, String qty) {
        var iar = iarId(supplyOfficer, iarNo);
        var d = Actors.as(supplyOfficer, () -> movements.createReturn(new StockMovementService.ReturnInput(iar, null, "Defective (test)",
                List.of(new StockMovementService.ReturnLineInput(iarLineNo, new BigDecimal(qty))))));
        Actors.as(supplyOfficer, () -> movements.submit(d.id()));
        return d.id();
    }

    public void approveReturn(UUID returnId, long approver) {
        new WorkflowFixtures(ctx).approve(StockMovementService.RETURN_WORKFLOW, returnId, approver);
    }

    public void category(long supplyOfficer, String code, String method) {
        Actors.as(supplyOfficer, () -> master.createCategory(code, "Category " + code, method));
    }

    public void item(long supplyOfficer, String code, String category, String unit) {
        Actors.as(supplyOfficer, () -> master.saveItem(null, new MasterDataService.ItemInput(code, "Item " + code, null, category, unit, null, null, null)));
    }

    /** An item catalogued for its standard code only (TOR 22.3.2): property or a non-stock purchase, never on a stock card. */
    public void catalogued(long supplyOfficer, String code, String category, String unit) {
        Actors.as(supplyOfficer, () -> master.saveItem(null, new MasterDataService.ItemInput(code, "Item " + code, null, category, unit, null, null, null,
                false, null)));
    }

    public UUID warehouse(long supplyOfficer, String code, UUID office) {
        return Actors.as(supplyOfficer, () -> master.saveWarehouse(null, new MasterDataService.WarehouseInput(code, "Warehouse " + code, office, null, null)))
                .id();
    }

    /** Records a delivery against a PO and has the inspector accept it; returns the IAR number. */
    public String acceptedIar(long supplyOfficer, long inspector, UUID poId, UUID warehouse, LocalDate date, String drNo, List<Delivered> lines) {
        var iar = Actors.as(supplyOfficer, () -> receiving.draft(new ReceivingService.IarInput(poId, warehouse, date, drNo, "SI-" + drNo, "Inspected",
                lines.stream().map(l -> new ReceivingService.LineInput(l.poLineId(), new BigDecimal(l.delivered()),
                        l.accepted() == null ? null : new BigDecimal(l.accepted()), null, null)).toList())));
        Actors.as(supplyOfficer, () -> receiving.submit(iar.id()));
        new WorkflowFixtures(ctx).approve(ReceivingService.WORKFLOW, iar.id(), inspector);
        return Actors.as(supplyOfficer, () -> receiving.get(iar.id())).iarNo();
    }

    /** The demo's item master (TOR 22.3.2): needed before the first purchase request names its codes. Runs once. */
    public void catalogue(long supplyOfficer) {
        if (ctx.getBean(ItemRepository.class).findByItemCode("PEN-BLK").isPresent()) {
            return;
        }
        Actors.as(supplyOfficer, () -> {
            master.createCategory("OFFICE_SUPPLIES", "Office supplies (demo)", "WEIGHTED_AVERAGE");
            master.createCategory("ACCOUNTABLE_FORMS", "Accountable forms (demo)", "FIFO");
            master.saveItem(null, new MasterDataService.ItemInput("PEN-BLK", "Ballpen, black, 12 per box", null, "OFFICE_SUPPLIES", "box", new BigDecimal("20"),
                    new BigDecimal("5"), null));
            master.saveItem(null, new MasterDataService.ItemInput("PAPER-A4", "Bond paper, A4, 500 sheets", null, "OFFICE_SUPPLIES", "ream", new BigDecimal("30"),
                    new BigDecimal("10"), null));
            master.saveItem(null, new MasterDataService.ItemInput("FORM-DV", "Disbursement voucher forms, 100 per pad", null, "ACCOUNTABLE_FORMS", "pad",
                    new BigDecimal("10"), new BigDecimal("3"), null));
        });
    }

    public void setUp(long supplyOfficer, UUID office) {
        catalogue(supplyOfficer);
        Actors.as(supplyOfficer, () -> master.saveWarehouse(null, new MasterDataService.WarehouseInput("HO-WH1", "Head office supply room (demo)", office, null,
                null)));
    }

    /** Writes the stock of an item down to net realizable value and, with {@code approver}, approves it; returns the write-down proposed. */
    public java.math.BigDecimal writeDown(long preparer, Long approver, String itemCode, String warehouseCode, String fund, String nrvPerUnit, String basis) {
        var w = ph.gov.pcso.fas.support.Actors.as(preparer, () -> ctx.getBean(WriteDownService.class).request(new WriteDownService.WriteDownInput(itemCode,
                warehouseCode, fund, null, new java.math.BigDecimal(nrvPerUnit), basis)));
        if (approver != null) {
            new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(WriteDownService.WORKFLOW, w.id(), approver);
        }
        return w.writeDown();
    }
}
