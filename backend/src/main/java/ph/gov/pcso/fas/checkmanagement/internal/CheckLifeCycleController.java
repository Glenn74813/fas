package ph.gov.pcso.fas.checkmanagement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The check's life cycle: monitor, timeline, stale list, tags, journals held for approval and paid tags (TOR 15.5, 15.7, 15.8, 15.10, 15.12). */
@RestController
@RequestMapping("/api/v1/checks/life-cycle")
class CheckLifeCycleController {

    private final CheckLifeCycleReports reports;
    private final CheckTagging tagging;
    private final CheckJournalVouchers jevs;
    private final CheckReleasedVoids voids;
    private final OutsidePayments outside;

    private final OutsidePaymentLinks links;
    private final ReturnedUncashedHandling handling;

    CheckLifeCycleController(CheckLifeCycleReports reports, CheckTagging tagging, CheckJournalVouchers jevs, CheckReleasedVoids voids,
            OutsidePayments outside, OutsidePaymentLinks links, ReturnedUncashedHandling handling) {
        this.links = links;
        this.handling = handling;
        this.reports = reports;
        this.tagging = tagging;
        this.jevs = jevs;
        this.voids = voids;
        this.outside = outside;
    }

    // --- monitoring (TOR 15.7) ---

    @GetMapping("/monitor")
    public CheckLifeCycleReports.Monitor monitor(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) String fund,
            @RequestParam(required = false, defaultValue = "false") boolean all) {
        return reports.monitor(asOf, bankAccountId, fund, all);
    }

    @GetMapping(value = "/monitor.csv", produces = "text/csv")
    public ResponseEntity<byte[]> monitorCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) String fund,
            @RequestParam(required = false, defaultValue = "false") boolean all) {
        var m = reports.monitor(asOf, bankAccountId, fund, all);
        return csv("check-monitor-" + m.asOf() + ".csv", reports.monitorCsv(m));
    }

    @GetMapping("/checks/{id}/timeline")
    public CheckLifeCycleReports.Timeline timeline(@PathVariable UUID id) {
        return reports.timeline(id);
    }

    @GetMapping("/stale")
    public CheckLifeCycleReports.StaleList stale(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) String fund) {
        return reports.stale(asOf, bankAccountId, fund);
    }

    @GetMapping(value = "/stale.csv", produces = "text/csv")
    public ResponseEntity<byte[]> staleCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) String fund) {
        var l = reports.stale(asOf, bankAccountId, fund);
        return csv("stale-checks-" + l.asOf() + ".csv", reports.staleCsv(l));
    }

    // --- stale tagging and the JEVs held for approval (TOR 15.8, 15.10) ---

    record StaleTagging(@NotEmpty List<UUID> checkIds, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/stale")
    public List<CheckTagging.TagResult> tagStale(@Valid @RequestBody StaleTagging b) {
        return tagging.tagStale(b.checkIds(), b.reason());
    }

    @GetMapping("/journal-vouchers")
    public List<CheckJournalVouchers.Jev> journalVouchers(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return jevs.search(status, from, to);
    }

    @GetMapping("/checks/{id}/journal-vouchers")
    public List<CheckJournalVouchers.Jev> journalVouchersOf(@PathVariable UUID id) {
        return jevs.ofCheck(id);
    }

    // --- release, on hand, payee's receipt (TOR 15.12) ---

    record Release(@NotBlank @Size(max = 300) String releasedTo, @NotBlank @Size(max = 100) String idType, @NotBlank @Size(max = 100) String idNumber,
            @Size(max = 300) String authority, @Size(max = 60) String payeeOrNo, LocalDate payeeOrDate) {
    }

    @PostMapping("/checks/{id}/release")
    public CheckService.CheckView release(@PathVariable UUID id, @Valid @RequestBody Release b) {
        return tagging.release(id, new CheckTagging.ReleaseInput(b.releasedTo(), b.idType(), b.idNumber(), b.authority(), b.payeeOrNo(), b.payeeOrDate()));
    }

    record PayeeReceipt(@NotBlank @Size(max = 60) String orNo, LocalDate orDate) {
    }

    @PostMapping("/checks/{id}/payee-receipt")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void payeeReceipt(@PathVariable UUID id, @Valid @RequestBody PayeeReceipt b) {
        tagging.payeeReceipt(id, b.orNo(), b.orDate());
    }

    record OnHand(@NotEmpty List<UUID> checkIds, @NotBlank @Size(max = 200) String custodian, @Size(max = 200) String location, @Size(max = 500) String note) {
    }

    record Tagged(int checks) {
    }

    @PostMapping("/on-hand")
    public Tagged onHand(@Valid @RequestBody OnHand b) {
        return new Tagged(tagging.onHand(b.checkIds(), b.custodian(), b.location(), b.note()));
    }

    // --- reports of checks disbursed (TOR 15.12) ---

    record NewReport(@NotNull UUID bankAccountId, @NotNull LocalDate from, @NotNull LocalDate to) {
    }

    @PostMapping("/disbursement-reports")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckTagging.DisbursementReport report(@Valid @RequestBody NewReport b) {
        return tagging.report(b.bankAccountId(), b.from(), b.to());
    }

    @GetMapping("/disbursement-reports")
    public List<CheckTagging.DisbursementReport> reports(@RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return tagging.reports(bankAccountId, from, to);
    }

    @GetMapping("/disbursement-reports/{id}")
    public CheckTagging.DisbursementReport disbursementReport(@PathVariable UUID id) {
        return tagging.report(id);
    }

    record Remarks(@Size(max = 1000) String remarks) {
    }

    @PostMapping("/disbursement-reports/{id}/receive")
    public CheckTagging.DisbursementReport receive(@PathVariable UUID id, @Valid @RequestBody Remarks b) {
        return tagging.receive(id, b.remarks());
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/disbursement-reports/{id}/return")
    public CheckTagging.DisbursementReport returnReport(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return tagging.returnReport(id, b.reason());
    }

    // --- spoiled blank forms (TOR 15.10) ---

    record FormVoid(@NotNull UUID bankAccountId, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/form-voids")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CheckTagging.FormVoid voidForm(@Valid @RequestBody FormVoid b) {
        return tagging.voidForm(b.bankAccountId(), b.reason());
    }

    @GetMapping("/form-voids")
    public List<CheckTagging.FormVoid> formVoids(@RequestParam(required = false) UUID bankAccountId) {
        return tagging.formVoids(bankAccountId);
    }

    // --- paid tags (TOR 15.5) ---

    @GetMapping("/paid")
    public CheckLifeCycleReports.PaidRegister paid(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String status) {
        return reports.paid(from, to, fund, status);
    }

    @GetMapping(value = "/paid.csv", produces = "text/csv")
    public ResponseEntity<byte[]> paidCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String status) {
        var p = reports.paid(from, to, fund, status);
        return csv("paid-tags-" + p.from() + "-" + p.to() + ".csv", reports.paidCsv(p));
    }

    // --- void after release (increment 110, TOR 15.10) ---

    record ReleasedVoidRequest(@Size(max = 10) String source, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate returnedOn,
            @Size(max = 100) String bankRef, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/checks/{id}/void-after-release")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckReleasedVoids.ReleasedVoid voidAfterRelease(@PathVariable UUID id, @Valid @RequestBody ReleasedVoidRequest b) {
        return voids.request(id, new CheckReleasedVoids.VoidInput(b.source(), b.returnedOn(), b.bankRef(), b.reason()));
    }

    @GetMapping("/released-voids")
    public List<CheckReleasedVoids.ReleasedVoid> releasedVoids(@RequestParam(required = false) String status, @RequestParam(required = false) UUID checkId) {
        return voids.list(status, checkId);
    }

    // --- payments made outside FAS (increment 110, TOR 15.5) ---

    record OutsidePaymentRequest(@NotNull UUID dvId, UUID bankAccountId, @Size(max = 10) String method, @Size(max = 40) String bankRef,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate paidOn, UUID statementLineId, @Size(max = 1000) String note,
            java.math.BigDecimal fxRate, @Size(max = 500) String fxRateReason) {
    }

    @PostMapping("/outside-payments")
    @ResponseStatus(HttpStatus.CREATED)
    public OutsidePayments.OutsidePayment tagOutsidePayment(@Valid @RequestBody OutsidePaymentRequest b) {
        return outside.request(new OutsidePayments.PaymentInput(b.dvId(), b.bankAccountId(), b.method(), b.bankRef(), b.paidOn(), b.statementLineId(),
                b.note(), b.fxRate(), b.fxRateReason()));
    }

    @GetMapping("/outside-payments")
    public List<OutsidePayments.OutsidePayment> outsidePayments(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return outside.list(status, from, to);
    }

    @GetMapping("/outside-payments/suggestions")
    public List<OutsidePayments.Suggestion> outsidePaymentSuggestions(@RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return outside.suggestions(bankAccountId, from, to);
    }

    // --- increment 131: hand-tagged payments linked to statement lines; returned uncashed checks (TOR 15.5, 15.10) ---

    @GetMapping("/outside-payments/to-link")
    public List<OutsidePaymentLinks.PaymentToLink> outsidePaymentsToLink() {
        return links.toConfirm();
    }

    @GetMapping("/outside-payments/link-window")
    public OutsidePaymentLinks.Window outsidePaymentLinkWindow() {
        return links.window();
    }

    record LinkRequest(@NotNull UUID statementLineId) {
    }

    @PostMapping("/outside-payments/{id}/link")
    public OutsidePayments.OutsidePayment linkOutsidePayment(@PathVariable UUID id, @Valid @RequestBody LinkRequest b) {
        links.confirm(id, b.statementLineId());
        return outside.get(id);
    }

    @GetMapping("/returned-uncashed-handling")
    public ReturnedUncashedHandling.Handling returnedUncashedHandling() {
        return handling.inForce();
    }

    private static ResponseEntity<byte[]> csv(String name, String body) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"").body(body.getBytes(StandardCharsets.UTF_8));
    }
}
