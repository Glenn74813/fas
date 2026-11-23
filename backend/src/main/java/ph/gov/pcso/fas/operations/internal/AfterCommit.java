package ph.gov.pcso.fas.operations.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.shared.context.RequestContext;

/**
 * Runs log writes and alerts in their own transaction, after the caller's transaction (if any) completes, so they
 * survive its rollback and never wait on locks it holds (e.g. the audit chain head). Failures are only logged.
 */
@Component
class AfterCommit {

    private static final Logger log = LoggerFactory.getLogger(AfterCommit.class);

    private final TransactionTemplate independent;

    AfterCommit(PlatformTransactionManager txManager) {
        this.independent = new TransactionTemplate(txManager);
        this.independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    void run(String what, Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            execute(what, work);
            return;
        }
        var ctx = RequestContext.current();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                var previous = RequestContext.current();
                RequestContext.set(ctx);
                try {
                    execute(what, work);
                } finally {
                    RequestContext.set(previous);
                }
            }
        });
    }

    private void execute(String what, Runnable work) {
        try {
            independent.executeWithoutResult(s -> work.run());
        } catch (RuntimeException e) {
            log.error("{} failed", what, e);
        }
    }
}
