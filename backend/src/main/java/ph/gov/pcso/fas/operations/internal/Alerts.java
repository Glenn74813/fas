package ph.gov.pcso.fas.operations.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Alerts to administrators (TOR 27.5.6): an in-app notice (and e-mail/SMS where configured) to every holder of a
 * permission. The same alert (by key) is sent at most once per quiet period, so a burst of failures is one alert.
 * Must run inside a transaction (see {@link AfterCommit}).
 */
@Component
class Alerts {

    private final NotificationApi notifications;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final Duration quiet;
    private final ConcurrentHashMap<String, Instant> lastSent = new ConcurrentHashMap<>();

    Alerts(NotificationApi notifications, UserDirectory users, BusinessClock clock,
            @Value("${fas.operations.alert-quiet-period:PT15M}") Duration quiet) {
        this.notifications = notifications;
        this.users = users;
        this.clock = clock;
        this.quiet = quiet;
    }

    /** Whether an alert under {@code key} is due now; marks it sent if so. */
    boolean due(String key) {
        var now = clock.now();
        var sent = new boolean[1];
        lastSent.compute(key, (k, last) -> {
            if (last == null || !now.isBefore(last.plus(quiet))) {
                sent[0] = true;
                return now;
            }
            return last;
        });
        if (lastSent.size() > 10_000) {
            lastSent.values().removeIf(t -> now.isAfter(t.plus(quiet)));
        }
        return sent[0];
    }

    /** Notifies every holder of {@code permission}; returns how many were notified. */
    int send(String permission, String category, String subject, String body, String link) {
        var holders = users.holders(permission, AccessGuard.Scope.ANY);
        holders.forEach(u -> notifications.notify(new NotificationApi.Notice(u.id(), category, ErrorLog.cut(subject, 200), ErrorLog.cut(body, 2000), link)));
        return holders.size();
    }

    void reset() {
        lastSent.clear();
    }
}
