package ph.gov.pcso.fas.bankreconciliation.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bank-reconciliation")
class ReconController {

    private final ReconService recon;

    ReconController(ReconService recon) {
        this.recon = recon;
    }

    @GetMapping("/lines")
    public List<ReconService.LineView> lines(@RequestParam UUID bankAccountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status) {
        return recon.lines(bankAccountId, from, to, status);
    }

    record Match(@NotBlank String kind, UUID targetId, @Size(max = 1000) String note) {
    }

    @PostMapping("/lines/{id}/match")
    public ReconService.LineView match(@PathVariable UUID id, @Valid @RequestBody Match b) {
        return recon.match(id, b.kind(), b.targetId(), b.note());
    }

    @GetMapping("/reconciliation")
    public ReconService.Reconciliation reconcile(@RequestParam UUID bankAccountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return recon.reconcile(bankAccountId, asOf);
    }

    record Unmatch(@NotBlank @Size(max = 500) String reason) {
    }

    /** Undoes a wrong match; the check or deposit becomes outstanding again. */
    @PostMapping("/lines/{id}/unmatch")
    public ReconService.LineView unmatch(@PathVariable UUID id, @Valid @RequestBody Unmatch b) {
        return recon.unmatch(id, b.reason());
    }

    record Submit(@NotNull UUID bankAccountId, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf, @Size(max = 1000) String explanation) {
    }

    /** Keeps the reconciliation as of a date and sends it for review. */
    @PostMapping("/reconciliations")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public ReconRecords.Summary submit(@Valid @RequestBody Submit b) {
        return recon.submit(b.bankAccountId(), b.asOf(), b.explanation());
    }

    /**
     * Prepares the adjustment for bank-side items (charges, interest, errors) for someone else's approval, which posts
     * its journal at once (TOR 2.1.16).
     */
    @PostMapping("/adjustments")
    public ReconAdjustments.AdjustmentView adjust(@RequestBody ReconService.AdjustmentInput b) {
        return recon.prepareAdjustment(b);
    }

    @GetMapping("/adjustments")
    public List<ReconAdjustments.AdjustmentView> adjustments(@RequestParam UUID bankAccountId) {
        return recon.adjustments(bankAccountId);
    }

    @GetMapping("/reconciliations")
    public List<ReconRecords.Summary> history(@RequestParam UUID bankAccountId) {
        return recon.history(bankAccountId);
    }

    @GetMapping("/reconciliations/{id}")
    public ReconRecords.Kept kept(@PathVariable UUID id) {
        return recon.kept(id);
    }
}
