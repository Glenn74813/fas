package ph.gov.pcso.fas.accounting.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Applies the approval of a currency change and of a revaluation run (TOR 2.1.14, 2.1.16). Synchronous: a refusal
 * (e.g. the balances changed since the run was prepared) rolls the approval back.
 */
@Component
class FxWorkflowListener {

    private final ExchangeRateService rates;
    private final FxRevaluationService revaluation;

    FxWorkflowListener(ExchangeRateService rates, FxRevaluationService revaluation) {
        this.rates = rates;
        this.revaluation = revaluation;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted event) {
        switch (event.documentType()) {
            case ExchangeRateService.CURRENCY_WORKFLOW -> rates.completeCurrency(event);
            case FxRevaluationService.WORKFLOW -> revaluation.complete(event);
            default -> {
            }
        }
    }
}
