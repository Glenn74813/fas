package ph.gov.pcso.fas.operations.internal;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.audit.SecurityLog;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Viewing the error and transaction logs and the security events, and handling errors: an administrator acknowledges
 * an error (someone is on it) and resolves it with what was done (TOR 27.5.4). Handling is audited.
 */
@Service
class OperationsLogs {

    static final String READ = "ops:log:read";

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final AuditTrail audit;
    private final SecurityLog security;
    private final BusinessClock clock;

    OperationsLogs(JdbcClient jdbc, AccessGuard access, AuditTrail audit, SecurityLog security, BusinessClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.security = security;
        this.clock = clock;
    }

    record ErrorRow(UUID id, Instant occurredAt, String severity, String code, String type, String message, String source, String resource,
            String correlationId, Long userId, String userName, String clientIp, String actionTaken, String status, String handledByName,
            Instant handledAt, String resolution) {
    }

    record ErrorDetail(ErrorRow error, String stackTrace, String environment, String sessionRef) {
    }

    record TransactionRow(long id, String transactionId, Instant startedAt, Long userId, String userName, String clientIp, String method, String path,
            String operation, String affectedData, int httpStatus, String status, String errorCode, int durationMs, long requestBytes, long responseBytes) {
    }

    record Counts(long openErrors, long criticalOpen, long transactionsToday, long failedToday, long rejectedToday) {
    }

    private static final String ERROR_COLUMNS = """
            e.public_id, e.occurred_at, e.severity, e.error_code, e.error_type, e.message, e.source, e.affected_resource, e.correlation_id, e.user_id,
            e.user_name, e.client_ip, e.action_taken, e.status, u.display_name, e.handled_at, e.resolution""";

    @Transactional(readOnly = true)
    public List<ErrorRow> errors(Instant from, Instant to, String severity, String status, int page, int size) {
        access.require(READ);
        var where = new ArrayList<String>();
        var params = new java.util.HashMap<String, Object>();
        where.add("1 = 1");
        if (from != null) {
            where.add("e.occurred_at >= :from");
            params.put("from", utc(from));
        }
        if (to != null) {
            where.add("e.occurred_at < :to");
            params.put("to", utc(to));
        }
        if (severity != null && !severity.isBlank()) {
            where.add("e.severity = :sev");
            params.put("sev", severity.trim().toUpperCase(Locale.ROOT));
        }
        if (status != null && !status.isBlank()) {
            where.add("e.status = :status");
            params.put("status", status.trim().toUpperCase(Locale.ROOT));
        }
        params.put("offset", (long) Math.max(page, 0) * clamp(size));
        params.put("size", clamp(size));
        return jdbc.sql("SELECT " + ERROR_COLUMNS + " FROM ops.error_log e LEFT JOIN iam.fas_user u ON u.id = e.handled_by WHERE " + String.join(" AND ", where)
                + " ORDER BY e.id DESC OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY").params(params).query((rs, n) -> errorRow(rs)).list();
    }

    @Transactional(readOnly = true)
    public ErrorDetail error(UUID id) {
        access.require(READ);
        return jdbc.sql("SELECT " + ERROR_COLUMNS + ", e.stack_trace, e.environment, e.session_ref FROM ops.error_log e LEFT JOIN iam.fas_user u "
                + "ON u.id = e.handled_by WHERE e.public_id = :id").param("id", id)
                .query((rs, n) -> new ErrorDetail(errorRow(rs), rs.getString("stack_trace"), rs.getString("environment"), rs.getString("session_ref")))
                .optional().orElseThrow(() -> new Errors.NotFound("Error"));
    }

    @Transactional
    public ErrorDetail handle(UUID id, String action, String resolution) {
        access.require(ErrorLog.MANAGE);
        var current = error(id).error();
        var target = switch (action) {
            case "acknowledge" -> "ACKNOWLEDGED";
            case "resolve" -> "RESOLVED";
            default -> throw new Errors.RuleViolation("INVALID_ACTION", "Acknowledge or resolve");
        };
        if (current.status().equals("RESOLVED")) {
            throw new Errors.Conflict("ERROR_RESOLVED", "This error is already resolved");
        }
        if (target.equals("ACKNOWLEDGED") && current.status().equals("ACKNOWLEDGED")) {
            throw new Errors.Conflict("ERROR_ACKNOWLEDGED", "This error is already acknowledged");
        }
        if (target.equals("RESOLVED") && (resolution == null || resolution.isBlank())) {
            throw new Errors.RuleViolation("RESOLUTION_REQUIRED", "Say what was done to resolve the error");
        }
        jdbc.sql("""
                UPDATE ops.error_log SET status = :status, handled_by = :by, handled_at = :at, resolution = COALESCE(:res, resolution),
                    row_version = row_version + 1
                WHERE public_id = :id
                """).param("status", target).param("by", RequestContext.current().actorUserId()).param("at", utc(clock.now()))
                .param("res", resolution == null || resolution.isBlank() ? null : ErrorLog.cut(resolution.trim(), 1000)).param("id", id).update();
        audit.record(AuditEntry.of("operations", "errors", "ERROR_" + target).object("ErrorLog", id).reason(resolution)
                .before(Map.of("status", current.status())).after(Map.of("status", target)).build());
        return error(id);
    }

