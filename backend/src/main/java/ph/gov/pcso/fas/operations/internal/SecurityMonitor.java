package ph.gov.pcso.fas.operations.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.security.SecurityEvents;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Login and suspicious-activity monitoring (MP-16.1-05; TOR 27.5.6, 27.6.6, 27.6.16). Each signal is audited (denials
 * already are, by the access guard) and counted per address (failed sign-ins) or per user (the rest) over a sliding
 * window. When a count reaches its threshold, the security administrators are alerted and the audit log gets a
 * {@code SECURITY_ALERT} flagged for review. An unauthorized unmask attempt and throttling alert at once.
 */
@Service
class SecurityMonitor implements SecurityEvents {

    static final String RECEIVE = "iam:security:alert";

    private final AuditTrail audit;
    private final AfterCommit afterCommit;
    private final Alerts alerts;
    private final BusinessClock clock;
    private final Duration window;
    private final Map<Kind, Integer> thresholds = new EnumMap<>(Kind.class);
    private final ConcurrentHashMap<String, ArrayDeque<Instant>> seen = new ConcurrentHashMap<>();

    SecurityMonitor(AuditTrail audit, AfterCommit afterCommit, Alerts alerts, BusinessClock clock,
            @Value("${fas.security.monitor.window:PT15M}") Duration window,
            @Value("${fas.security.monitor.sign-in-failures:5}") int signInFailures,
            @Value("${fas.security.monitor.denials:10}") int denials) {
        this.audit = audit;
        this.afterCommit = afterCommit;
        this.alerts = alerts;
        this.clock = clock;
        this.window = window;
        thresholds.put(Kind.SIGN_IN_FAILED, signInFailures);
        thresholds.put(Kind.ACCESS_DENIED, denials);
        thresholds.put(Kind.INACTIVE_USER, 1);
        thresholds.put(Kind.RATE_LIMITED, 1);
        thresholds.put(Kind.UNMASK_DENIED, 1);
    }

    @Override
    public void signal(Kind kind, String subject) {
        var ctx = RequestContext.current();
        var who = kind == Kind.SIGN_IN_FAILED || ctx.actorUserId() == null ? "address " + ctx.clientIp() : "user " + ctx.actorName() + " (#" + ctx.actorUserId() + ")";
        var key = kind + "|" + (kind == Kind.SIGN_IN_FAILED || ctx.actorUserId() == null ? "ip:" + ctx.clientIp() : "u:" + ctx.actorUserId());
        var now = clock.now();
        var count = new int[1];
        seen.compute(key, (k, q) -> {
            var times = q == null ? new ArrayDeque<Instant>() : q;
            while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(window))) {
                times.pollFirst();
            }
            times.addLast(now);
            count[0] = times.size();
            return times;
        });
        if (seen.size() > 50_000) {
            seen.values().removeIf(q -> q.isEmpty() || q.peekLast().isBefore(now.minus(window)));
        }
        var alert = count[0] >= thresholds.get(kind) && alerts.due("sec:" + key);
        var safeSubject = ErrorLog.cut(subject, 300);
        afterCommit.run("Security monitoring", () -> {
            if (kind != Kind.ACCESS_DENIED) {
                var e = AuditEntry.of("operations", "security", kind.name()).outcome(AuditEntry.Outcome.DENIED)
                        .severity(kind == Kind.UNMASK_DENIED ? AuditEntry.Severity.HIGH : AuditEntry.Severity.MEDIUM).reason(safeSubject);
                audit.record((kind == Kind.UNMASK_DENIED ? e.alert() : e).build());
            }
            if (alert) {
                var what = describe(kind, count[0]);
                audit.record(AuditEntry.of("operations", "security", "SECURITY_ALERT").outcome(AuditEntry.Outcome.DENIED)
                        .severity(AuditEntry.Severity.HIGH).reason(kind + ": " + what + " by " + who).after(Map.of("kind", kind.name(), "count", count[0],
                                "subject", safeSubject == null ? "" : safeSubject))
                        .alert().build());
                alerts.send(RECEIVE, "SECURITY", "Security alert: " + what, what + " by " + who + " (last: " + safeSubject + "). Review the audit log "
                        + "for correlation ID " + ctx.correlationId() + ".", "/operations?tab=security");
            }
        });
    }

    private String describe(Kind kind, int count) {
        var minutes = window.toMinutes();
        return switch (kind) {
            case SIGN_IN_FAILED -> count + " failed sign-ins in " + minutes + " minutes";
            case ACCESS_DENIED -> count + " denied actions in " + minutes + " minutes";
            case INACTIVE_USER -> "a disabled or unknown user presented a valid session";
            case RATE_LIMITED -> "requests throttled for exceeding the rate limit";
            case UNMASK_DENIED -> "an unauthorized attempt to reveal a masked value";
        };
    }

    void reset() {
        seen.clear();
    }
}
