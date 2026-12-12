package ph.gov.pcso.fas.notifications.internal;

import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Delivers queued e-mail and SMS notices, oldest due first. Each batch is claimed with one atomic UPDATE (PENDING → SENDING), so
 * several nodes never send the same notice; a claim left behind by a crashed node is released after
 * {@link #STALE_CLAIM}. Each send is committed separately so one failure does not hold back the others.
 */
@Component
class DispatchJob {

    private static final Logger log = LoggerFactory.getLogger(DispatchJob.class);
    static final Duration STALE_CLAIM = Duration.ofMinutes(10);
    static final int BATCH = 50;

    private final JdbcClient jdbc;
    private final NotificationRepository notifications;
    private final NotificationService service;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final ErrorRecorder errors;
    private final DeliveryAdmin delivery;

    DispatchJob(JdbcClient jdbc, NotificationRepository notifications, NotificationService service, BusinessClock clock,
            AuditTrail audit, PlatformTransactionManager txManager, ErrorRecorder errors, DeliveryAdmin delivery,
            @org.springframework.beans.factory.annotation.Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.delivery = delivery;
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.service = service;
        this.clock = clock;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.enabled = enabled;
        this.errors = errors;
    }

    @Scheduled(fixedDelayString = "${fas.notifications.dispatch-interval:PT30S}")
    void scheduled() {
        if (!enabled) {
            return; // other libraries may enable scheduling; this switch is ours
        }
        RequestContext.set(RequestContext.system("notification-dispatch"));
        try {
            dispatch();
        } catch (RuntimeException ex) {
            log.error("Notification dispatch failed", ex);
            errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "NOTIFICATION_DISPATCH_FAILED", ex.getMessage(), "notification-dispatch",
                    "notif.notification", "Batch abandoned; due notices are retried on the next run", ex));
        } finally {
            RequestContext.clear();
        }
    }

    /** Sends one batch; returns how many notices were attempted. */
    public int dispatch() {
        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        jdbc.sql("""
                UPDATE ntf.notification SET status = 'PENDING'
                WHERE status = 'SENDING' AND claimed_at < :stale
                """).param("stale", now.minus(STALE_CLAIM)).update();
        // Oldest due first (UPDATE TOP alone picks arbitrary rows, which can starve a message indefinitely).
        // READPAST lets parallel nodes skip rows another node is claiming instead of waiting on them.
        List<Long> claimed = jdbc.sql("""
                WITH due AS (
                    SELECT TOP (:batch) * FROM ntf.notification WITH (UPDLOCK, READPAST, ROWLOCK)
                    WHERE status = 'PENDING' AND channel IN ('EMAIL', 'SMS') AND next_attempt_at <= :now
                    ORDER BY next_attempt_at, id)
                UPDATE due SET status = 'SENDING', claimed_at = :now
                OUTPUT inserted.id
                """).param("batch", BATCH).param("now", now).query(Long.class).list();
        for (long id : claimed) {
            tx.executeWithoutResult(s -> deliver(id));
        }
        return claimed.size();
    }

    private void deliver(long id) {
        var n = notifications.findById(id).orElseThrow();
        var sender = service.sender(n.getChannel()).orElse(null);
        try {
            if (sender == null) {
                throw new IllegalStateException("No " + n.getChannel() + " channel is configured");
            }
            boolean sms = n.getChannel() == Notification.Channel.SMS;
            if (sms && !NoticeKinds.SMS_VERIFY.equals(n.getCategory()) && delivery.quotaExhausted(clock.now())) {
                n.cancel(null, "Not sent: this month's SMS quota is used up (TOR 8.2)", clock.now());
                return;
            }
            var messageId = sender.send(n.getAddress(), n.getSubject(), n.getBody(), n.getLink());
            n.sent(clock.now(), sender.provider(), messageId, sms ? delivery.costPerSegment().orElse(null) : null);
            if (sms && sender.simulated()) {
                delivery.simulatedReceipt(n, clock.now()); // the simulator's delivery receipt (increment 100)
            }
            if (sms) {
                try {
                    delivery.checkQuota(clock.now());
                    delivery.checkBudget(clock.now());
                } catch (RuntimeException ex) {
                    log.warn("SMS quota check failed; the message was sent", ex);
                }
            }
        } catch (Exception ex) {
            boolean gaveUp = n.failed(ex.getMessage(), clock.now());
            if (gaveUp) {
                audit.record(AuditEntry.of("notifications", "delivery", "NOTIFICATION_FAILED").object("Notification", n.getPublicId())
                        .outcome(AuditEntry.Outcome.FAILED).severity(AuditEntry.Severity.MEDIUM).alert()
                        .reason(n.getChannel() + " delivery failed after " + n.getAttempts() + " attempts: " + n.getLastError())
                        .build());
                log.error("Giving up {} notification {} after {} attempts: {}", n.getChannel(), n.getPublicId(),
                        n.getAttempts(), n.getLastError());
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "NOTIFICATION_UNDELIVERED", n.getLastError(),
                        "notification-dispatch", "Notification " + n.getPublicId() + " (" + n.getChannel() + ")",
                        "Gave up after " + n.getAttempts() + " attempts; the in-app notice remains", null));
            }
        }
    }
}
