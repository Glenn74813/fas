package ph.gov.pcso.fas.systemconfiguration.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for configuration changes. Synchronous: a refusal rolls the approval back. */
@Component
class ConfigWorkflowListener {

    private final ConfigService config;

    ConfigWorkflowListener(ConfigService config) {
        this.config = config;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted event) {
        if (ConfigService.WORKFLOW.equals(event.documentType())) {
            config.complete(event);
        }
    }
}
