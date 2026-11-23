package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Cost allocation rules and runs (TOR 1.15, 2.1.15). */
@RestController
@RequestMapping("/api/v1/accounting/cost-allocation")
class CostAllocationController {

    private final CostAllocationService allocation;

    CostAllocationController(CostAllocationService allocation) {
        this.allocation = allocation;
    }

    @GetMapping("/rules")
    public List<CostAllocationService.RuleView> rules() {
        return allocation.rules();
    }

    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public CostAllocationService.RuleView propose(@RequestBody CostAllocationService.RuleInput body) {
        return allocation.propose(body);
    }

    @GetMapping("/rules/{id}")
    public CostAllocationService.RuleView rule(@PathVariable UUID id) {
        return allocation.rule(id);
    }

    /** What a run would allocate, without saving it. */
    @PostMapping("/preview")
    public CostAllocationService.Preview preview(@RequestBody CostAllocationService.RunInput body) {
        return allocation.preview(body);
    }

    @GetMapping("/runs")
    public List<CostAllocationService.RunView> runs(@RequestParam(required = false) UUID rule) {
        return allocation.runs(rule);
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.CREATED)
    public CostAllocationService.RunView submit(@RequestBody CostAllocationService.RunInput body) {
        return allocation.submit(body);
    }

    @GetMapping("/runs/{id}")
    public CostAllocationService.RunView run(@PathVariable UUID id) {
        return allocation.run(id);
    }
}
