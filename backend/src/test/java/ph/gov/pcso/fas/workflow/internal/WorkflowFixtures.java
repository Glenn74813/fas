package ph.gov.pcso.fas.workflow.internal;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.support.Actors;

/** Test helper: acts on the open task of a document's running approval, as a given user. */
public final class WorkflowFixtures {

    private final WorkflowEngine engine;
    private final WorkflowInstanceRepository instances;
    private final ApprovalTaskRepository tasks;
    private final TransactionTemplate tx;

    public WorkflowFixtures(ApplicationContext ctx) {
        this.engine = ctx.getBean(WorkflowEngine.class);
        this.instances = ctx.getBean(WorkflowInstanceRepository.class);
        this.tasks = ctx.getBean(ApprovalTaskRepository.class);
        this.tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    }

    /** The open task of the running instance for this document. */
    public UUID openTask(String documentType, Object documentRef) {
        return tx.execute(s -> {
            var instance = instances.findByDocumentTypeAndDocumentRefOrderByStartedAtDesc(documentType, documentRef.toString())
                    .stream().filter(i -> i.getStatus() == WorkflowInstance.Status.IN_PROGRESS).findFirst()
                    .orElseThrow(() -> new IllegalStateException("No running approval for " + documentType + " " + documentRef));
            return tasks.findByInstanceIdAndStatus(instance.getId(), ApprovalTask.Status.OPEN).get(0).getPublicId();
        });
    }

    public void approve(String documentType, Object documentRef, long userId) {
        var task = openTask(documentType, documentRef);
        Actors.as(userId, () -> engine.act(task, WorkflowEngine.Action.APPROVE, "ok"));
    }

    public void reject(String documentType, Object documentRef, long userId, String reason) {
        var task = openTask(documentType, documentRef);
        Actors.as(userId, () -> engine.act(task, WorkflowEngine.Action.REJECT, reason));
    }

    public String instanceStatus(String documentType, Object documentRef) {
        return tx.execute(s -> instances.findByDocumentTypeAndDocumentRefOrderByStartedAtDesc(documentType, documentRef.toString())
                .get(0).getStatus().name());
    }
}
