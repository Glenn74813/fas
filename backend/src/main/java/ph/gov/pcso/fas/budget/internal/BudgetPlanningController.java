package ph.gov.pcso.fas.budget.internal;

import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Budget preparation (TOR 21.1, 21.7) and the utilization reports (TOR 21.2, 21.5, 21.6). */
@RestController
@RequestMapping("/api/v1/budget")
class BudgetPlanningController {

    private final BudgetProposalService proposals;
    private final BudgetReports reports;

    BudgetPlanningController(BudgetProposalService proposals, BudgetReports reports) {
        this.proposals = proposals;
        this.reports = reports;
    }

    /** The accounts a proposal line may use: EXPENSE accounts for expenditure, INCOME accounts for revenue. */
    @GetMapping("/accounts")
    public List<BudgetProposalService.AccountOption> accounts(@RequestParam int year, @RequestParam(defaultValue = "EXPENSE") String kind) {
        return proposals.accounts(year, kind);
    }

    @GetMapping("/proposals")
    public List<BudgetProposalService.ProposalView> proposals(@RequestParam(required = false) Integer year) {
        return proposals.list(year);
    }

    @PostMapping("/proposals")
    @ResponseStatus(HttpStatus.CREATED)
    public BudgetProposalService.ProposalView create(@RequestBody BudgetProposalService.ProposalInput body) {
        return proposals.create(body);
    }

    @GetMapping("/proposals/{id}")
    public BudgetProposalService.ProposalView get(@PathVariable UUID id) {
        return proposals.get(id);
    }

    @PutMapping("/proposals/{id}")
    public BudgetProposalService.ProposalView update(@PathVariable UUID id, @RequestBody BudgetProposalService.ProposalInput body) {
        return proposals.update(id, body);
    }

    @PostMapping("/proposals/{id}/submit")
    public BudgetProposalService.ProposalView submit(@PathVariable UUID id) {
        return proposals.submit(id);
    }

    record Reason(@Size(max = 1000) String reason) {
    }

    @PostMapping("/proposals/{id}/cancel")
    public BudgetProposalService.ProposalView cancel(@PathVariable UUID id, @RequestBody Reason body) {
        return proposals.cancel(id, body.reason());
    }

    /** Monthly (from = to), cumulative (from = 1), registry (group by FUND,CLASS), monitoring per item (FUND,ACCOUNT), comparative and ad hoc. */
    @GetMapping("/reports/utilization")
    public BudgetReports.Utilization utilization(@RequestParam int year, @RequestParam(defaultValue = "1") int fromMonth, @RequestParam int toMonth,
            @RequestParam(required = false) String fund, @RequestParam(required = false) List<String> groupBy,
            @RequestParam(required = false) List<String> classes) {
        return reports.utilization(year, fromMonth, toMonth, fund, groupBy, classes);
    }

    @GetMapping("/reports/revenue")
    public BudgetReports.Revenue revenue(@RequestParam int year, @RequestParam(defaultValue = "1") int fromMonth, @RequestParam int toMonth,
            @RequestParam(required = false) String fund, @RequestParam(required = false) List<String> groupBy) {
        return reports.revenue(year, fromMonth, toMonth, fund, groupBy);
    }

    @GetMapping("/reports/multi-year")
    public BudgetReports.MultiYear multiYear(@RequestParam int year, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String account) {
        return reports.multiYear(year, fund, account);
    }
}
