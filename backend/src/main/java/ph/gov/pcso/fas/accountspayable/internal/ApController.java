package ph.gov.pcso.fas.accountspayable.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

@RestController
@RequestMapping("/api/v1/ap")
class ApController {

    private final VoucherService vouchers;
    private final InvoiceMatchService invoices;
    private final ClaimTypes claimTypes;
    private final ph.gov.pcso.fas.shared.time.BusinessClock clock;

    ApController(VoucherService vouchers, InvoiceMatchService invoices, ClaimTypes claimTypes, ph.gov.pcso.fas.shared.time.BusinessClock clock) {
        this.claimTypes = claimTypes;
        this.clock = clock;
        this.vouchers = vouchers;
        this.invoices = invoices;
    }

    @GetMapping("/vouchers")
    public List<VoucherService.VoucherView> search(@RequestParam(required = false) String status,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID supplierId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return vouchers.search(status, fund, supplierId, from, to);
    }

    /** The same search, a page at a time and sorted (MP 17-03): sort by dvDate, dvNo, payee, netAmount, grossAmount, status or fund. */
    @GetMapping("/vouchers/page")
    public ph.gov.pcso.fas.shared.web.PageView<VoucherService.VoucherView> searchPage(@RequestParam(required = false) String status,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID supplierId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort, @RequestParam(required = false) String direction) {
        return vouchers.searchPage(status, fund, supplierId, from, to,
                ph.gov.pcso.fas.shared.web.PageView.request(page, size, sort, direction, VoucherService.SORTABLE, "dvDate"));
    }

    @PostMapping("/vouchers")
    @ResponseStatus(HttpStatus.CREATED)
    public VoucherService.VoucherView create(@RequestBody VoucherService.VoucherInput body) {
        return vouchers.create(body);
    }

    @GetMapping("/vouchers/{id}")
    public VoucherService.VoucherView get(@PathVariable UUID id) {
        return vouchers.get(id);
    }

    @PutMapping("/vouchers/{id}")
    public VoucherService.VoucherView update(@PathVariable UUID id, @RequestBody VoucherService.VoucherInput body) {
        return vouchers.update(id, body);
    }

    @GetMapping("/vouchers/{id}/preview")
    public VoucherService.Preview preview(@PathVariable UUID id) {
        return vouchers.preview(id);
    }

    record Submit(@Size(max = 1000) String budgetAcknowledgement) {
    }

    @PostMapping("/vouchers/{id}/submit")
    public VoucherService.VoucherView submit(@PathVariable UUID id, @Valid @RequestBody(required = false) Submit body) {
        return vouchers.submit(id, body == null ? null : body.budgetAcknowledgement());
    }

    record ClaimTypeBody(@Size(max = 30) String claimType) {
    }

    @PutMapping("/vouchers/{id}/claim-type")
    public VoucherService.VoucherView claimType(@PathVariable UUID id, @Valid @RequestBody ClaimTypeBody body) {
        return vouchers.setClaimType(id, body.claimType());
    }

    @GetMapping("/vouchers/{id}/document-check")
    public VoucherService.DocumentCheck documentCheck(@PathVariable UUID id) {
        return vouchers.documentCheck(id);
    }

