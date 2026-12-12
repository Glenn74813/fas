package ph.gov.pcso.fas.billing.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

@RestController
@RequestMapping("/api/v1/billing")
class BillingController {

    private final MasterService master;
    private final BillService bills;
    private final PaymentService payments;
    private final BillingReports reports;
    private final EisService eis;
    private final EDeliveryService delivery;
    private final BillSettings settings;
    private final AccountDetermination rules;
    private final BusinessClock clock;

    BillingController(EDeliveryService delivery, MasterService master, BillService bills, PaymentService payments, BillingReports reports, EisService eis, BillSettings settings,
            AccountDetermination rules, BusinessClock clock) {
        this.master = master;
        this.bills = bills;
        this.payments = payments;
        this.reports = reports;
        this.eis = eis;
        this.delivery = delivery;
        this.settings = settings;
        this.rules = rules;
        this.clock = clock;
    }

    record Reason(@Size(max = 1000) String reason) {
    }

    // --- customers and templates ---

    @GetMapping("/customers")
    public List<MasterService.CustomerView> customers(@RequestParam(required = false) String q) {
        return master.customers(q);
    }

    @PostMapping("/customers")
    public MasterService.CustomerView createCustomer(@RequestBody MasterService.CustomerInput b) {
        return master.saveCustomer(null, b);
    }

    @PutMapping("/customers/{id}")
    public MasterService.CustomerView updateCustomer(@PathVariable UUID id, @RequestBody MasterService.CustomerInput b) {
        return master.saveCustomer(id, b);
    }

    @GetMapping("/customers/{id}/ledger")
    public BillingReports.Ledger ledger(@PathVariable UUID id) {
        return reports.ledger(id);
    }

    @GetMapping("/templates")
    public List<MasterService.TemplateView> templates() {
        return master.templates();
    }

    /** @param effectiveFrom when the version takes effect once approved (none: on approval); @param changeNote what changed and on whose authority */
    record TemplateRequest(String kind, String name, MasterService.Layout layout, java.time.LocalDate effectiveFrom, String changeNote) {
    }

    @PostMapping("/templates")
    public MasterService.TemplateView requestTemplate(@RequestBody TemplateRequest b) {
        return master.requestTemplate(b.kind(), b.name(), b.layout(), b.effectiveFrom(), b.changeNote());
    }

    record TemplateRestore(java.time.LocalDate effectiveFrom, String changeNote) {
    }

    /** Restores an earlier version: a new proposal copying it, approved like any other (TOR 1.22). */
    @PostMapping("/templates/{id}/restore")
    public MasterService.TemplateView restoreTemplate(@PathVariable UUID id, @RequestBody TemplateRestore b) {
        return master.restoreTemplate(id, b.effectiveFrom(), b.changeNote());
    }

    record TemplateRetire(String reason) {
    }

    /** Retires a scheduled version before it takes effect. */
    @PostMapping("/templates/{id}/retire")
    public MasterService.TemplateView retireTemplate(@PathVariable UUID id, @RequestBody TemplateRetire b) {
        return master.retireTemplate(id, b.reason());
    }

    /** Two versions of a kind's template compared. */
    @GetMapping("/templates/compare")
    public ph.gov.pcso.fas.shared.text.VersionComparison compareTemplates(@RequestParam UUID left, @RequestParam UUID right) {
        return master.compareTemplates(left, right);
    }

    @PostMapping(value = "/templates/{id}/logo", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public MasterService.TemplateView logo(@PathVariable UUID id, @RequestParam("file") MultipartFile file) throws IOException {
        try (var in = file.getInputStream()) {
            return master.uploadLogo(id, file.getOriginalFilename(), in);
        }
    }

    /** What a bill line can use: approved revenue codes and taxes. */
    record Options(List<String> revenueCodes, List<BillRules.Tax> taxes) {
    }

    @GetMapping("/options")
    public Options options() {
        var today = clock.today();
        return new Options(rules.subtypes(Bill.EVENT, "REVENUE", today), settings.taxes(today).taxes());
    }

    // --- bills ---

    @GetMapping("/bills")
    public List<BillService.BillView> bills(@RequestParam(required = false) UUID customerId, @RequestParam(required = false) String status) {
        return bills.list(customerId, status);
    }

    @GetMapping("/bills/{id}")
    public BillService.BillView bill(@PathVariable UUID id) {
        return bills.get(id);
    }

    @PostMapping("/bills")
    public BillService.BillView createBill(@RequestBody BillService.BillInput b) {
        return bills.create(b);
    }

    @PutMapping("/bills/{id}")
    public BillService.BillView updateBill(@PathVariable UUID id, @RequestBody BillService.BillInput b) {
        return bills.update(id, b);
    }

    @PostMapping("/bills/{id}/finalize")
    public BillService.BillView finalizeBill(@PathVariable UUID id) {
        return bills.finalizeBill(id);
    }

    record Send(@Size(max = 200) String to) {
    }

    @PostMapping("/bills/{id}/send")
    public BillService.BillView send(@PathVariable UUID id, @Valid @RequestBody(required = false) Send b) {
        return bills.send(id, b == null ? null : b.to());
    }

    @PostMapping("/bills/{id}/cancel")
    public BillService.BillView cancelBill(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return bills.requestCancel(id, b.reason());
    }

    // --- payments and e-documents ---

    @GetMapping("/payments")
    public List<PaymentService.PaymentView> payments(@RequestParam(required = false) UUID customerId) {
        return payments.list(customerId);
    }

    @PostMapping("/payments")
    public PaymentService.PaymentView recordPayment(@RequestBody PaymentService.PaymentInput b) {
        return payments.record(b);
    }

    @PostMapping("/cash-sales")
    public PaymentService.PaymentView cashSale(@RequestBody PaymentService.CashSaleInput b) {
        return payments.cashSale(b);
    }

    @PostMapping("/payments/{id}/void")
    public PaymentService.PaymentView voidPayment(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return payments.requestVoid(id, b.reason());
    }

    @GetMapping("/documents")
    public List<PaymentService.EDocumentView> documents(@RequestParam(required = false) UUID customerId) {
        return payments.documents(customerId);
    }

    @GetMapping("/documents/{id}")
    public PaymentService.EDocumentView document(@PathVariable UUID id) {
        return payments.document(id);
    }

    // --- reports and the EIS queue ---

    @GetMapping("/lookup")
    public BillingReports.Lookup lookup(@RequestParam String q) {
        return reports.lookup(q);
    }

    @GetMapping("/reports/aging")
    public BillingReports.Aging aging(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) List<Integer> buckets, @RequestParam(required = false) java.util.UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return reports.aging(asOf, buckets, dimensionUnitId, dimensionAsOf);
    }

