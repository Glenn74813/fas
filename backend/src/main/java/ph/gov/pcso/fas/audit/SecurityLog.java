package ph.gov.pcso.fas.audit;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The security events in the audit log (denials, failed sign-ins, throttling, unmask attempts and the alerts raised
 * on them) for the security administrators, who do not search the whole audit log. Callers check permissions.
 */
@Service
public class SecurityLog {

    private final JdbcClient jdbc;

    SecurityLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Event(long seq, Instant occurredAt, Long actorUserId, String actorName, String clientIp, String correlationId, String action,
            String severity, String reason, boolean alert) {
    }

    /** Newest first, since {@code from}; {@code alertsOnly} keeps those flagged for review. */
    @Transactional(readOnly = true)
    public List<Event> since(Instant from, boolean alertsOnly, int limit) {
        return jdbc.sql("""
                SELECT TOP (:limit) seq, occurred_at, actor_user_id, actor_name, client_ip, correlation_id, action, severity, reason, alert
                FROM aud.audit_event
                WHERE occurred_at >= :from AND ((module = 'operations' AND submodule = 'security') OR (module = 'identity' AND action = 'ACCESS_DENIED'))
                  AND (:alerts = 0 OR alert = 1)
                ORDER BY seq DESC
                """).param("limit", Math.min(Math.max(limit, 1), 500)).param("from", LocalDateTime.ofInstant(from, ZoneOffset.UTC))
                .param("alerts", alertsOnly ? 1 : 0)
                .query((rs, n) -> new Event(rs.getLong(1), rs.getTimestamp(2).toLocalDateTime().toInstant(ZoneOffset.UTC),
                        (Long) rs.getObject(3, Long.class), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8),
                        rs.getString(9), rs.getBoolean(10)))
                .list();
    }
}
