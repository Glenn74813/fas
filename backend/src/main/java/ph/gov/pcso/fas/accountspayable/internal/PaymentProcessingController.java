package ph.gov.pcso.fas.accountspayable.internal;

import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Processing of payments (TOR 13): sources of funds, billings tracking, payment register, penalties, transmittals, RFP checklists. */
@RestController
@RequestMapping("/api/v1/ap")
class PaymentProcessingController {

    private final PaymentProcessing processing;
    private final PenaltyRegister penalties;
    private final TransmittalService transmittals;
    private final RequestDocuments requestDocuments;
    private final InvoiceMatchService invoices;

    PaymentProcessingController(PaymentProcessing processing, PenaltyRegister penalties, TransmittalService transmittals, RequestDocuments requestDocuments,
            InvoiceMatchService invoices) {
        this.processing = processing;
        this.penalties = penalties;
        this.transmittals = transmittals;
        this.requestDocuments = requestDocuments;
        this.invoices = invoices;
    }

    // --- 13.1 ---

    @GetMapping("/payment-requests/{id}/document-check")
    public RequestDocuments.Check requestDocumentCheck(@PathVariable UUID id) {
        return requestDocuments.check(id);
    }

    record ClaimTypeBody(@Size(max = 30) String claimType) {
    }

    @PutMapping("/payment-requests/{id}/claim-type")
    public RequestDocuments.Check requestClaimType(@PathVariable UUID id, @RequestBody ClaimTypeBody body) {
        return requestDocuments.setClaimType(id, body.claimType());
    }

    // --- 13.3: unmatched data by reason ---

    record ReasonCount(String code, long invoices, long lines) {
    }

    record ExceptionSummary(LocalDate asOf, List<ReasonCount> byReason, long unmatchedInvoices, long receiptsNotInvoiced) {
    }

    @GetMapping("/processing/match-exceptions/summary")
    public ExceptionSummary exceptionSummary(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        var r = invoices.exceptions(asOf);
        var lines = new TreeMap<String, Long>();
        var inv = new TreeMap<String, java.util.Set<UUID>>();
        for (var row : r.unmatchedInvoices()) {
            for (var x : row.exceptions()) {
                lines.merge(x.code(), 1L, Long::sum);
                inv.computeIfAbsent(x.code(), k -> new java.util.HashSet<>()).add(row.invoiceId());
            }
        }
        if (!r.receivedNotInvoiced().isEmpty()) {
            lines.put("RECEIVED_NOT_INVOICED", (long) r.receivedNotInvoiced().size());
        }
        return new ExceptionSummary(asOf == null ? LocalDate.now(java.time.ZoneId.of("Asia/Manila")) : asOf, lines.entrySet().stream()
                .map(e -> new ReasonCount(e.getKey(), inv.getOrDefault(e.getKey(), java.util.Set.of()).size(), e.getValue())).toList(),
                r.unmatchedInvoices().size(), r.receivedNotInvoiced().size());
    }

    // --- 13.6 ---

    @GetMapping("/vouchers/{id}/funding")
    public PaymentProcessing.Funding funding(@PathVariable UUID id) {
        return processing.funding(id);
    }

    @PutMapping("/vouchers/{id}/funding")
    public PaymentProcessing.Funding setFunding(@PathVariable UUID id, @RequestBody PaymentProcessing.FundingInput body) {
        return processing.setFunding(id, body);
    }

    @GetMapping("/processing/sources-and-uses")
    public PaymentProcessing.SourcesAndUses sourcesAndUses(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund) {
        return processing.sourcesAndUses(from, to, fund);
    }

    // --- 13.12 ---

    @GetMapping("/processing/billings")
    public PaymentProcessing.BillingTracking billings(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund, @RequestParam(required = false) List<Integer> buckets) {
        return processing.billings(asOf, fund, buckets);
    }

    // --- 13.16 ---

    @GetMapping("/processing/payment-register")
    public PaymentProcessing.PaymentRegister register(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String method, @RequestParam(required = false) UUID supplierId, @RequestParam(required = false) String bank) {
        return processing.register(from, to, fund, method, supplierId, bank);
    }

    // --- 13.13, 13.14 ---

    @GetMapping("/processing/penalties")
    public PenaltyRegister.Report penaltyReport(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return penalties.report(asOf, from, to);
    }

    @GetMapping("/processing/delivery-extensions")
    public List<PenaltyRegister.Extension> extensions(@RequestParam(required = false) String status) {
        return penalties.extensions(status);
    }

    @PostMapping("/processing/delivery-extensions")
    @ResponseStatus(HttpStatus.CREATED)
    public PenaltyRegister.Extension recordExtension(@RequestBody PenaltyRegister.ExtensionInput body) {
        return penalties.record(body);
    }

    record Decision(boolean approve, @Size(max = 1000) String reason) {
    }

    @PostMapping("/processing/delivery-extensions/{id}/decision")
    public PenaltyRegister.Extension decideExtension(@PathVariable UUID id, @RequestBody Decision body) {
        return penalties.decide(id, body.approve(), body.reason());
    }

    // --- 13.15 ---

    @GetMapping("/transmittals")
    public List<TransmittalService.Transmittal> transmittals(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return transmittals.list(from, to);
    }

    @PostMapping("/transmittals")
    @ResponseStatus(HttpStatus.CREATED)
    public TransmittalService.Transmittal transmit(@RequestBody TransmittalService.TransmittalInput body) {
        return transmittals.create(body);
    }

    @GetMapping("/transmittals/{id}")
    public TransmittalService.Transmittal transmittal(@PathVariable UUID id) {
        return transmittals.get(id);
    }

    record Receipt(@Size(max = 200) String receivedBy, Instant receivedAt) {
    }

    @PostMapping("/transmittals/{id}/receive")
    public TransmittalService.Transmittal receive(@PathVariable UUID id, @RequestBody Receipt body) {
        return transmittals.receive(id, body.receivedBy(), body.receivedAt());
    }

    @GetMapping("/vouchers/{id}/attachment-count")
    public Map<String, Integer> attachmentCount(@PathVariable UUID id) {
        return Map.of("documents", transmittals.documentsOf(id));
    }
}
