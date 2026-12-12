package ph.gov.pcso.fas.inventory.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;

/** Inventory valuation, reconciliation and ad hoc reports (TOR 23.18, 23.22(5), 23.25). */
@RestController
@RequestMapping("/api/v1/inventory/analysis")
class InventoryAnalysisController {

    private final InventoryAnalysis analysis;
    private final InventoryAging aging;

    InventoryAnalysisController(InventoryAnalysis analysis, InventoryAging aging) {
        this.analysis = analysis;
        this.aging = aging;
    }

    /** Stock on hand by age (MP-11.2-11); {@code buckets} are the upper limits in days, e.g. 30,90,180,365. */
    @GetMapping("/aging")
    public InventoryAging.Report aging(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund, @RequestParam(required = false) String category,
            @RequestParam(required = false) List<Integer> buckets, @RequestParam(required = false) Integer nonMovingDays,
            @RequestParam(required = false) java.util.UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return aging.aging(asOf, fund, category, buckets, nonMovingDays, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/valuation")
    public InventoryAnalysis.Valuation valuation(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund, @RequestParam(required = false) String category,
            @RequestParam(required = false) java.util.UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return analysis.valuation(asOf, fund, category, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/reconciliation")
    public InventoryAnalysis.Reconciliation reconciliation(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund) {
        return analysis.reconcile(asOf, fund);
    }

    @GetMapping("/adhoc")
    public InventoryAnalysis.Adhoc adhoc(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) List<String> groupBy, @RequestParam(required = false) List<String> types) {
        return analysis.adhoc(from, to, fund, groupBy, types);
    }
}
