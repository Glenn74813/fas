package ph.gov.pcso.fas.operations.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Records retention (TOR 1.13): the schedule, post-audited years, the archive and disposals. */
@RestController
class RecordsRetentionController {

    private final RetentionSchedules schedules;
    private final RecordsArchive archive;
    private final RecordsDisposal disposal;

    RecordsRetentionController(RetentionSchedules schedules, RecordsArchive archive, RecordsDisposal disposal) {
        this.schedules = schedules;
        this.archive = archive;
        this.disposal = disposal;
    }

    // --- schedule ---

    @GetMapping("/api/v1/ops/retention/series")
    public List<RetentionSchedules.SeriesView> series(@RequestParam(required = false) String family) {
        return schedules.versions(family);
    }

    record SeriesInput(@NotBlank @Size(max = 40) String family, @NotBlank @Size(max = 300) String seriesTitle, @NotBlank @Size(max = 100) String grdsItem,
            Integer retentionYears, boolean permanent, @Min(0) @Max(100) int activeYears, boolean postAuditRequired, @NotBlank @Size(max = 500) String legalBasis,
            @NotBlank @Size(max = 300) String trigger, @NotNull LocalDate effectiveFrom, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/api/v1/ops/retention/series")
    public RetentionSchedules.SeriesView propose(@Valid @RequestBody SeriesInput in) {
        return schedules.propose(new RetentionSchedules.Proposal(in.family(), in.seriesTitle(), in.grdsItem(), in.retentionYears(), in.permanent(),
                in.activeYears(), in.postAuditRequired(), in.legalBasis(), in.trigger(), in.effectiveFrom(), in.reason()));
    }

    record Decision(@Size(max = 1000) String reason) {
    }

    @PostMapping("/api/v1/ops/retention/series/{id}/approve")
    public RetentionSchedules.SeriesView approveSeries(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        return schedules.approve(id, body.reason());
    }

    @PostMapping("/api/v1/ops/retention/series/{id}/reject")
    public RetentionSchedules.SeriesView rejectSeries(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        return schedules.reject(id, body.reason());
    }

    @PostMapping("/api/v1/ops/retention/series/{id}/withdraw")
    public RetentionSchedules.SeriesView withdrawSeries(@PathVariable UUID id) {
        return schedules.withdraw(id);
    }

    @GetMapping("/api/v1/ops/retention/post-audited-years")
    public List<RetentionSchedules.PostAuditedYear> postAudited() {
        return schedules.postAudited();
    }

    record PostAuditInput(@Min(1900) @Max(2200) int year, @NotBlank @Size(max = 200) String aarReference, @NotNull LocalDate aarDate,
            @Size(max = 1000) String remarks) {
    }

    @PostMapping("/api/v1/ops/retention/post-audited-years")
    public RetentionSchedules.PostAuditedYear recordPostAudit(@Valid @RequestBody PostAuditInput in) {
        return schedules.recordPostAudit(in.year(), in.aarReference(), in.aarDate(), in.remarks());
    }

    // --- archive ---

    record ArchiveRun(@NotBlank @Size(max = 40) String family) {
    }

    @PostMapping("/api/v1/ops/archive/batches")
    public RecordsArchive.BatchView archive(@Valid @RequestBody ArchiveRun body) {
        return archive.archive(body.family());
    }

    @GetMapping("/api/v1/ops/archive/batches")
    public List<RecordsArchive.BatchView> batches() {
        return archive.batches();
    }

    @GetMapping("/api/v1/ops/archive/batches/{id}/verify")
    public RecordsArchive.BatchCheck verify(@PathVariable UUID id) {
        return archive.verify(id);
    }

    @GetMapping("/api/v1/ops/archive/records")
    public List<RecordsArchive.ArchivedRow> search(@RequestParam(required = false) String family, @RequestParam(required = false) String number,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String party,
            @RequestParam(required = false) String status) {
        return archive.search(family, number, from, to, party, status);
    }

    @GetMapping("/api/v1/ops/archive/records/{id}")
    public RecordsArchive.ArchivedDetail view(@PathVariable UUID id) {
        return archive.view(id);
    }

    record Restore(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/api/v1/ops/archive/records/{id}/restore")
    public RecordsArchive.ArchivedDetail restore(@PathVariable UUID id, @Valid @RequestBody Restore body) {
        return archive.restore(id, body.reason());
    }

    // --- disposal ---

    @GetMapping("/api/v1/ops/disposals/candidates")
    public List<RecordsDisposal.Candidate> candidates(@RequestParam String family) {
        return disposal.candidates(family);
    }

    @GetMapping("/api/v1/ops/disposals")
    public List<RecordsDisposal.RequestView> requests() {
        return disposal.requests();
    }

    @GetMapping("/api/v1/ops/disposals/{id}")
    public RecordsDisposal.RequestDetail request(@PathVariable UUID id) {
        return disposal.detail(id);
    }

    record DisposalInput(@NotBlank @Size(max = 40) String family, List<UUID> records, @NotBlank @Size(max = 100) String napAuthorityNo,
            @NotNull LocalDate napAuthorityDate, @NotBlank String method, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/api/v1/ops/disposals")
    public RecordsDisposal.RequestDetail requestDisposal(@Valid @RequestBody DisposalInput in) {
        return disposal.request(new RecordsDisposal.NewRequest(in.family(), in.records(), in.napAuthorityNo(), in.napAuthorityDate(), in.method(), in.reason()));
    }

    @PostMapping("/api/v1/ops/disposals/{id}/approve")
    public RecordsDisposal.RequestDetail approveDisposal(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        return disposal.approve(id, body.reason());
    }

    @PostMapping("/api/v1/ops/disposals/{id}/reject")
    public RecordsDisposal.RequestDetail rejectDisposal(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        return disposal.reject(id, body.reason());
    }

    @PostMapping("/api/v1/ops/disposals/{id}/withdraw")
    public RecordsDisposal.RequestDetail withdrawDisposal(@PathVariable UUID id) {
        return disposal.withdraw(id);
    }
}
