package ph.gov.pcso.fas.suppliers.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

@Component
class SupplierWorkflowListener {

    private final SupplierService suppliers;

    SupplierWorkflowListener(SupplierService suppliers) {
        this.suppliers = suppliers;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (SupplierService.WORKFLOW.equals(e.documentType())) {
            suppliers.complete(e);
        }
    }
}
