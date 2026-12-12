package ph.gov.pcso.fas.inventory.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.procurement.PurchaseRequestApi;
import ph.gov.pcso.fas.shared.error.Errors;

@RestController
@RequestMapping("/api/v1/inventory")
class InvController {

    private final MasterDataService master;
    private final ReceivingService receiving;
    private final IssueService issues;
    private final InventoryReports reports;
    private final StockMovementService movements;
    private final CountService counts;
    private final ReplenishmentService replenishment;

    InvController(MasterDataService master, ReceivingService receiving, IssueService issues, InventoryReports reports, StockMovementService movements,
            CountService counts, ReplenishmentService replenishment) {
        this.replenishment = replenishment;
        this.master = master;
        this.receiving = receiving;
        this.issues = issues;
        this.reports = reports;
        this.movements = movements;
        this.counts = counts;
    }

    // --- master data ---

    @GetMapping("/categories")
    public List<MasterDataService.CategoryView> categories() {
        return master.categories();
    }

    record NewCategory(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 200) String name, @NotBlank String costingMethod) {
    }

    @PostMapping("/categories")
    public MasterDataService.CategoryView createCategory(@Valid @RequestBody NewCategory b) {
        return master.createCategory(b.code(), b.name(), b.costingMethod());
    }

    record CostingChange(@NotBlank String costingMethod, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/categories/{id}/costing-method")
    public MasterDataService.CategoryView changeCosting(@PathVariable UUID id, @Valid @RequestBody CostingChange b) {
        return master.requestCostingChange(id, b.costingMethod(), b.reason());
    }

    @GetMapping("/items")
    public List<MasterDataService.ItemView> items() {
        return master.items();
    }

    @GetMapping("/items/by-code/{code}")
    public MasterDataService.ItemView item(@PathVariable String code) {
        return master.item(code).orElseThrow(() -> new Errors.NotFound("Item " + code));
    }

    @PostMapping("/items")
    public MasterDataService.ItemView createItem(@RequestBody MasterDataService.ItemInput b) {
        return master.saveItem(null, b);
    }

    @PutMapping("/items/{id}")
    public MasterDataService.ItemView updateItem(@PathVariable UUID id, @RequestBody MasterDataService.ItemInput b) {
        return master.saveItem(id, b);
    }

    @GetMapping("/warehouses")
    public List<MasterDataService.WarehouseView> warehouses() {
        return master.warehouses();
    }

    @PostMapping("/warehouses")
    public MasterDataService.WarehouseView createWarehouse(@RequestBody MasterDataService.WarehouseInput b) {
        return master.saveWarehouse(null, b);
    }

    @PutMapping("/warehouses/{id}")
    public MasterDataService.WarehouseView updateWarehouse(@PathVariable UUID id, @RequestBody MasterDataService.WarehouseInput b) {
        return master.saveWarehouse(id, b);
    }

    // --- receiving (IAR) ---

    @GetMapping("/receivable-pos")
    public List<ReceivingService.ReceivablePo> receivable() {
        return receiving.receivable();
    }

    @GetMapping("/iars")
    public List<ReceivingService.IarView> iars(@RequestParam(required = false) String status) {
        return receiving.list(status);
    }

    @GetMapping("/iars/{id}")
    public ReceivingService.IarView iar(@PathVariable UUID id) {
        return receiving.get(id);
    }

    @PostMapping("/iars")
    public ReceivingService.IarView draftIar(@RequestBody ReceivingService.IarInput b) {
        return receiving.draft(b);
    }

    @PostMapping("/iars/{id}/submit")
    public ReceivingService.IarView submitIar(@PathVariable UUID id) {
        return receiving.submit(id);
    }

    record Reason(@Size(max = 1000) String reason) {
    }

    @PostMapping("/iars/{id}/cancel")
    public ReceivingService.IarView cancelIar(@PathVariable UUID id, @RequestBody(required = false) Reason b) {
        return receiving.cancel(id, b == null ? null : b.reason());
    }

    // --- requisitions and issues (RIS) ---

    @GetMapping("/ris")
    public List<IssueService.RisView> ris(@RequestParam(required = false) String status) {
        return issues.list(status);
    }

    @GetMapping("/ris/{id}")
    public IssueService.RisView risDetail(@PathVariable UUID id) {
        return issues.get(id);
    }

    @PostMapping("/ris")
    public IssueService.RisView createRis(@RequestBody IssueService.RisInput b) {
        return issues.create(b);
    }

    record SubmitRis(String budgetAcknowledgement) {
    }

    @PostMapping("/ris/{id}/submit")
    public IssueService.RisView submitRis(@PathVariable UUID id, @RequestBody(required = false) SubmitRis b) {
        return issues.submit(id, b == null ? null : b.budgetAcknowledgement());
    }

    /** The item-level budget check a submission would make (empty when the control is off). */
    @GetMapping("/ris/{id}/budget")
    public List<RisControls.BudgetLine> risBudget(@PathVariable UUID id) {
        return issues.budgetPreview(id);
    }

    /** Drafts a purchase request in procurement for items from the reorder list. */
    @PostMapping("/replenishment")
    public PurchaseRequestApi.Drafted replenish(@RequestBody ReplenishmentService.Request b) {
        return replenishment.draft(b);
    }

    /** Stock in a warehouse and fund: on hand, held by approved requisitions not yet issued, and free. */
    @GetMapping("/availability")
    public List<RisControls.Availability> availability(@RequestParam UUID warehouseId, @RequestParam String fund) {
        return issues.availability(warehouseId, fund);
    }

    record Issue(Map<String, BigDecimal> quantities) {
    }

    @PostMapping("/ris/{id}/issue")
    public IssueService.RisView issue(@PathVariable UUID id, @RequestBody(required = false) Issue b) {
        return issues.issue(id, b == null ? null : b.quantities());
    }

    @PostMapping("/ris/{id}/cancel")
    public IssueService.RisView cancelRis(@PathVariable UUID id, @RequestBody(required = false) Reason b) {
        return issues.cancel(id, b == null ? null : b.reason());
    }

    // --- transfers, adjustments and purchase returns ---

    @GetMapping("/documents")
    public List<StockMovementService.DocView> documents(@RequestParam String type, @RequestParam(required = false) String status) {
        return movements.list(type, status);
    }

    @GetMapping("/documents/{id}")
    public StockMovementService.DocView document(@PathVariable UUID id) {
        return movements.get(id);
    }

    @PostMapping("/transfers")
    public StockMovementService.DocView createTransfer(@RequestBody StockMovementService.TransferInput b) {
        return movements.createTransfer(b);
    }

    @PostMapping("/adjustments")
    public StockMovementService.DocView createAdjustment(@RequestBody StockMovementService.AdjustmentInput b) {
        return movements.createAdjustment(b);
    }

    @GetMapping("/iars/{id}/returnable")
    public StockMovementService.Returnable returnable(@PathVariable UUID id) {
        return movements.returnable(id);
    }

    @PostMapping("/returns")
    public StockMovementService.DocView createReturn(@RequestBody StockMovementService.ReturnInput b) {
        return movements.createReturn(b);
    }

    @PostMapping("/documents/{id}/submit")
    public StockMovementService.DocView submitDocument(@PathVariable UUID id) {
        return movements.submit(id);
    }

    @PostMapping("/documents/{id}/cancel")
    public StockMovementService.DocView cancelDocument(@PathVariable UUID id, @RequestBody(required = false) Reason b) {
        return movements.cancel(id, b == null ? null : b.reason());
    }

    // --- physical counts (TOR 23.20) ---

    @GetMapping("/counts")
    public List<CountService.CountView> counts(@RequestParam(required = false) String status) {
        return counts.list(status);
    }

    @GetMapping("/counts/{id}")
    public CountService.CountView count(@PathVariable UUID id) {
        return counts.get(id);
    }

    @PostMapping("/counts")
    public CountService.CountView openCount(@RequestBody CountService.OpenInput b) {
        return counts.open(b);
    }

    record Entries(List<CountService.Entry> entries) {
    }

    @PutMapping("/counts/{id}/entries")
    public CountService.CountView recordCount(@PathVariable UUID id, @RequestBody Entries b) {
        return counts.record(id, b.entries());
    }

    @PostMapping("/counts/{id}/submit")
    public CountService.CountView submitCount(@PathVariable UUID id) {
        return counts.submit(id);
    }

    @PostMapping("/counts/{id}/cancel")
    public CountService.CountView cancelCount(@PathVariable UUID id, @RequestBody(required = false) Reason b) {
        return counts.cancel(id, b == null ? null : b.reason());
    }

    // --- reports ---

    @GetMapping("/stock-card")
    public InventoryReports.StockCard stockCard(@RequestParam String itemCode, @RequestParam(required = false) String warehouseCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return reports.stockCard(itemCode, warehouseCode, asOf);
    }

    @GetMapping("/summary")
    public InventoryReports.Summary summary(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return reports.summary(asOf, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/rsmi")
    public InventoryReports.Rsmi rsmi(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return reports.rsmi(from, to, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/reorder")
    public List<MasterDataService.ItemView> reorder() {
        return reports.reorder();
    }
}
