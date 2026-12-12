package ph.gov.pcso.fas.accounting.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Applies workflow outcomes for allocation statistics, their figures and the reversal of allocation runs (rules and runs
 * are handled by {@link AccountingWorkflowListener}). Synchronous: a refusal rolls the approval back.
 */
@Component
class CostAllocationWorkflowListener {

    private final AllocationStatistics statistics;
    private final CostAllocationService allocation;

    CostAllocationWorkflowListener(AllocationStatistics statistics, CostAllocationService allocation) {
        this.statistics = statistics;
        this.allocation = allocation;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted event) {
        switch (event.documentType()) {
            case AllocationStatistics.STAT_WORKFLOW -> statistics.completeStatistic(event);
            case AllocationStatistics.FIGURES_WORKFLOW -> statistics.completeFigures(event);
            case CostAllocationService.REVERSE_WORKFLOW -> allocation.completeReversal(event);
            default -> {
                // not ours
            }
        }
    }
}
