package ph.gov.pcso.fas.integration.internal;

import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Delivers due outbox messages (C: the worker's outbox relay). Messages are claimed with a short transaction, so
 * several nodes can relay at once without sending a message twice, and sent outside any transaction, so a slow
 * partner never holds database locks. Each attempt is recorded. Transient failures wait exponentially longer, with
 * jitter, up to {@code max-attempts}; then the message is dead-lettered and the integration administrators are
 * alerted. A claim left behind by a crashed node is taken back after {@code stale-claim}.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 50;

    private final ErrorRecorder errors;
    private final JdbcClient jdbc;
    private final OutboxMessageRepository messages;
    private final IntegrationAttemptRepository attempts;
    private final Channels channels;
    private final NotificationApi notifications;
    private final UserDirectory users;
    private final AuditTrail audit;
    private final BusinessClock clock;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final int maxAttempts;
    private final Duration base;
    private final Duration cap;
    private final Duration staleClaim;

    OutboxRelay(JdbcClient jdbc, OutboxMessageRepository messages, IntegrationAttemptRepository attempts, Channels channels,
            NotificationApi notifications, UserDirectory users, AuditTrail audit, BusinessClock clock, PlatformTransactionManager txManager,
            ErrorRecorder errors, @Value("${fas.scheduling.enabled:true}") boolean enabled,
            @Value("${fas.integrations.outbox.max-attempts:10}") int maxAttempts,
            @Value("${fas.integrations.outbox.backoff-base:PT1M}") Duration base,
            @Value("${fas.integrations.outbox.backoff-max:PT6H}") Duration cap,
            @Value("${fas.integrations.outbox.stale-claim:PT10M}") Duration staleClaim) {
        this.errors = errors;
        this.jdbc = jdbc;
        this.messages = messages;
        this.attempts = attempts;
        this.channels = channels;
        this.notifications = notifications;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.enabled = enabled;
        this.maxAttempts = maxAttempts;
        this.base = base;
        this.cap = cap;
        this.staleClaim = staleClaim;
    }

    @Scheduled(fixedDelayString = "${fas.integrations.outbox.relay-interval:PT15S}")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("outbox-relay"));
        try {
            relay();
        } catch (RuntimeException e) {
            log.error("Outbox relay failed", e);
            errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "OUTBOX_RELAY_FAILED", e.getMessage(), "outbox-relay",
                    "intg.outbox_message", "Batch abandoned; claimed messages are released after the stale-claim period and retried", e));
        } finally {
            RequestContext.clear();
        }
    }

    /** Delivers one batch of due messages; returns how many were claimed. */
    int relay() {
        var now = clock.now();
        var utc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        jdbc.sql("UPDATE intg.outbox_message SET status = 'PENDING', claimed_at = NULL WHERE status = 'SENDING' AND claimed_at < :stale")
                .param("stale", utc.minus(staleClaim)).update();
        // oldest due first; READPAST lets another node skip rows this one is claiming
        List<Long> claimed = jdbc.sql("""
                WITH due AS (
                    SELECT TOP (:batch) * FROM intg.outbox_message WITH (UPDLOCK, READPAST, ROWLOCK)
                    WHERE status = 'PENDING' AND next_attempt_at <= :now
                    ORDER BY next_attempt_at, id)
                UPDATE due SET status = 'SENDING', claimed_at = :now
                OUTPUT inserted.id
                """).param("batch", BATCH).param("now", utc).query(Long.class).list();
        for (long id : claimed) {
            try {
                deliver(id);
            } catch (RuntimeException e) {
                log.warn("Outbox message {} not delivered: {}", id, e.getMessage());
            }
        }
        return claimed.size();
    }

    private void deliver(long id) {
        var m = messages.findById(id).orElseThrow();
        var now = clock.now();
        var open = channels.openUntil(m.getChannel(), now);
        if (open.isPresent()) {
            tx.executeWithoutResult(s -> messages.findById(id).orElseThrow()
                    .deferred(open.get(), "Channel " + m.getChannel() + " is resting after repeated failures", clock.now()));
            return;
        }
        var transport = channels.transport(m.getChannel());
        if (transport.isEmpty()) {
            var why = channels.problem(m.getChannel()).orElse("Channel unavailable");
            tx.executeWithoutResult(s -> {
                record(id, now, IntegrationAttempt.Outcome.SKIPPED, null, why);
                messages.findById(id).orElseThrow().held(why, clock.now());
            });
            return;
        }
        ChannelTransport.Result result;
        try {
            result = transport.get().send(m);
        } catch (RuntimeException e) {
            result = new ChannelTransport.Result(ChannelTransport.Outcome.RETRY, null, "Send failed: " + e.getMessage());
        }
        var r = result;
        tx.executeWithoutResult(s -> apply(id, now, r));
    }

    private void apply(long id, Instant started, ChannelTransport.Result r) {
        var m = messages.findById(id).orElseThrow();
        var now = clock.now();
        switch (r.outcome()) {
            case DELIVERED -> {
                record(id, started, IntegrationAttempt.Outcome.DELIVERED, r.httpStatus(), r.detail());
                m.delivered(now);
                channels.succeeded(m.getChannel());
            }
            case REJECTED -> {
                record(id, started, IntegrationAttempt.Outcome.REJECTED, r.httpStatus(), r.detail());
                m.failed(r.detail(), null, now);
                // the partner answered, so the channel itself is up
                channels.succeeded(m.getChannel());
                deadLettered(m, "rejected by the receiver: " + r.detail());
            }
            case RETRY -> {
                record(id, started, IntegrationAttempt.Outcome.RETRY, r.httpStatus(), r.detail());
                channels.failed(m.getChannel(), now);
                var tries = m.getAttempts() + 1;
                var next = tries >= maxAttempts ? null : now.plus(backoff(tries));
                m.failed(r.detail(), next, now);
                if (next == null) {
                    deadLettered(m, "gave up after " + tries + " attempts: " + r.detail());
                }
            }
        }
        if (m.getStatus() == OutboxMessage.Status.DELIVERED) {
            audit.record(AuditEntry.of(OutboxService.MODULE, "outbox", "OUTBOX_DELIVERED").object("OutboxMessage", m.getPublicId())
                    .transactionRef(OutboxService.ref(m.getSourceModule(), m.getSourceRef())).after(Map.of("attempts", m.getAttempts())).build());
        }
    }

    /** Exponential: base, 2×base, 4×base … capped, then spread by ±20% so retries from many messages do not align. */
    Duration backoff(int tries) {
        var factor = 1L << Math.min(tries - 1, 30);
        var millis = Math.min(cap.toMillis(), base.toMillis() * factor);
        var jitter = 0.8 + ThreadLocalRandom.current().nextDouble() * 0.4;
        return Duration.ofMillis((long) (millis * jitter));
    }

    private void record(long id, Instant started, IntegrationAttempt.Outcome outcome, Integer status, String detail) {
        var no = attempts.findByMessageIdOrderByAttemptNoAsc(id).size() + 1;
        attempts.save(new IntegrationAttempt(id, no, started, clock.now(), outcome, status,
                detail == null || detail.length() <= 2000 ? detail : detail.substring(0, 2000)));
    }

    private void deadLettered(OutboxMessage m, String why) {
        audit.record(AuditEntry.of(OutboxService.MODULE, "outbox", "OUTBOX_DEAD").object("OutboxMessage", m.getPublicId())
                .outcome(AuditEntry.Outcome.FAILED).severity(AuditEntry.Severity.MEDIUM).alert()
                .transactionRef(OutboxService.ref(m.getSourceModule(), m.getSourceRef()))
                .reason(m.getChannel() + " " + m.getMessageType() + " " + why).build());
        for (var u : users.holders(OutboxService.ADMIN, AccessGuard.Scope.ANY)) {
            notifications.notify(new NotificationApi.Notice(u.id(), "INTEGRATION", "Integration message failed: " + m.getMessageType() + " to " + m.getChannel(),
                    why.length() > 1000 ? why.substring(0, 1000) : why, "/integrations?message=" + m.getPublicId()));
        }
        log.error("Outbox message {} to {} dead-lettered: {}", m.getPublicId(), m.getChannel(), why);
        errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "OUTBOX_DEAD_LETTER", why, "outbox-relay",
                "Outbox message " + m.getPublicId() + " to " + m.getChannel(), "Dead-lettered; integration administrators alerted to release it", null));
    }
}
