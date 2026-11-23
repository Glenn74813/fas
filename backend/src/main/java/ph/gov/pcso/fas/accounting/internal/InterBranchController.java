package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Inter-branch entries, the reciprocal reconciliation and the consolidated trial balance (TOR 1.6, 6.8, 6.9). */
@RestController
@RequestMapping("/api/v1/accounting/inter-branch")
class InterBranchController {

    private final InterBranchService interBranch;

    InterBranchController(InterBranchService interBranch) {
        this.interBranch = interBranch;
    }

    @PostMapping("/entries")
    @ResponseStatus(HttpStatus.CREATED)
    public InterBranchService.EntryView post(@RequestBody InterBranchService.EntryInput body) {
        return interBranch.post(body);
    }

    @GetMapping("/reconciliation")
    public InterBranchService.Reconciliation reconcile(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund) {
        return interBranch.reconcile(asOf, fund);
    }

    @GetMapping("/consolidated-trial-balance")
    public InterBranchService.Consolidated consolidate(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund) {
        return interBranch.consolidate(asOf, fund);
    }
}
