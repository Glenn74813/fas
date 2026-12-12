package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The audit entry of each funds refusal (TOR 15.13), never lost. The refusal is kept in {@code chk.funds_refusal} in a
 * transaction of its own; its audit entry is written in another one and the refusal marked {@code audited_at} in the
 * same transaction, so the entry is written exactly once. If the server stops before the entry is written, the sweep
 * (at startup and every few minutes, when scheduling is on) writes it from the kept refusal, marked as written late.
 */
@Component
class FundsRefusalAudit {

    static final String ACTION = "CHECK_REFUSED_INSUFFICIENT_FUNDS";
    private static final Logger LOG = LoggerFactory.getLogger(FundsRefusalAudit.class);
    /** Refusals younger than this are left to the attempt that made them (it writes the entry when its transaction ends). */
    static final Duration GRACE = Duration.ofMinutes(2);

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final BusinessClock clock;
    private final TransactionTemplate separate;

    FundsRefusalAudit(JdbcClient jdbc, AuditTrail audit, BusinessClock clock, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.separate = new TransactionTemplate(txm);
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Writes {@code entry} in a transaction of its own and marks refusal {@code refusalId} (null = the refusal could not
     * be kept: the entry alone). With {@code noWait} it fails at once if another transaction holds the audit chain
     * (the caller's own, which would otherwise deadlock). Returns false if the refusal was already audited.
     */
    boolean write(UUID refusalId, AuditEntry entry, boolean noWait, boolean late) {
        return Boolean.TRUE.equals(separate.execute(s -> {
            if (noWait) {
                // NOWAIT: fails at once (error 1222) if the attempt's own transaction holds the chain head
                jdbc.sql("SELECT last_seq FROM aud.audit_chain_head WITH (UPDLOCK, HOLDLOCK, NOWAIT) WHERE id = 1").query(Long.class).list();
            }
            if (refusalId != null && jdbc.sql("""
                    UPDATE chk.funds_refusal SET audited_at = :at, audit_late = :late WHERE public_id = :id AND audited_at IS NULL""")
                    .param("at", CheckControls.utc(clock.now())).param("late", late).param("id", refusalId).update() == 0) {
                return false;
            }
            audit.record(entry);
            return true;
        }));
    }

    /** The audit entry of a refusal. */
    static AuditEntry entry(String bankCode, String transactionRef, String message, UUID refusalId, java.util.Map<String, Object> extra) {
        var after = new LinkedHashMap<String, Object>();
        after.put("refusal", refusalId.toString());
        if (extra != null) {
            after.putAll(extra);
        }
        return AuditEntry.of(CheckService.MODULE, "checks", ACTION).object("BankAccount", bankCode).transactionRef(transactionRef)
                .severity(AuditEntry.Severity.HIGH).outcome(AuditEntry.Outcome.DENIED).reason(CheckControls.cut(message, 1000)).after(after).build();
    }

    private record Unaudited(UUID id, String bank, String dvNo, String documentRef, String message, LocalDateTime occurredAt, Long userId,
            String user, String stage) {
    }

    /**
     * Writes the audit entry of every refusal kept before {@code before} that has none. Returns how many were written.
     */
    int sweep(java.time.Instant before) {
        var rows = jdbc.sql("""
                SELECT TOP 500 r.public_id, b.code, dv.dv_no, r.document_ref, r.message, r.occurred_at, r.user_id, u.display_name, r.stage
                FROM chk.funds_refusal r
                JOIN cash.bank_account b ON b.id = r.bank_account_id
                LEFT JOIN ap.disbursement_voucher dv ON dv.id = r.dv_id
                LEFT JOIN iam.fas_user u ON u.id = r.user_id
                WHERE r.audited_at IS NULL AND r.occurred_at < :before
                ORDER BY r.occurred_at, r.id""").param("before", CheckControls.utc(before))
                .query((rs, n) -> new Unaudited(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDateTime.class), rs.getObject(7, Long.class), rs.getString(8), rs.getString(9)))
                .list();
        int written = 0;
        for (var r : rows) {
            var extra = new LinkedHashMap<String, Object>();
            extra.put("writtenLate", true);
            extra.put("refusedAt", r.occurredAt().toInstant(ZoneOffset.UTC).toString());
            extra.put("stage", r.stage());
            if (r.userId() != null) {
                extra.put("refusedUser", r.user() == null ? "user " + r.userId() : r.user());
            }
            var entry = entry(r.bank(), r.dvNo() != null ? r.dvNo() : r.documentRef(), r.message(), r.id(), extra);
            try {
                if (write(r.id(), entry, false, true)) {
                    written++;
                }
            } catch (RuntimeException e) {
                LOG.warn("Could not write the late audit entry of funds refusal {}: {}", r.id(), e.getMessage());
            }
        }
        if (written > 0) {
            LOG.warn("Wrote the missing audit entries of {} funds refusal(s)", written);
        }
        return written;
    }

    /** How many refusals still have no audit entry. */
    long unaudited() {
        return jdbc.sql("SELECT COUNT(*) FROM chk.funds_refusal WHERE audited_at IS NULL").query(Long.class).single();
    }

    List<UUID> unauditedIds() {
        return jdbc.sql("SELECT public_id FROM chk.funds_refusal WHERE audited_at IS NULL").query(UUID.class).list();
    }
}

/** Runs the refusal audit sweep at startup and every few minutes (TOR 15.13), when scheduling is on. */
@Component
class FundsRefusalAuditJob {

    private static final Logger LOG = LoggerFactory.getLogger(FundsRefusalAuditJob.class);

    private final FundsRefusalAudit refusals;
    private final BusinessClock clock;
    private final boolean enabled;

    FundsRefusalAuditJob(FundsRefusalAudit refusals, BusinessClock clock, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.refusals = refusals;
        this.clock = clock;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    void atStartup() {
        if (enabled) {
            run(clock.now());
        }
    }

    @Scheduled(fixedDelayString = "${fas.checks.refusal-audit-sweep-ms:300000}", initialDelayString = "${fas.checks.refusal-audit-sweep-ms:300000}")
    void scheduled() {
        if (enabled) {
            run(clock.now().minus(FundsRefusalAudit.GRACE));
        }
    }

    /** One sweep as the system job: at startup every refusal (no attempt is still running), later those past the grace period. */
    int run(java.time.Instant before) {
        RequestContext.set(RequestContext.system("funds-refusal-audit"));
        try {
            return refusals.sweep(before);
        } catch (RuntimeException e) {
            LOG.warn("The funds refusal audit sweep failed: {}", e.getMessage());
            return 0;
        } finally {
            RequestContext.clear();
        }
    }
}
