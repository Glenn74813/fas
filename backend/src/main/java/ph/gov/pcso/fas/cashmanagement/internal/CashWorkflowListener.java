package ph.gov.pcso.fas.cashmanagement.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for bank accounts and receipt cancellations; a refusal rolls the approval back. */
@Component
class CashWorkflowListener {

    private final BankAccountService banks;
    private final CollectionService collections;
    private final FundTransferService transfers;

    private final TransferLimits limits;
    private CollectionDesk desk;

    @org.springframework.beans.factory.annotation.Autowired
    void setDesk(CollectionDesk desk) {
        this.desk = desk;
    }

    CashWorkflowListener(BankAccountService banks, CollectionService collections, FundTransferService transfers, TransferLimits limits) {
        this.limits = limits;
        this.banks = banks;
        this.collections = collections;
        this.transfers = transfers;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case BankAccountService.WORKFLOW -> banks.complete(e);
            case CollectionService.CANCEL_WORKFLOW -> collections.completeCancel(e);
            case CollectionDesk.VARIANCE_WORKFLOW -> desk.completeVariance(e);
            case FundTransferService.WORKFLOW -> transfers.complete(e);
            case TransferLimits.WORKFLOW -> limits.complete(e);
            default -> {
                // not ours
            }
        }
    }
}
