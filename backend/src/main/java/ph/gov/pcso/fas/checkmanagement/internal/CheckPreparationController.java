package ph.gov.pcso.fas.checkmanagement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Check preparation, controls and banking (increment 93; TOR 15.9, 15.11, 15.13-15.15, 15.18, 15.19). No request here
 * (or anywhere) carries a way to skip the funds check.
 */
@RestController
@RequestMapping("/api/v1/checks")
class CheckPreparationController {

    private final CheckControls controls;
    private final CheckAssignmentRules rules;
    private final ManualChecks manual;
    private final CheckBatches batches;
    private final CheckPrinting printing;
    private final BankInterfaces interfaces;
    private final PositivePay positivePay;
    private final DisbursementApi vouchers;

    CheckPreparationController(CheckControls controls, CheckAssignmentRules rules, ManualChecks manual, CheckBatches batches, CheckPrinting printing,
            BankInterfaces interfaces, PositivePay positivePay, DisbursementApi vouchers) {
        this.controls = controls;
        this.rules = rules;
        this.manual = manual;
        this.batches = batches;
        this.printing = printing;
        this.interfaces = interfaces;
        this.positivePay = positivePay;
        this.vouchers = vouchers;
    }

    // --- funds (TOR 15.13) ---

    @GetMapping("/funds")
    public List<CheckControls.Funds> funds(@RequestParam(required = false) UUID bankAccountId) {
        return controls.fundsView(bankAccountId);
    }

    @GetMapping("/funds/refusals")
    public List<CheckControls.Refusal> refusals(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID bankAccountId) {
        return controls.refusals(from, to, bankAccountId);
    }

    // --- assignment rules (TOR 15.11) ---

    @GetMapping("/assignment-rules")
    public List<CheckAssignmentRules.RuleView> assignmentRules() {
        return rules.list();
    }

    @GetMapping("/assignment-rules/options")
    public CheckAssignmentRules.Options assignmentRuleOptions() {
        rules.list(); // read access
        return rules.options();
    }

    @PostMapping("/assignment-rules")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckAssignmentRules.RuleView proposeRule(@RequestBody CheckAssignmentRules.Proposal p) {
        return rules.propose(p);
    }

    @GetMapping("/assignment-rules/preview")
    public CheckAssignmentRules.Preview previewAssignment(@RequestParam UUID dvId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkDate) {
        var dv = vouchers.find(dvId).orElseThrow(() -> new Errors.NotFound("Voucher"));
        return rules.preview(dv, checkDate);
    }

    // --- one check by the rules (TOR 15.11, 15.18) ---

    record PrepareAssigned(@NotNull UUID dvId, UUID bankAccountId, LocalDate checkDate, @Size(max = 1000) String duplicateReason) {
    }

    @PostMapping("/prepare-assigned")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckService.CheckView prepareAssigned(@Valid @RequestBody PrepareAssigned b) {
        return batches.prepareOne(b.dvId(), b.bankAccountId(), b.checkDate(), b.duplicateReason());
    }

    // --- manual checks (TOR 15.9) ---

    @GetMapping("/manual/levels")
    public ManualChecks.Levels manualCheckLevels() {
        return manual.levels();
    }

    @GetMapping("/manual")
    public List<ManualChecks.ManualView> manualChecks(@RequestParam(required = false) String status) {
        return manual.list(status);
    }

    @PostMapping("/manual")
    @ResponseStatus(HttpStatus.CREATED)
    public ManualChecks.ManualView requestManual(@RequestBody ManualChecks.Request r) {
        return manual.request(r);
    }

    record Draw(@Size(max = 1000) String duplicateReason) {
    }

