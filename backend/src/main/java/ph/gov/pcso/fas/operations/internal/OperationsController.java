package ph.gov.pcso.fas.operations.internal;

import jakarta.validation.constraints.Size;
import java.time.Instant;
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
import ph.gov.pcso.fas.audit.SecurityLog;

/** The error and transaction logs and the security events (TOR 27.4, 27.5.4-27.5.6). */
@RestController
@RequestMapping("/api/v1/ops")
class OperationsController {

    private final OperationsLogs logs;

    OperationsController(OperationsLogs logs) {
        this.logs = logs;
    }

    @GetMapping("/summary")
    public OperationsLogs.Counts summary() {
        return logs.counts();
    }

    @GetMapping("/errors")
    public List<OperationsLogs.ErrorRow> errors(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String severity, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return logs.errors(from, to, severity, status, page, size);
    }

    @GetMapping("/errors/{id}")
    public OperationsLogs.ErrorDetail error(@PathVariable UUID id) {
        return logs.error(id);
    }

    record Handling(@Size(max = 1000) String resolution) {
    }

    @PostMapping("/errors/{id}/acknowledge")
    public OperationsLogs.ErrorDetail acknowledge(@PathVariable UUID id) {
        return logs.handle(id, "acknowledge", null);
    }

    @PostMapping("/errors/{id}/resolve")
    public OperationsLogs.ErrorDetail resolve(@PathVariable UUID id, @RequestBody Handling body) {
        return logs.handle(id, "resolve", body.resolution());
    }

    @GetMapping("/transactions")
    public List<OperationsLogs.TransactionRow> transactions(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) Long userId, @RequestParam(required = false) String status,
            @RequestParam(required = false) String transactionId, @RequestParam(required = false) String path,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return logs.transactions(from, to, userId, status, transactionId, path, page, size);
    }

    @GetMapping("/security-events")
    public List<SecurityLog.Event> securityEvents(@RequestParam(defaultValue = "7") int days, @RequestParam(defaultValue = "false") boolean alertsOnly) {
        return logs.securityEvents(days, alertsOnly);
    }
}
