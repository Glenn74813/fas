package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;

/**
 * Cash position and funds (TOR 15.1-15.4, 15.6): the cash balance report as of a date per bank account and fund, the
 * checks behind each of its figures, the cash requirement of vouchers due for payment, the statement of sources and
 * application of funds, and the consolidation of issued and released checks per fund. Each takes Report by
 * ({@code dimensionUnitId}, {@code dimensionAsOf}).
 */
@RestController
@RequestMapping("/api/v1/checks/cash-position")
class CashPositionController {

    private final CashBalanceReport balance;
    private final CashRequirementReport requirement;
    private final FundSourcesApplication sources;
    private final CheckFundConsolidation consolidation;

    CashPositionController(CashBalanceReport balance, CashRequirementReport requirement, FundSourcesApplication sources,
            CheckFundConsolidation consolidation) {
        this.balance = balance;
        this.requirement = requirement;
        this.sources = sources;
        this.consolidation = consolidation;
    }

    /** TOR 15.3, 15.6: per bank account and fund, beginning balance, checks issued, cancelled, voided, stale, ending balance. */
    @GetMapping("/balance")
    public CashBalanceReport.CashBalance balance(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) String groupBy,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return balance.balance(from, asOf, fund, bankAccountId, groupBy, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    /** The checks behind one figure of the cash balance report. */
    @GetMapping("/balance/checks")
    public CashBalanceReport.CheckList balanceChecks(@RequestParam String category,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID bankAccountId, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return balance.checks(category, from, asOf, fund, bankAccountId, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    /** TOR 15.1: approved vouchers due for payment per fund, in due buckets, against the fund's cash. */
    @GetMapping("/requirement")
    public CashRequirementReport.Requirement requirement(@RequestParam(required = false) String fund,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return requirement.requirement(fund, through, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    /** TOR 15.2: statement of sources and application of funds per fund. */
    @GetMapping("/sources-application")
    public FundSourcesApplication.Statement sourcesApplication(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return sources.statement(from, to, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    /** TOR 15.4: issued and released checks consolidated per fund and bank account, with every check. */
    @GetMapping("/consolidated-checks")
    public CheckFundConsolidation.Consolidation consolidated(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return consolidation.consolidate(from, to, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }
}