    @PostMapping("/manual/{id}/draw")
    public ManualChecks.ManualView drawManual(@PathVariable UUID id, @Valid @RequestBody(required = false) Draw b) {
        return manual.draw(id, b == null ? null : b.duplicateReason());
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/manual/{id}/withdraw")
    public ManualChecks.ManualView withdrawManual(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return manual.withdraw(id, b.reason());
    }

    // --- batches and reservations (TOR 15.18, 15.19) ---

    @GetMapping("/batches/candidates")
    public CheckBatches.Candidates candidates(@RequestParam(required = false) String fund, @RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) String payee, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) BigDecimal minAmount, @RequestParam(required = false) BigDecimal maxAmount) {
        return batches.candidates(new CheckBatches.Filter(fund, bankAccountId, payee, from, to, minAmount, maxAmount));
    }

    record Vouchers(@NotNull List<UUID> dvIds) {
    }

    @PostMapping("/batches/reservations")
    public CheckBatches.Reservation reserve(@Valid @RequestBody Vouchers b) {
        return batches.reserve(b.dvIds());
    }

    @PostMapping("/batches/reservations/release")
    public Map<String, Integer> releaseReservations(@Valid @RequestBody Vouchers b) {
        return Map.of("released", batches.release(b.dvIds()));
    }

    @PostMapping("/batches")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckBatches.BatchView prepareBatch(@RequestBody CheckBatches.BatchRequest b) {
        return batches.prepare(b);
    }

    @GetMapping("/batches")
    public List<CheckBatches.BatchView> listBatches(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return batches.batches(from, to);
    }

    // --- printing (TOR 15.19) ---

    @GetMapping("/print-queue")
    public CheckPrinting.Queue printQueue(@RequestParam UUID bankAccountId) {
        return printing.queue(bankAccountId);
    }

    record RunRequest(@NotNull UUID bankAccountId, List<UUID> checkIds) {
    }

    @PostMapping("/print-runs")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckPrinting.RunView printRun(@Valid @RequestBody RunRequest b) {
        return printing.run(b.bankAccountId(), b.checkIds());
    }

    record AlignmentRequest(@NotNull UUID bankAccountId) {
    }

    @PostMapping("/print-runs/alignment")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckPrinting.RunView alignment(@Valid @RequestBody AlignmentRequest b) {
        return printing.alignment(b.bankAccountId());
    }

    record Confirm(List<UUID> spoiledCheckIds, @Size(max = 900) String reason) {
    }

    @PostMapping("/print-runs/{id}/confirm")
    public CheckPrinting.RunView confirmRun(@PathVariable UUID id, @Valid @RequestBody Confirm b) {
        return printing.confirm(id, b.spoiledCheckIds(), b.reason());
    }

    @GetMapping("/print-runs")
    public List<CheckPrinting.RunView> printRuns(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID bankAccountId) {
        return printing.runs(from, to, bankAccountId);
    }

    @GetMapping("/print-log")
    public List<CheckPrinting.LogEntry> printLog(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return printing.printLog(from, to);
    }

    record ReprintRequest(@NotNull UUID checkId, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/reprints")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckPrinting.ReprintView requestReprint(@Valid @RequestBody ReprintRequest b) {
        return printing.requestReprint(b.checkId(), b.reason());
    }

    @GetMapping("/reprints")
    public List<CheckPrinting.ReprintView> reprints(@RequestParam(required = false) String status) {
        return printing.reprints(status);
    }

    // --- bank interfaces (TOR 15.14, 15.15) ---

    @GetMapping("/bank-interfaces")
    public List<BankInterfaces.ProfileView> bankInterfaces() {
        return interfaces.list();
    }

    @GetMapping("/bank-interfaces/demo-layouts")
    public Map<String, String> demoLayouts() {
        interfaces.list(); // read access
        return interfaces.demoLayouts();
    }

    @GetMapping("/bank-interfaces/placeholder-layouts")
    public List<PlaceholderLayouts.Placeholder> placeholderLayouts() {
        interfaces.list(); // read access
        return PlaceholderLayouts.all();
    }

    @PostMapping("/bank-interfaces")
    @ResponseStatus(HttpStatus.CREATED)
    public BankInterfaces.ProfileView proposeInterface(@RequestBody BankInterfaces.Proposal p) {
        return interfaces.propose(p);
    }

    record LayoutPreview(@NotBlank String layout) {
    }

    @PostMapping("/bank-interfaces/preview")
    public Map<String, String> previewLayout(@Valid @RequestBody LayoutPreview b) {
        return Map.of("file", interfaces.preview(b.layout()));
    }

    /** The bank's statement file turned into PCSO's statement upload (CSV), to load under Uploads as a bank statement. */
    @PostMapping(value = "/bank-interfaces/statement", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = "text/csv")
    public ResponseEntity<byte[]> convertStatement(@RequestParam UUID bankAccountId, @RequestPart("file") MultipartFile file) throws IOException {
        var csv = interfaces.convertStatement(bankAccountId, new String(file.getBytes(), StandardCharsets.UTF_8));
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"bank-statement-upload.csv\"").body(csv.getBytes(StandardCharsets.UTF_8));
    }

    // --- positive pay (TOR 15.14) ---

    @GetMapping("/positive-pay/files")
    public List<PositivePay.FileView> positivePayFiles(@RequestParam(required = false) UUID bankAccountId) {
        return positivePay.files(bankAccountId);
    }

    record Generate(@NotNull UUID bankAccountId) {
    }

    @PostMapping("/positive-pay/files")
    public ResponseEntity<PositivePay.FileView> generatePositivePay(@Valid @RequestBody Generate b) {
        return positivePay.generate(b.bankAccountId()).map(f -> ResponseEntity.status(HttpStatus.CREATED).body(f))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping(value = "/positive-pay/files/{id}/content", produces = "text/plain")
    public ResponseEntity<byte[]> positivePayContent(@PathVariable UUID id) {
        var f = positivePay.download(id);
        return ResponseEntity.ok().contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + f.fileName().replace("\"", "") + "\"")
                .body(positivePay.content(id).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping("/positive-pay/files/{id}/send")
    public PositivePay.FileView sendPositivePay(@PathVariable UUID id) {
        return positivePay.send(id);
    }

    record Ack(boolean accepted, @Size(max = 100) String reference, @Size(max = 1000) String note) {
    }

    @PostMapping("/positive-pay/files/{id}/acknowledgement")
    public PositivePay.FileView acknowledge(@PathVariable UUID id, @Valid @RequestBody Ack b) {
        return positivePay.acknowledge(id, b.accepted(), b.reference(), b.note());
    }

    @GetMapping("/positive-pay/exceptions")
    public List<PositivePay.ExceptionView> positivePayExceptions(@RequestParam(required = false) String status) {
        return positivePay.exceptions(status);
    }

    record Exceptions(@NotNull UUID bankAccountId, @NotNull List<PositivePay.PresentedCheck> checks) {
    }

    @PostMapping("/positive-pay/exceptions")
    @ResponseStatus(HttpStatus.CREATED)
    public List<PositivePay.ExceptionView> recordExceptions(@Valid @RequestBody Exceptions b) {
        return positivePay.recordExceptions(b.bankAccountId(), b.checks());
    }

    record Decision(@NotBlank String decision, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/positive-pay/exceptions/{id}/decision")
    public PositivePay.ExceptionView decide(@PathVariable UUID id, @Valid @RequestBody Decision b) {
        return positivePay.decide(id, b.decision(), b.reason());
    }
}

/** The approvals of increment 93's documents. */
@Component
class CheckPreparationWorkflowListener {

    private final ManualChecks manual;
    private final CheckAssignmentRules rules;
    private final BankInterfaces interfaces;
    private final CheckPrinting printing;

    CheckPreparationWorkflowListener(ManualChecks manual, CheckAssignmentRules rules, BankInterfaces interfaces, CheckPrinting printing) {
        this.manual = manual;
        this.rules = rules;
        this.interfaces = interfaces;
        this.printing = printing;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case ManualChecks.WORKFLOW -> manual.complete(e);
            case CheckAssignmentRules.WORKFLOW -> rules.complete(e);
            case BankInterfaces.WORKFLOW -> interfaces.complete(e);
            case CheckPrinting.WORKFLOW -> printing.complete(e);
            default -> {
            }
        }
    }
}
