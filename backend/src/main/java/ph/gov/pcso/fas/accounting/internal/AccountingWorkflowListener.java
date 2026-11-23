package ph.gov.pcso.fas.accounting.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** Applies workflow outcomes for accounting documents. Synchronous: a refusal (e.g. the period closed) rolls the approval back. */
@Component
class AccountingWorkflowListener {

    private final JournalService journals;
    private final ChartService chart;
    private final PeriodService periods;
    private final YearEndService yearEnd;
    private final PostingRuleService rules;
    private final ExchangeRateService rates;
    private final CostAllocationService allocation;

    AccountingWorkflowListener(JournalService journals, ChartService chart, PeriodService periods, YearEndService yearEnd,
            PostingRuleService rules, ExchangeRateService rates, CostAllocationService allocation) {
        this.rates = rates;
        this.allocation = allocation;
        this.journals = journals;
        this.chart = chart;
        this.periods = periods;
        this.yearEnd = yearEnd;
        this.rules = rules;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted event) {
        switch (event.documentType()) {
            case JournalService.WORKFLOW, JournalService.REVERSAL_WORKFLOW -> journals.complete(event);
            case ChartService.WORKFLOW -> chart.complete(event);
            case PeriodService.WORKFLOW -> periods.complete(event);
            case YearEndService.WORKFLOW -> yearEnd.complete(event);
            case PostingRuleService.WORKFLOW -> rules.complete(event);
            case ExchangeRateService.WORKFLOW -> rates.complete(event);
            case CostAllocationService.RULE_WORKFLOW -> allocation.completeRule(event);
            case CostAllocationService.RUN_WORKFLOW -> allocation.completeRun(event);
            default -> {
                // not ours
            }
        }
    }
}