    // --- documents made available to their buyers (RMC 98-2026) ---

    @GetMapping("/deliveries")
    public List<EDeliveryService.DeliveryView> deliveries() {
        return delivery.list();
    }

    @GetMapping("/deliveries/{docType}/{docId}")
    public EDeliveryService.DeliveryView deliveryOf(@PathVariable String docType, @PathVariable UUID docId) {
        return delivery.find(docType, docId).orElseThrow(() -> new ph.gov.pcso.fas.shared.error.Errors.NotFound("The document's online copy"));
    }

    @PostMapping("/deliveries/{docType}/{docId}/send")
    public EDeliveryService.DeliveryView sendAgain(@PathVariable String docType, @PathVariable UUID docId, @Valid @RequestBody(required = false) Send b) {
        return delivery.sendAgain(docType, docId, b == null ? null : b.to());
    }

    @GetMapping("/eis")
    public List<EisService.SubmissionView> eis(@RequestParam(required = false) String status) {
        return eis.list(status);
    }

    @PostMapping("/eis/{id}/release")
    public EisService.SubmissionView release(@PathVariable UUID id) {
        return eis.release(id);
    }
}

/** Applies workflow outcomes for billing templates and cancellations; a refusal rolls the approval back. */
@Component
class BillingWorkflowListener {

    private final MasterService master;
    private final BillService bills;
    private final PaymentService payments;
    private final AdjustmentNoteService notes;

    private final OnlinePayments online;

    private final BillingChargeAdjustments chargeAdjustments;

    BillingWorkflowListener(MasterService master, BillService bills, PaymentService payments, AdjustmentNoteService notes, OnlinePayments online,
            BillingChargeAdjustments chargeAdjustments) {
        this.chargeAdjustments = chargeAdjustments;
        this.online = online;
        this.master = master;
        this.bills = bills;
        this.payments = payments;
        this.notes = notes;
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case Bill.TEMPLATE_WORKFLOW -> master.completeTemplate(e);
            case Bill.CANCEL_WORKFLOW -> {
                var ref = e.documentRef();
                var id = UUID.fromString(ref.substring(ref.indexOf(':') + 1));
                if (ref.startsWith("BILL:")) {
                    bills.completeCancel(id, e);
                } else {
                    payments.completeVoid(id, e);
                }
            }
            case AdjustmentNoteService.WORKFLOW -> notes.complete(UUID.fromString(e.documentRef()), e);
            case BillingChargeAdjustments.WORKFLOW -> chargeAdjustments.complete(e);
            case OnlinePayments.REFUND_WORKFLOW, OnlinePayments.RESOLUTION_WORKFLOW -> online.complete(e);
            default -> {
                // not ours
            }
        }
    }
}

/** Credit and debit notes on bills (RMC 5-2021 Annex B item 12). */
@RestController
@RequestMapping("/api/v1/billing/notes")
class AdjustmentNoteController {

    private final AdjustmentNoteService notes;

    AdjustmentNoteController(AdjustmentNoteService notes) {
        this.notes = notes;
    }

    @GetMapping
    public java.util.List<AdjustmentNoteService.NoteView> list() {
        return notes.list();
    }

    @GetMapping("/{id}")
    public AdjustmentNoteService.NoteView get(@PathVariable UUID id) {
        return notes.get(id);
    }

    @PostMapping
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public AdjustmentNoteService.NoteView request(@RequestBody AdjustmentNoteService.NoteInput body) {
        return notes.request(body);
    }
}
