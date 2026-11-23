package ph.gov.pcso.fas.operations.internal;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Forgets idempotency keys after a day (MP 17-04); a retry after that is a new request. */
@Component
class IdempotencyPurgeJob {

    static final Duration KEEP = Duration.ofHours(24);

    private final JdbcClient jdbc;
    private final BusinessClock clock;
    private final boolean enabled;

    IdempotencyPurgeJob(JdbcClient jdbc, BusinessClock clock, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${fas.operations.idempotency-purge-interval:PT1H}")
    void scheduled() {
        if (enabled) {
            purge();
        }
    }

    int purge() {
        var cutoff = LocalDateTime.ofInstant(clock.now().minus(KEEP), ZoneOffset.UTC);
        return jdbc.sql("DELETE FROM ops.idempotency_key WHERE created_at < :c").param("c", cutoff).update();
    }
}
