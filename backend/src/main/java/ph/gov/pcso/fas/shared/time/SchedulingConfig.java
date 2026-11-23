package ph.gov.pcso.fas.shared.time;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;

/**
 * Background jobs (SLA escalation, notification delivery). Every job claims its work with a conditional update, so
 * several application nodes can run them safely. Tests switch scheduling off and invoke jobs directly. Each job also
 * checks {@code fas.scheduling.enabled} itself, because other libraries (Spring Session) enable scheduling too.
 *
 * <p>A failure a job does not handle itself goes to the error log (TOR 27.4.4); the job runs again at its next turn.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "fas.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {

    @Bean
    ThreadPoolTaskSchedulerCustomizer jobErrorsToErrorLog(ObjectProvider<ErrorRecorder> errors) {
        return scheduler -> scheduler.setErrorHandler(t -> {
            LoggerFactory.getLogger(SchedulingConfig.class).error("Background job failed", t);
            errors.getIfAvailable(() -> ErrorRecorder.NONE).record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "JOB_FAILED",
                    t.getMessage(), "scheduler:" + Thread.currentThread().getName(), null, "Run abandoned; the job runs again at its next turn", t));
        });
    }
}
