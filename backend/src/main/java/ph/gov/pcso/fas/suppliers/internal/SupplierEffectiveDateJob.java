package ph.gov.pcso.fas.suppliers.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.context.RequestContext;

/**
 * Puts supplier changes approved for a later date on the supplier record when their date comes (TOR 12.8): details
 * versions and status changes (e.g. a deactivation from the first of next month). Runs just after midnight.
 */
@Component
class SupplierEffectiveDateJob {

    private static final Logger log = LoggerFactory.getLogger(SupplierEffectiveDateJob.class);

    private final SupplierService suppliers;
    private final boolean enabled;

    SupplierEffectiveDateJob(SupplierService suppliers, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.suppliers = suppliers;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.suppliers.effective-cron:0 5 0 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("supplier-effective-dates"));
        try {
            var n = suppliers.applyDue();
            if (n > 0) {
                log.info("Applied effective-dated changes of {} supplier(s)", n);
            }
        } catch (RuntimeException e) {
            log.warn("Supplier changes due today could not be applied: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }
}
