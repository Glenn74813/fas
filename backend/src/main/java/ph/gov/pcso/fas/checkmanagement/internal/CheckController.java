package ph.gov.pcso.fas.checkmanagement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

@RestController
@RequestMapping("/api/v1/checks")
class CheckController {

    private final CheckService checks;
    private final TreasuryReports reports;
    private final CheckStatusReports statusReports;

    CheckController(CheckService checks, TreasuryReports reports, CheckStatusReports statusReports) {
        this.statusReports = statusReports;
        this.reports = reports;
        this.checks = checks;
    }

    @GetMapping
    public List<CheckService.CheckView> search(@RequestParam(required = false) String status,
            @RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return checks.search(status, bankAccountId, from, to);
    }

    /** {@code fxRate} with {@code fxRateReason}: a settlement rate other than the approved one, for a foreign-currency voucher (TOR 1.14). */
    record Prepare(@NotNull UUID dvId, @NotNull UUID bankAccountId, LocalDate checkDate, java.math.BigDecimal fxRate, @Size(max = 500) String fxRateReason) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CheckService.CheckView prepare(@Valid @RequestBody Prepare b) {
        return checks.prepare(b.dvId(), b.bankAccountId(), b.checkDate(), b.fxRate(), b.fxRateReason());
    }

    record Batch(@NotNull UUID bankAccountId, LocalDate checkDate, @NotNull List<UUID> dvIds) {
    }

    @PostMapping("/batch")
    @ResponseStatus(HttpStatus.CREATED)
    public List<CheckService.CheckView> prepareBatch(@Valid @RequestBody Batch b) {
        return checks.prepareBatch(b.dvIds(), b.bankAccountId(), b.checkDate());
    }

    // --- reports (TOR 10.1.14, 15.1, 15.4, 15.7) ---

