package ph.gov.pcso.fas.accountsreceivable.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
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

/**
 * The write-off policy form and write-off requests (Increment 160). The policy itself is proposed and approved as the
 * setting ar.writeoff-policy through {@code POST /api/v1/config/versions} (maker-checker); these endpoints read it, check
 * a draft of it and preview a sample receivable against it.
 */
@RestController
@RequestMapping("/api/v1/ar")
class WriteOffPolicyController {

    private final WriteOffRequestService service;

    WriteOffPolicyController(WriteOffRequestService service) {
        this.service = service;
    }

    @GetMapping("/write-off-policy")
    public WriteOffRequestService.PolicyView policy() {
        return service.policy();
    }

    record PolicyText(@NotNull @Size(max = 4000) String value) {
    }

    @PostMapping("/write-off-policy/validate")
    public List<String> validate(@Valid @RequestBody PolicyText b) {
        return service.validate(b.value());
    }

    record Preview(@Size(max = 4000) String value, @NotBlank String type, @NotBlank String ground, @NotNull BigDecimal amount, @NotNull LocalDate incurredOn,
            LocalDate lastMovementOn, @Size(max = 50) String account, LocalDate asOf, List<@Size(max = 200) String> documents) {
    }

    @PostMapping("/write-off-policy/preview")
    public WriteOffRequestService.EvaluationView preview(@Valid @RequestBody Preview b) {
        return service.preview(b.value(), new WriteOffRequestService.Sample(b.type(), b.ground(), b.amount(), b.incurredOn(), b.lastMovementOn(), b.account(),
                b.asOf(), b.documents()));
    }

    @GetMapping("/write-off-requests")
    public List<WriteOffRequestService.RequestView> requests() {
        return service.list();
    }

    @GetMapping("/write-off-requests/{id}")
    public WriteOffRequestService.RequestView request(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/write-off-requests")
    public WriteOffRequestService.RequestView create(@RequestBody WriteOffRequestService.RequestInput b) {
        return service.create(b);
    }

    @PutMapping("/write-off-requests/{id}")
    public WriteOffRequestService.RequestView update(@PathVariable UUID id, @RequestBody WriteOffRequestService.RequestInput b) {
        return service.update(id, b);
    }

    @GetMapping("/write-off-requests/{id}/check")
    public WriteOffRequestService.EvaluationView check(@PathVariable UUID id) {
        return service.check(id);
    }

    @PostMapping("/write-off-requests/{id}/submit")
    public WriteOffRequestService.RequestView submit(@PathVariable UUID id) {
        return service.submit(id);
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/write-off-requests/{id}/withdraw")
    public WriteOffRequestService.RequestView withdraw(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return service.withdraw(id, b.reason());
    }

    record CoaDecision(boolean approved, @NotBlank @Size(max = 100) String reference, @NotNull LocalDate decidedOn, @Size(max = 1000) String note) {
    }

    @PostMapping("/write-off-requests/{id}/coa-decision")
    public WriteOffRequestService.RequestView coaDecision(@PathVariable UUID id, @Valid @RequestBody CoaDecision b) {
        return service.externalDecision(id, b.approved(), b.reference(), b.decidedOn(), b.note());
    }

    record Recovery(@NotNull BigDecimal amount, @NotNull LocalDate recoveredOn, @NotBlank @Size(max = 60) String receiptRef, @Size(max = 1000) String note) {
    }

    @PostMapping("/write-off-requests/{id}/recoveries")
    public WriteOffRequestService.RecoveryView recover(@PathVariable UUID id, @Valid @RequestBody Recovery b) {
        return service.requestRecovery(id, b.amount(), b.recoveredOn(), b.receiptRef(), b.note());
    }

    @GetMapping("/write-off-report")
    public WriteOffRequestService.Report report(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.report(from, to);
    }
}