    @Transactional(readOnly = true)
    public List<TransactionRow> transactions(Instant from, Instant to, Long userId, String status, String transactionId, String path, int page, int size) {
        access.require(READ);
        var where = new ArrayList<String>();
        var params = new java.util.HashMap<String, Object>();
        where.add("1 = 1");
        if (from != null) {
            where.add("started_at >= :from");
            params.put("from", utc(from));
        }
        if (to != null) {
            where.add("started_at < :to");
            params.put("to", utc(to));
        }
        if (userId != null) {
            where.add("user_id = :uid");
            params.put("uid", userId);
        }
        if (status != null && !status.isBlank()) {
            where.add("status = :status");
            params.put("status", status.trim().toUpperCase(Locale.ROOT));
        }
        if (transactionId != null && !transactionId.isBlank()) {
            where.add("transaction_id = :tx");
            params.put("tx", transactionId.trim());
        }
        if (path != null && !path.isBlank()) {
            where.add("path LIKE :path ESCAPE '\\'");
            params.put("path", "%" + path.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        params.put("offset", (long) Math.max(page, 0) * clamp(size));
        params.put("size", clamp(size));
        return jdbc.sql("""
                SELECT id, transaction_id, started_at, user_id, user_name, client_ip, method, path, operation, affected_data, http_status, status,
                    error_code, duration_ms, request_bytes, response_bytes
                FROM ops.transaction_log WHERE %s ORDER BY id DESC OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY
                """.formatted(String.join(" AND ", where))).params(params)
                .query((rs, n) -> new TransactionRow(rs.getLong(1), rs.getString(2), instant(rs.getTimestamp(3)), (Long) rs.getObject(4, Long.class),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getInt(11), rs.getString(12),
                        rs.getString(13), rs.getInt(14), rs.getLong(15), rs.getLong(16)))
                .list();
    }

    @Transactional(readOnly = true)
    public Counts counts() {
        access.require(READ);
        var dayStart = utc(clock.today().atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant());
        return jdbc.sql("""
                SELECT (SELECT COUNT(*) FROM ops.error_log WHERE status <> 'RESOLVED'),
                       (SELECT COUNT(*) FROM ops.error_log WHERE status <> 'RESOLVED' AND severity = 'CRITICAL'),
                       (SELECT COUNT(*) FROM ops.transaction_log WHERE started_at >= :d),
                       (SELECT COUNT(*) FROM ops.transaction_log WHERE started_at >= :d AND status = 'FAILED'),
                       (SELECT COUNT(*) FROM ops.transaction_log WHERE started_at >= :d AND status = 'REJECTED')
                """).param("d", dayStart).query((rs, n) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5))).single();
    }

    /** Security events of the last {@code days} days, for security administrators and auditors. */
    @Transactional(readOnly = true)
    public List<SecurityLog.Event> securityEvents(int days, boolean alertsOnly) {
        if (!access.can(SecurityMonitor.RECEIVE, AccessGuard.Scope.ANY)) {
            access.require(READ);
        }
        if (days < 1 || days > 90) {
            throw new Errors.RuleViolation("INVALID_DAYS", "Show 1 to 90 days");
        }
        return security.since(clock.now().minus(java.time.Duration.ofDays(days)), alertsOnly, 500);
    }

    private static ErrorRow errorRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ErrorRow(UUID.fromString(rs.getString(1)), instant(rs.getTimestamp(2)), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), (Long) rs.getObject(10, Long.class), rs.getString(11), rs.getString(12),
                rs.getString(13), rs.getString(14), rs.getString(15), instant(rs.getTimestamp(16)), rs.getString(17));
    }

    private static Instant instant(java.sql.Timestamp t) {
        return t == null ? null : t.toLocalDateTime().toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static int clamp(int size) {
        return Math.min(Math.max(size, 1), 200);
    }
}