    @GetMapping("/reports/disbursement-record")
    public TreasuryReports.CheckDisbursementRecord disbursementRecord(@RequestParam UUID bankAccountId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return reports.checkDisbursementRecord(bankAccountId, from, to, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/reports/disbursed")
    public TreasuryReports.ChecksDisbursed disbursed(@RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) String fund,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return reports.checksDisbursed(bankAccountId, fund, from, to, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/reports/not-yet-available")
    public List<TreasuryReports.PendingRow> notYetAvailable(@RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return reports.notYetAvailable(bankAccountId, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/reports/preparation-times")
    public TreasuryReports.PreparationTimes preparationTimes(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.preparationTimes(from, to);
    }

    @GetMapping("/reports/stale")
    public TreasuryReports.StaleMonitor stale(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return reports.stale(asOf, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/reports/by-fund")
    public List<TreasuryReports.FundRow> byFund(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return reports.byFund(from, to, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    // --- check life reports (TOR 10.1.14(6)–(11), (14)): any period, by bank account, fund and office ---

    private static CheckStatusReports.Filters filters(UUID bankAccountId, String fund, UUID dimensionUnitId, String dimensionAsOf) {
        return CheckStatusReports.Filters.of(bankAccountId, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    /** Every check dated in the period with its status at the period's end, totalled per status (TOR 10.1.14(9)). */
    @GetMapping("/reports/status")
    public CheckStatusReports.StatusReport statusReport(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return statusReports.status(from, to, filters(bankAccountId, fund, dimensionUnitId, dimensionAsOf));
    }

    /** Checks spoiled, returned or cancelled in the period (TOR 10.1.14(6)). */
    @GetMapping("/reports/spoiled-returned-cancelled")
    public CheckStatusReports.CancelReport spoiledReturnedCancelled(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return statusReports.cancelled(from, to, filters(bankAccountId, fund, dimensionUnitId, dimensionAsOf));
    }

    /** Checks available for release: fully signed, on hand (TOR 10.1.14(7)). */
    @GetMapping("/reports/available-for-release")
    public CheckStatusReports.ReleaseReport availableForRelease(@RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return statusReports.availableForRelease(filters(bankAccountId, fund, dimensionUnitId, dimensionAsOf));
    }

    /** Checks not yet available for release, with the reason (TOR 10.1.14(8)). */
    @GetMapping("/reports/not-yet-available-for-release")
    public CheckStatusReports.ReleaseReport notYetAvailableForRelease(@RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return statusReports.notYetAvailable(filters(bankAccountId, fund, dimensionUnitId, dimensionAsOf));
    }

    /** Time monitoring of check preparation per user, each check and the averages, against the target (TOR 10.1.14(10), (11)). */
    @GetMapping("/reports/time-monitoring")
    public CheckStatusReports.TimeMonitor timeMonitoring(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID bankAccountId,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return statusReports.timeMonitor(from, to, filters(bankAccountId, fund, dimensionUnitId, dimensionAsOf));
    }

    /** The Checks and ADA Disbursements Record of a bank account, with its book balance running (TOR 10.1.14(14)). */
    @GetMapping("/reports/check-ada-record")
    public CheckStatusReports.CheckAdaRecord checkAdaRecord(@RequestParam UUID bankAccountId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return statusReports.checkAdaRecord(bankAccountId, from, to);
    }

    @GetMapping("/reports/cash-requirement")
    public List<TreasuryReports.FundRequirement> cashRequirement(@RequestParam(required = false) String fund) {
        return reports.cashRequirement(fund);
    }

    @PostMapping("/{id}/sign/{level}")
    public CheckService.CheckView sign(@PathVariable UUID id, @PathVariable int level) {
        return checks.sign(id, level); // levels 1 to 3; the check's amount decides which it needs (CHK_SIGN workflow)
    }

    record Release(@NotBlank @Size(max = 300) String releasedTo) {
    }

    @PostMapping("/{id}/release")
    public CheckService.CheckView release(@PathVariable UUID id, @Valid @RequestBody Release b) {
        return checks.release(id, b.releasedTo());
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    /** {@code kind}: SPOILED, RETURNED or CANCELLED (the default), TOR 10.1.14(6). */
    record CancelRequest(@NotBlank @Size(max = 1000) String reason, @Size(max = 10) String kind) {
    }

    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CheckService.CheckView cancel(@PathVariable UUID id, @Valid @RequestBody CancelRequest b) {
        return checks.requestCancel(id, b.reason(), b.kind());
    }

    @PostMapping("/{id}/lost")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CheckService.CheckView lost(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return checks.requestLost(id, b.reason());
    }

    record ReplaceRequest(LocalDate checkDate, @NotBlank String reason) {
    }

    @PostMapping("/{id}/replacement")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckService.CheckView replace(@PathVariable UUID id, @Valid @RequestBody ReplaceRequest b) {
        return checks.replace(id, b.checkDate(), b.reason());
    }

    @PostMapping("/{id}/stale")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CheckService.CheckView stale(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return checks.requestStale(id, b.reason());
    }

    record Booklet(@NotNull UUID bankAccountId, long firstNo, long lastNo, int digits) {
    }

    @PostMapping("/booklets")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckService.BookletView registerBooklet(@Valid @RequestBody Booklet b) {
        return checks.registerBooklet(b.bankAccountId(), b.firstNo(), b.lastNo(), b.digits());
    }

    @GetMapping("/booklets")
    public List<CheckService.BookletView> booklets(@RequestParam UUID bankAccountId) {
        return checks.booklets(bankAccountId);
    }

    @GetMapping("/position")
    public CheckService.CashPosition position(@RequestParam UUID bankAccountId) {
        return checks.position(bankAccountId);
    }

    @GetMapping(value = "/positive-pay.csv", produces = "text/csv")
    public ResponseEntity<byte[]> positivePay(@RequestParam UUID bankAccountId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"positive-pay-" + from + "-" + to + ".csv\"")
                .body(checks.positivePay(bankAccountId, from, to).getBytes(StandardCharsets.UTF_8));
    }
}

@Component
class CheckWorkflowListener {

    private final CheckService checks;

    CheckWorkflowListener(CheckService checks) {
        this.checks = checks;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (CheckService.CANCEL_WORKFLOW.equals(e.documentType()) || CheckService.STALE_WORKFLOW.equals(e.documentType())) {
            checks.complete(e);
        } else if (CheckService.SIGN_WORKFLOW.equals(e.documentType())) {
            checks.signingComplete(e);
        }
    }

    @EventListener
    void on(WorkflowEvents.TaskActed e) {
        if (CheckService.SIGN_WORKFLOW.equals(e.documentType())) {
            checks.signed(e);
        }
    }
}
