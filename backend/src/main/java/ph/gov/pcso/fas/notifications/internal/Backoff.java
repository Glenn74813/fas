package ph.gov.pcso.fas.notifications.internal;

import java.time.Duration;
import java.util.List;

/** Retry schedule for e-mail and SMS delivery: 1 min, 5 min, 15 min, 1 h, 6 h, then give up and alert. */
final class Backoff {

    static final List<Duration> SCHEDULE = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15),
            Duration.ofHours(1), Duration.ofHours(6));

    private Backoff() {
    }

    /** Delay before the next attempt after {@code failedAttempts} failures, or null when no attempts remain. */
    static Duration delayAfter(int failedAttempts) {
        return failedAttempts >= 1 && failedAttempts <= SCHEDULE.size() ? SCHEDULE.get(failedAttempts - 1) : null;
    }
}
