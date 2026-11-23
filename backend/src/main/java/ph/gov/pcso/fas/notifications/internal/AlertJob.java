package ph.gov.pcso.fas.notifications.internal;

import java.time.ZoneId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Runs the scheduled alerts that are due (TOR 22.2.4), once a day each, from {@code fas.alerts.send-hour} (Manila time)
 * on. It checks every {@code fas.alerts.check-interval}, so a node that was down at that hour catches up later in the day.
 */
@Component
class AlertJob {

    private static final Logger log = LoggerFactory.getLogger(AlertJob.class);
    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

    private final AlertService alerts;
    private final BusinessClock clock;
    private final ErrorRecorder errors;
    private final boolean enabled;
    private final int sendHour;

    AlertJob(AlertService alerts, BusinessClock clock, ErrorRecorder errors, @Value("${fas.scheduling.enabled:true}") boolean enabled,
            @Value("${fas.alerts.send-hour:7}") int sendHour) {
        this.alerts = alerts;
        this.clock = clock;
        this.errors = errors;
        this.enabled = enabled;
        this.sendHour = sendHour;
    }

    @Scheduled(fixedDelayString = "${fas.alerts.check-interval:PT15M}", initialDelayString = "PT1M")
    void scheduled() {
        if (!enabled || clock.now().atZone(MANILA).getHour() < sendHour) {
            return;
        }
        RequestContext.set(RequestContext.system("scheduled-alerts"));
        try {
            runDue();
        } finally {
            RequestContext.clear();
        }
    }

    /** Runs every due subscription; one failing source does not hold back the others. Returns the notices sent. */
    int runDue() {
        var today = clock.today();
        int sent = 0;
        for (var d : alerts.active()) {
            try {
                if (alerts.run(d, today) > 0) {
                    sent++;
                }
            } catch (RuntimeException ex) {
                log.error("Scheduled alert {} failed", d.id(), ex);
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "SCHEDULED_ALERT_FAILED", ex.getMessage(), "scheduled-alerts",
                        "ntf.alert_subscription", "Skipped today; it runs again on its next due day", ex));
            }
        }
        return sent;
    }
}
