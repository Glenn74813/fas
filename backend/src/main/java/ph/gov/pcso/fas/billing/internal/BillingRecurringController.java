package ph.gov.pcso.fas.billing.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Changes to recurring schedules and the approval of adjusted penalties and fees (TOR 16.1). */
@RestController
@RequestMapping("/api/v1/billing")
class BillingRecurringController {

    private final BillingRecurringChanges recurring;
    private final BillingChargeAdjustments adjustments;

    BillingRecurringController(BillingRecurringChanges recurring, BillingChargeAdjustments adjustments) {
        this.recurring = recurring;
        this.adjustments = adjustments;
    }

    @GetMapping("/recurring/{id}")
    public BillingStatements.RecurringView recurring(@PathVariable UUID id) {
        return recurring.get(id);
    }

    @PutMapping("/recurring/{id}")
    public BillingStatements.RecurringView edit(@PathVariable UUID id, @RequestBody BillingRecurringChanges.RecurringEdit body) {
        return recurring.edit(id, body);
    }

    @GetMapping("/recurring/{id}/changes")
    public List<BillingRecurringChanges.RecurringChangeView> changes(@PathVariable UUID id) {
        return recurring.changes(id);
    }

    @GetMapping("/recurring/{id}/preview")
    public List<BillingRecurringChanges.RecurringBillDate> preview(@PathVariable UUID id, @RequestParam(required = false) Integer count) {
        return recurring.preview(id, count);
    }

    @GetMapping("/recurring/{id}/bills")
    public List<BillingRecurringChanges.RecurringBillRaised> bills(@PathVariable UUID id) {
        return recurring.raised(id);
    }

    @GetMapping("/charge-adjustments")
    public List<BillingChargeAdjustments.ChargeAdjustmentView> adjustments(@RequestParam(required = false) String status) {
        return adjustments.list(status);
    }

    @GetMapping("/bills/{id}/charge-adjustment")
    public BillingChargeAdjustments.ChargeAdjustmentView adjustment(@PathVariable UUID id) {
        return adjustments.forBill(id);
    }
}
