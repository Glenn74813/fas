package ph.gov.pcso.fas.bankreconciliation.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Daily reconciliation, statement schedules, investment statements and transaction downloads (TOR 18.1–18.4). */
@RestController
@RequestMapping("/api/v1/bank-reconciliation")
class DailyReconController {

    private final DailyReconciliation daily;
    private final StatementSchedules schedules;
    private final InvestmentStatements investments;
    private final TransactionDownload downloads;

    DailyReconController(DailyReconciliation daily, StatementSchedules schedules, InvestmentStatements investments, TransactionDownload downloads) {
        this.daily = daily;
        this.schedules = schedules;
        this.investments = investments;
        this.downloads = downloads;
    }

    // --- daily reconciliation (18.1, 18.4) ---

    @GetMapping("/daily-runs")
    public List<DailyReconciliation.RunView> runs(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "true") boolean currentOnly) {
        return daily.runs(from, to, currentOnly);
    }

    record RunRequest(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
    }

    /** Runs the daily reconciliation of a day now, over every bank account. */
    @PostMapping("/daily-runs")
    public DailyReconciliation.RunView run(@RequestBody RunRequest b) {
        return daily.run(b == null ? null : b.date());
    }

    @GetMapping("/daily-runs/{id}")
    public DailyReconciliation.RunDetail detail(@PathVariable UUID id, @RequestParam(required = false) String fund) {
        return daily.detail(id, fund);
    }

    @GetMapping("/daily-runs/{id}/outstanding")
    public List<DailyReconciliation.OutstandingItem> outstanding(@PathVariable UUID id, @RequestParam(required = false) UUID bankAccountId) {
        return daily.outstanding(id, bankAccountId);
    }

    record OutstandingDownload(UUID bankAccountId) {
    }

    /** The day's outstanding checks list as CSV (one account, or all). */
    @PostMapping(value = "/daily-runs/{id}/outstanding/download", produces = "text/csv")
    public ResponseEntity<byte[]> outstandingCsv(@PathVariable UUID id, @RequestBody(required = false) OutstandingDownload b) {
        return file(daily.outstandingCsv(id, b == null ? null : b.bankAccountId()), "outstanding-checks-" + id + ".csv");
    }

    record Review(@Size(max = 1000) String note) {
    }

    @PostMapping("/daily-runs/{id}/review")
    public DailyReconciliation.RunView review(@PathVariable UUID id, @Valid @RequestBody Review b) {
        return daily.review(id, b.note());
    }

    // --- statement schedules (18.2) ---

    @GetMapping("/schedules")
    public List<StatementSchedules.ScheduleView> schedules(@RequestParam(required = false) UUID bankAccountId) {
        return schedules.list(bankAccountId);
    }

    @PostMapping("/schedules")
    public StatementSchedules.ScheduleView propose(@RequestBody StatementSchedules.ScheduleInput b) {
        return schedules.propose(b);
    }

    record Decision(@NotNull Boolean approve, @Size(max = 1000) String reason) {
    }

    @PostMapping("/schedules/{id}/decision")
    public StatementSchedules.ScheduleView decide(@PathVariable UUID id, @Valid @RequestBody Decision b) {
        return schedules.decide(id, b.approve(), b.reason());
    }

    /** Files the banks have not sent by their schedule. */
    @GetMapping("/schedules/late")
    public List<StatementSchedules.LateFile> late() {
        return schedules.lateFilesForUser();
    }

    // --- investment statements (18.2) ---

    @GetMapping("/investment-statements")
    public InvestmentStatements.Comparison investmentStatement(@RequestParam UUID bankAccountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return investments.compare(bankAccountId, asOf);
    }

    // --- downloads (18.3) ---

    @GetMapping("/transactions/format")
    public TransactionDownload.FormatInUse downloadFormat() {
        return downloads.format();
    }

    /** Bank transactions of several accounts in PCSO's format. */
    @PostMapping(value = "/transactions/download", produces = "text/csv")
    public ResponseEntity<byte[]> download(@RequestBody TransactionDownload.DownloadInput b) {
        var to = b == null || b.to() == null ? LocalDate.now() : b.to();
        return file(downloads.download(b), "bank-transactions-" + (b == null || b.from() == null ? to : b.from()) + "-to-" + to + ".csv");
    }

    private static ResponseEntity<byte[]> file(byte[] bytes, String name) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(bytes);
    }
}
