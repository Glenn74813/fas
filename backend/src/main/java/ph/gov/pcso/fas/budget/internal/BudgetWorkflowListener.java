package ph.gov.pcso.fas.budget.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for budget amendments and overrides; a refusal rolls the approval back. */
@Component
class BudgetWorkflowListener {

    private final BudgetService budget;
    private final BudgetControl control;
    private final BudgetProposalService proposals;

    BudgetWorkflowListener(BudgetService budget, BudgetControl control, BudgetProposalService proposals) {
        this.budget = budget;
        this.control = control;
        this.proposals = proposals;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case BudgetService.AMENDMENT_WORKFLOW -> budget.completeAmendment(e);
            case BudgetControl.OVERRIDE_WORKFLOW -> control.completeOverride(e);
            case BudgetProposalService.WORKFLOW -> proposals.complete(e);
            default -> {
                // not ours
            }
        }
    }
}
