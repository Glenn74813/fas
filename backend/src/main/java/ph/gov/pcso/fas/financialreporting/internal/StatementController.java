package ph.gov.pcso.fas.financialreporting.internal;

import java.util.List;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

@RestController
@RequestMapping("/api/v1/reports/statements")
class StatementController {

    private final StatementService statements;

    StatementController(StatementService statements) {
        this.statements = statements;
    }

    @GetMapping
    public List<StatementService.StatementView> list() {
        return statements.list();
    }

    @PostMapping("/layouts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public StatementService.VersionView propose(@RequestBody StatementService.LayoutInput body) {
        return statements.propose(body);
    }

    @GetMapping("/{code}")
    public StatementService.Report run(@PathVariable String code, @RequestParam int year, @RequestParam int period,
            @RequestParam(required = false) String fund, @RequestParam(defaultValue = "0") int compareYears,
            @RequestParam(required = false) java.util.UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return statements.run(code, year, period, fund, compareYears, new ph.gov.pcso.fas.organization.ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }
}

@Component
class StatementWorkflowListener {

    private final StatementService statements;

    StatementWorkflowListener(StatementService statements) {
        this.statements = statements;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (StatementService.WORKFLOW.equals(e.documentType())) {
            statements.complete(e);
        }
    }
}
