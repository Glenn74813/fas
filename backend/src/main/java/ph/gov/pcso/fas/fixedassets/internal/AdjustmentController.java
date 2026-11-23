package ph.gov.pcso.fas.fixedassets.internal;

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

/** Capitalized improvements and reclassification of PPE (MP 10.3-04). */
@RestController
@RequestMapping("/api/v1/property/adjustments")
class AdjustmentController {

    private final AdjustmentService adjustments;

    AdjustmentController(AdjustmentService adjustments) {
        this.adjustments = adjustments;
    }

    @PostMapping("/improvements")
    @ResponseStatus(HttpStatus.CREATED)
    public AdjustmentService.AdjustmentView improve(@RequestBody AdjustmentService.ImprovementInput body) {
        return adjustments.improve(body);
    }

    @PostMapping("/reclassifications")
    @ResponseStatus(HttpStatus.CREATED)
    public AdjustmentService.AdjustmentView reclassify(@RequestBody AdjustmentService.ReclassificationInput body) {
        return adjustments.reclassify(body);
    }

    @PostMapping("/estimates")
    public AdjustmentService.AdjustmentView reviseEstimate(@RequestBody AdjustmentService.EstimateInput in) {
        return adjustments.reviseEstimate(in);
    }

    @GetMapping
    public List<AdjustmentService.AdjustmentView> list(@RequestParam(required = false) UUID assetId) {
        return adjustments.list(assetId);
    }

    @GetMapping("/{id}")
    public AdjustmentService.AdjustmentView get(@PathVariable UUID id) {
        return adjustments.get(id);
    }
}
