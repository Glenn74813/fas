package ph.gov.pcso.fas.procurement.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for purchase requests and orders; a refusal (e.g. a hard budget limit) rolls the approval back. */
@Component
class ProcWorkflowListener {

    private final PurchaseRequestService requests;
    private final PurchaseOrderService orders;
    private final FrameworkService frameworks;

    ProcWorkflowListener(PurchaseRequestService requests, PurchaseOrderService orders, FrameworkService frameworks) {
        this.requests = requests;
        this.orders = orders;
        this.frameworks = frameworks;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case PurchaseRequestService.WORKFLOW -> requests.complete(e);
            case PurchaseOrderService.WORKFLOW -> orders.complete(e);
            case PurchaseOrderService.CANCEL_WORKFLOW -> orders.completeCancel(e);
            case FrameworkService.WORKFLOW -> frameworks.complete(e);
            default -> {
                // not ours
            }
        }
    }
}
