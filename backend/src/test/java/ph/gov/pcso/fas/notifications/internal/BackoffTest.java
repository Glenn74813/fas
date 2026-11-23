package ph.gov.pcso.fas.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("MP-15-09")
class BackoffTest {

    @Test
    void retriesFiveTimesWithGrowingDelaysThenGivesUp() {
        assertThat(Backoff.delayAfter(1)).isEqualTo(Duration.ofMinutes(1));
        assertThat(Backoff.delayAfter(5)).isEqualTo(Duration.ofHours(6));
        assertThat(Backoff.delayAfter(6)).isNull();
        assertThat(Backoff.delayAfter(0)).isNull();
    }

    @Test
    void notificationStateFollowsTheSchedule() {
        var now = Instant.parse("2027-01-01T00:00:00Z");
        var n = new Notification(1, Notification.Channel.EMAIL, "TASK_PENDING", "s", "b", null, "a@example.test", now);
        assertThat(n.getStatus()).isEqualTo(Notification.Status.PENDING);
        for (int i = 1; i <= 5; i++) {
            assertThat(n.failed("relay down", now)).isFalse();
            assertThat(n.getStatus()).isEqualTo(Notification.Status.PENDING);
        }
        assertThat(n.failed("relay down", now)).isTrue();
        assertThat(n.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(n.getAttempts()).isEqualTo(6);
    }

    @Test
    void inAppNoticesAreUnreadUntilRead() {
        var n = new Notification(1, Notification.Channel.IN_APP, "TASK_PENDING", "s", "b", "/tasks", null, Instant.EPOCH);
        assertThat(n.getStatus()).isEqualTo(Notification.Status.UNREAD);
        n.markRead(Instant.EPOCH);
        assertThat(n.getStatus()).isEqualTo(Notification.Status.READ);
    }
}