    @GetMapping("/claim-types")
    public java.util.List<ClaimTypes.ClaimType> claimTypes() {
        return claimTypes.effective(clock.today());
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/vouchers/{id}/cancel")
    public VoucherService.VoucherView cancel(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        var dv = vouchers.get(id);
        return "DRAFT".equals(dv.status()) ? vouchers.cancelDraft(id, body.reason()) : vouchers.requestCancel(id, body.reason());
    }

    // --- supplier invoices and the three-way match (TOR 13.2–13.4) ---

    @GetMapping("/invoiceable-orders")
    public List<InvoiceMatchService.OpenOrder> invoiceable() {
        return invoices.invoiceable();
    }

    @GetMapping("/invoiceable-orders/{poId}")
    public InvoiceMatchService.OpenOrder openOrder(@PathVariable UUID poId) {
        return invoices.openOrder(poId);
    }

    @GetMapping("/invoices")
    public List<InvoiceMatchService.InvoiceView> invoices(@RequestParam(required = false) String status) {
        return invoices.list(status);
    }

    @PostMapping("/invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceMatchService.InvoiceView createInvoice(@RequestBody InvoiceMatchService.InvoiceInput body) {
        return invoices.create(body);
    }

    @GetMapping("/invoices/{id}")
    public InvoiceMatchService.InvoiceView invoice(@PathVariable UUID id) {
        return invoices.get(id);
    }

    @PutMapping("/invoices/{id}")
    public InvoiceMatchService.InvoiceView updateInvoice(@PathVariable UUID id, @RequestBody InvoiceMatchService.InvoiceInput body) {
        return invoices.update(id, body);
    }

    @PostMapping("/invoices/{id}/match")
    public InvoiceMatchService.InvoiceView rematch(@PathVariable UUID id) {
        return invoices.rematch(id);
    }

    @PostMapping("/invoices/{id}/submit")
    public InvoiceMatchService.InvoiceView submitInvoice(@PathVariable UUID id, @Valid @RequestBody(required = false) Submit body) {
        return invoices.submit(id, body == null ? null : body.budgetAcknowledgement());
    }

    record CancelInvoice(@Size(max = 1000) String reason) {
    }

    @PostMapping("/invoices/{id}/cancel")
    public InvoiceMatchService.InvoiceView cancelInvoice(@PathVariable UUID id, @Valid @RequestBody(required = false) CancelInvoice body) {
        return invoices.cancel(id, body == null ? null : body.reason());
    }

    record PrepareVoucher(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dvDate, @Size(max = 2000) String particulars) {
    }

    @PostMapping("/invoices/{id}/voucher")
    public InvoiceMatchService.InvoiceView prepareVoucher(@PathVariable UUID id, @Valid @RequestBody(required = false) PrepareVoucher body) {
        return invoices.prepareVoucher(id, body == null ? null : body.dvDate(), body == null ? null : body.particulars());
    }

    @GetMapping("/reports/match-exceptions")
    public InvoiceMatchService.ExceptionReport matchExceptions(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return invoices.exceptions(asOf);
    }

    @GetMapping("/reports/billing-age")
    public List<InvoiceMatchService.BillingAgeRow> billingAge(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return invoices.billingAge(asOf, dimensionUnitId, dimensionAsOf);
    }

    @GetMapping("/reports/aging")
    public List<VoucherService.AgingRow> aging(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) List<Integer> buckets, @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return vouchers.aging(asOf, buckets, dimensionUnitId, dimensionAsOf);
    }

    @GetMapping("/reports/supplier-ledger")
    public List<VoucherService.LedgerRow> supplierLedger(@RequestParam UUID supplierId) {
        return vouchers.supplierLedger(supplierId);
    }

    @GetMapping("/reports/withheld")
    public Map<String, BigDecimal> withheld(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return vouchers.withheld(from, to);
    }
}

@Component
class ApWorkflowListener {

    private final VoucherService vouchers;
    private final InvoiceMatchService invoices;
    private final DeliveryPenaltyService penalties;
    private final PaymentRequestService requests;
    private final ExpenseScheduleService schedules;

    ApWorkflowListener(VoucherService vouchers, InvoiceMatchService invoices, DeliveryPenaltyService penalties, PaymentRequestService requests,
            ExpenseScheduleService schedules) {
        this.schedules = schedules;
        this.vouchers = vouchers;
        this.invoices = invoices;
        this.penalties = penalties;
        this.requests = requests;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case VoucherService.WORKFLOW -> vouchers.complete(e);
            case VoucherService.CANCEL_WORKFLOW -> vouchers.completeCancel(e);
            case InvoiceMatchService.WORKFLOW -> invoices.complete(e);
            case DeliveryPenaltyService.WORKFLOW -> penalties.complete(e);
            case PaymentRequestService.WORKFLOW -> requests.complete(e);
            case ExpenseScheduleService.WORKFLOW -> schedules.complete(e);
            default -> {
                // not ours
            }
        }
    }
}
