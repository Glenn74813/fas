package ph.gov.pcso.fas.workflow.internal;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Delegations of approval authority for the demo portal, and a look at a user's approval tasks (synthetic). */
public final class WorkflowDemoSupport {

    private final ApplicationContext ctx;

    public WorkflowDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** {@code delegator} delegates their authority (for one document type, or all when null) to {@code delegate}; its ID. */
    public UUID delegate(long delegator, UUID delegate, String documentType, LocalDate from, LocalDate to, String reason) {
        return Actors.as(delegator, () -> ctx.getBean(DelegationService.class).create(delegate, documentType, from, to, reason)).id();
    }

    public void revoke(long actor, UUID delegation, String reason) {
        Actors.as(actor, () -> ctx.getBean(DelegationService.class).revoke(delegation, reason));
    }

    /** The open tasks {@code user} may act on now, counted by document type. */
    public Map<String, Integer> tasksOf(long user) {
        var counts = new TreeMap<String, Integer>();
        Actors.as(user, () -> ctx.getBean(WorkflowEngine.class).myTasks()).forEach(t -> counts.merge(t.documentType(), 1, Integer::sum));
        return counts;
    }
}
