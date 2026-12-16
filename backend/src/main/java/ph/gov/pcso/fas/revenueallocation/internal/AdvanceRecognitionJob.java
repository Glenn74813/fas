package ph.gov.pcso.fas.revenueallocation.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Recognizes advance sales as revenue every evening once the day's draws are held (TOR 19.5, 20.3; process inventory
 * §3.2): Dr {@code SALES/ADVANCE} / Cr {@code SALES/REVENUE}, one journal per draw date, as the recognition by hand.
 * It covers every draw up to today, so a day the job did not run is caught up on the next.
 *
 * <p>Schedule {@code fas.revenue.advance-recognition-cron}, PLACEHOLDER 22:30 Manila time: after PCSO's last regular
 * draw of the day (the 9:00 PM draw of the lotto games) and its results; a later time is safe, an earlier one would
 * leave that evening's draws to the next day. A draw that was not held should not be dated that day in the sales upload.
 */
@Component
class AdvanceRecognitionJob {

    private static final Logger log = LoggerFactory.getLogger(AdvanceRecognitionJob.class);

    private final SalesService sales;
    private final ErrorRecorder errors;
    private final BusinessClock clock;
    private final boolean enabled;

    AdvanceRecognitionJob(SalesService sales, ErrorRecorder errors, BusinessClock clock, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.sales = sales;
        this.errors = errors;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.revenue.advance-recognition-cron:0 30 22 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (enabled) {
            run();
        }
    }

    /** One run, as of today; also what the tests call. */
    SalesService.Recognition run() {
        RequestContext.set(RequestContext.system("rev-advance-recognition"));
        try {
            var r = sales.recognizeScheduled(clock.today());
            if (r.lines() > 0) {
                log.info("Recognized {} advance sales line(s), gross {}, in {} journal(s)", r.lines(), r.gross(), r.journals().size());
            }
            return r;
        } catch (RuntimeException e) {
            // e.g. a missing posting rule or a closed period: nothing is recognized, and the next evening tries again
            errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "ADVANCE_RECOGNITION_FAILED", e.getMessage(), "rev-advance-recognition",
                    "rev.sales_line", "Nothing recognized; retried at the next run", e));
            return null;
        } finally {
            RequestContext.clear();
        }
    }
}
