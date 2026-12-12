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

    /**
     * Puts a routing in force from today, proposed and approved by two fresh workflow officers: each step is
     * {@code {name, approverPermission, minAmount or null}}. Instances already started keep their version.
     */
    public void route(ApplicationContext ctx, String documentType, Object[]... steps) {
        var fx = new ph.gov.pcso.fas.identity.internal.IdentityFixtures(ctx);
        var admin = fx.user("Routing Admin");
        fx.activeGrant(admin, "WORKFLOW_ADMIN");
        var approver = fx.user("Routing Approver");
        fx.activeGrant(approver, "WORKFLOW_APPROVER");
        var specs = new java.util.ArrayList<DefinitionService.StepSpec>();
        for (int i = 0; i < steps.length; i++) {
            specs.add(new DefinitionService.StepSpec(i + 1, (String) steps[i][0], (String) steps[i][1],
                    steps[i][2] == null ? null : new java.math.BigDecimal(steps[i][2].toString()), null, null, null));
        }
        var definitions = ctx.getBean(DefinitionService.class);
        var v = Actors.as(admin, () -> definitions.propose(documentType, java.time.LocalDate.now(ph.gov.pcso.fas.shared.time.BusinessClock.BUSINESS_ZONE),
                "Test routing", specs));
        Actors.as(approver, () -> definitions.decide(v.id(), true, "ok"));
    }

    public String instanceStatus(String documentType, Object documentRef) {
        return tx.execute(s -> instances.findByDocumentTypeAndDocumentRefOrderByStartedAtDesc(documentType, documentRef.toString())
                .get(0).getStatus().name());
    }
}
