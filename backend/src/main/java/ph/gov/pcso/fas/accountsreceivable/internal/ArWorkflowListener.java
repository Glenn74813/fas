package ph.gov.pcso.fas.accountsreceivable.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for write-offs, transfers of allocated collections, fees, letter releases and liquidations; a refusal rolls the approval back. */
@Component
class ArWorkflowListener {

    private final WriteOffService writeOffs;
    private final AllocatedTransferService transfers;
    private final PenaltyService penalties;
    private final LetterService letters;
    private final EmployeeAdvanceService advances;

    private final WriteOffRequestService writeOffRequests;

    ArWorkflowListener(WriteOffService writeOffs, AllocatedTransferService transfers, PenaltyService penalties, LetterService letters,
            EmployeeAdvanceService advances, WriteOffRequestService writeOffRequests) {
        this.writeOffRequests = writeOffRequests;
        this.writeOffs = writeOffs;
        this.transfers = transfers;
        this.penalties = penalties;
        this.letters = letters;
        this.advances = advances;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case WriteOffService.WORKFLOW -> writeOffs.complete(e);
            case WriteOffRequestService.WORKFLOW -> writeOffRequests.complete(e);
            case WriteOffRequestService.RECOVERY_WORKFLOW -> writeOffRequests.completeRecovery(e);
            case AllocatedTransferService.WORKFLOW -> transfers.complete(e);
            case PenaltyService.WORKFLOW -> penalties.complete(e);
            case LetterService.WORKFLOW -> letters.complete(e);
            case EmployeeAdvanceService.WORKFLOW -> advances.completeLiquidation(e);
            default -> {
                // not ours
            }
        }
    }
}
