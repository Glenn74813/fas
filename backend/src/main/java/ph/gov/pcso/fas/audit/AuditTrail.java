package ph.gov.pcso.fas.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.internal.AuditWriter;
import ph.gov.pcso.fas.shared.context.RequestContext;

/**
 * Records audit events. The published API of the audit module.
 */
@Service
public class AuditTrail {

    private static final Logger log = LoggerFactory.getLogger(AuditTrail.class);

    private final AuditWriter writer;
    private final TransactionTemplate independent;

    AuditTrail(AuditWriter writer, PlatformTransactionManager txManager) {
        this.writer = writer;
        this.independent = new TransactionTemplate(txManager);
        this.independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Records {@code entry} in the caller's transaction, so the business change and its audit record commit or roll
     * back together (F §7). Calling this outside a transaction is a programming error and fails.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditEntry entry) {
        writer.append(entry);
    }

    /**
     * Records {@code entry} so that it survives the caller's rollback. Use for denials and failures (e.g. a rejected
     * SoD-violating approval).
     *
     * <p>Inside a transaction the write is deferred until that transaction completes, then done in a new one. It
     * must not run while the caller's transaction is merely suspended: the caller may already hold the audit
     * chain lock, and a nested writer would wait on it forever.
     */
    public void recordIndependently(AuditEntry entry) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            independent.executeWithoutResult(s -> writer.append(entry));
            return;
        }
        var ctx = RequestContext.current();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                var previous = RequestContext.current();
                RequestContext.set(ctx);
                try {
                    independent.executeWithoutResult(s -> writer.append(entry));
                } catch (RuntimeException ex) {
                    // The business outcome is already final; losing a denial record must be visible to operators.
                    log.error("AUDIT WRITE FAILED for independent event {} {}", entry.module(), entry.action(), ex);
                } finally {
                    RequestContext.set(previous);
                }
            }
        });
    }
}
