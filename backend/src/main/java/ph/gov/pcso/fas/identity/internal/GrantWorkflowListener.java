package ph.gov.pcso.fas.identity.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for role grants. Synchronous on purpose: a refusal rolls the approval back. */
@Component
class GrantWorkflowListener {

    private final GrantService grants;

    GrantWorkflowListener(GrantService grants) {
        this.grants = grants;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted event) {
        if (GrantService.WORKFLOW.equals(event.documentType())) {
            grants.complete(event);
        }
    }
}
