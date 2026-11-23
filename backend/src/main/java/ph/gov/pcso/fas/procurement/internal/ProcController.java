package ph.gov.pcso.fas.procurement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/procurement")
class ProcController {

    private final PurchaseRequestService requests;
    private final CanvassService canvass;
    private final PurchaseOrderService orders;

    ProcController(PurchaseRequestService requests, CanvassService canvass, PurchaseOrderService orders) {
        this.requests = requests;
        this.canvass = canvass;
        this.orders = orders;
    }

    record Ack(@Size(max = 1000) String budgetAcknowledgement) {
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    // --- purchase requests (TOR 24.1) ---

    @GetMapping("/pr-categories")
    public List<PrCategories.Category> categories() {
        return requests.categories();
    }

    /** Standard item codes from the item master for request lines (TOR 22.3.2). */
    @GetMapping("/items")
    public List<ph.gov.pcso.fas.procurement.ItemCatalog.CatalogItem> items(@RequestParam(required = false) String q) {
        return requests.items(q);
    }

    @GetMapping("/requests")
    public List<PurchaseRequestService.PrView> requests(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return requests.list(status, from, to);
    }

    @GetMapping("/requests/register")
    public List<PurchaseRequestService.RegisterRow> register(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return requests.register(from, to);
    }

    @GetMapping("/requests/{id}")
    public PurchaseRequestService.PrView request(@PathVariable UUID id) {
        return requests.get(id);
    }

    @PostMapping("/requests")
    public PurchaseRequestService.PrView create(@RequestBody PurchaseRequestService.PrInput b) {
        return requests.save(null, b);
    }

    @PutMapping("/requests/{id}")
    public PurchaseRequestService.PrView update(@PathVariable UUID id, @RequestBody PurchaseRequestService.PrInput b) {
        return requests.save(id, b);
    }

    @GetMapping("/requests/{id}/budget")
    public List<PurchaseRequestService.BudgetCheck> prBudget(@PathVariable UUID id) {
        return requests.budgetCheck(id);
    }

    @PostMapping("/requests/{id}/submit")
    public PurchaseRequestService.PrView submit(@PathVariable UUID id, @Valid @RequestBody Ack b) {
        return requests.submit(id, b.budgetAcknowledgement());
    }

    @PostMapping("/requests/{id}/cancel")
    public PurchaseRequestService.PrView cancel(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return requests.cancel(id, b.reason());
    }

    @PostMapping(value = "/requests/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProcAttachments.FileView attachToPr(@PathVariable UUID id, @RequestPart("file") MultipartFile file) throws IOException {
        try (var in = file.getInputStream()) {
            return requests.attach(id, file.getOriginalFilename(), in);
        }
    }

    // --- canvass (TOR 24.2.4, 24.2.8, 24.2.9) ---

    @GetMapping("/requests/{id}/canvass")
    public CanvassService.Summary canvass(@PathVariable UUID id) {
        return canvass.summary(id);
    }

    @PostMapping("/pr-lines/{lineId}/quotations")
    public CanvassService.Summary quote(@PathVariable UUID lineId, @RequestBody CanvassService.QuoteInput b) {
        return canvass.quote(lineId, b);
    }

    record Award(@NotNull UUID supplierId, @Size(max = 1000) String reason) {
    }

    @PostMapping("/pr-lines/{lineId}/award")
    public CanvassService.Summary award(@PathVariable UUID lineId, @Valid @RequestBody Award b) {
        return canvass.award(lineId, b.supplierId(), b.reason());
    }

    @GetMapping("/lowest-prices")
    public List<CanvassService.PriceRow> lowest(@RequestParam String item, @RequestParam(defaultValue = "10") int top) {
        return canvass.lowest(item, top);
    }

    // --- purchase orders (TOR 24.2) ---

    @GetMapping("/orders")
    public List<PurchaseOrderService.PoView> orders(@RequestParam(required = false) String status) {
        return orders.list(status);
    }

    @GetMapping("/orders/{id}")
    public PurchaseOrderService.PoView order(@PathVariable UUID id) {
        return orders.get(id);
    }

    record Generate(@NotNull List<UUID> prIds, @NotNull PurchaseOrderService.Terms terms) {
    }

    @PostMapping("/orders/generate")
    public List<PurchaseOrderService.PoView> generate(@Valid @RequestBody Generate b) {
        return orders.generate(b.prIds(), b.terms());
    }

    @PostMapping("/orders")
    public PurchaseOrderService.PoView createOrder(@RequestBody PurchaseOrderService.PoInput b) {
        return orders.create(b);
    }

    @PutMapping("/orders/{id}/terms")
    public PurchaseOrderService.PoView terms(@PathVariable UUID id, @RequestBody PurchaseOrderService.Terms b) {
        return orders.editTerms(id, b);
    }

    @GetMapping("/orders/{id}/budget")
    public List<PurchaseOrderService.BudgetCheck> poBudget(@PathVariable UUID id) {
        return orders.budgetCheck(id);
    }

    @PostMapping("/orders/{id}/submit")
    public PurchaseOrderService.PoView submitOrder(@PathVariable UUID id, @Valid @RequestBody Ack b) {
        return orders.submit(id, b.budgetAcknowledgement());
    }

    @PostMapping("/orders/{id}/discard")
    public PurchaseOrderService.PoView discard(@PathVariable UUID id, @RequestBody(required = false) Reason b) {
        return orders.discard(id, b == null ? null : b.reason());
    }

    @PostMapping("/orders/{id}/cancel")
    public PurchaseOrderService.PoView cancelOrder(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return orders.requestCancel(id, b.reason());
    }

    @PostMapping(value = "/orders/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProcAttachments.FileView attachToPo(@PathVariable UUID id, @RequestPart("file") MultipartFile file) throws IOException {
        try (var in = file.getInputStream()) {
            return orders.attach(id, file.getOriginalFilename(), in);
        }
    }
}
