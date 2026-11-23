package ph.gov.pcso.fas.inventory.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for IARs, RISs, costing changes, transfers, adjustments, returns and counts; a refusal rolls the approval back. */
@Component
class InvWorkflowListener {

    private final ReceivingService receiving;
    private final IssueService issues;
    private final MasterDataService master;
    private final StockMovementService movements;
    private final CountService counts;

    InvWorkflowListener(ReceivingService receiving, IssueService issues, MasterDataService master, StockMovementService movements, CountService counts) {
        this.receiving = receiving;
        this.issues = issues;
        this.master = master;
        this.movements = movements;
        this.counts = counts;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case ReceivingService.WORKFLOW -> receiving.complete(e);
            case IssueService.WORKFLOW -> issues.complete(e);
            case MasterDataService.COSTING_WORKFLOW -> master.completeCostingChange(e);
            case StockMovementService.TRANSFER_WORKFLOW, StockMovementService.ADJUSTMENT_WORKFLOW, StockMovementService.RETURN_WORKFLOW ->
                    movements.complete(e);
            case CountService.WORKFLOW -> counts.complete(e);
            default -> {
                // not ours
            }
        }
    }
}
