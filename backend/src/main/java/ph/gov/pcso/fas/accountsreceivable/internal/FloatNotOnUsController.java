package ph.gov.pcso.fas.accountsreceivable.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Float and Not-on-Us report of agents' remittances, and the bank's clearing facts per remittance (Increment 183, TOR 25.1.10). */
@RestController
@RequestMapping("/api/v1/ar")
class FloatNotOnUsController {

    private final FloatNotOnUsReport report;

    FloatNotOnUsController(FloatNotOnUsReport report) {
        this.report = report;
    }

    /**
     * Remittances dated {@code from} to {@code to} (default: the last seven days), their status as of {@code asOf}
     * (default {@code to}), summarised by DATE, AREA, BRANCH, BANK, CHANNEL (default) or ON_US. Filters: bank account
     * code, mode of payment, area and branch codes, onUs (ON_US, NOT_ON_US), clearing (FLOAT, OVERDUE, CLEARED, RETURNED).
     */
    @GetMapping("/float-report")
    public FloatNotOnUsReport.Report floatReport(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) LocalDate asOf, @RequestParam(required = false) String groupBy,
            @RequestParam(required = false) String bankAccount, @RequestParam(required = false) String paymentMode,
            @RequestParam(required = false) String area, @RequestParam(required = false) String branch,
            @RequestParam(required = false) String onUs, @RequestParam(required = false) String clearing) {
        return report.report(from, to, asOf, groupBy, new FloatNotOnUsReport.Filters(bankAccount, paymentMode, area, branch, onUs, clearing));
    }

    @PostMapping("/remittances/{id}/clearing")
    public FloatNotOnUsReport.Transaction recordClearing(@PathVariable UUID id, @RequestBody FloatNotOnUsReport.ClearingInput in) {
        return report.recordClearing(id, in);
    }
}
