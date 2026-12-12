package ph.gov.pcso.fas.accounting.internal;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Cost allocation rules, runs, statistics and the allocation report (TOR 1.15, 2.1.15). */
@RestController
@RequestMapping("/api/v1/accounting/cost-allocation")
class CostAllocationController {

    private final CostAllocationService allocation;
    private final AllocationStatistics statistics;

    CostAllocationController(CostAllocationService allocation, AllocationStatistics statistics) {
        this.allocation = allocation;
        this.statistics = statistics;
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

    /** Asks for the reversal of a posted run; on approval its journal is reversed and the period can be allocated again. */
    @PostMapping("/runs/{id}/reversal")
    public CostAllocationService.RunView reverse(@PathVariable UUID id, @RequestBody CostAllocationService.ReversalInput body) {
        return allocation.requestReversal(id, body);
    }

    /** Step-down allocation of a period: a preview of every step in sequence order. */
    @PostMapping("/step-down/preview")
    public List<CostAllocationService.StepResult> stepDownPreview(@RequestBody CostAllocationService.StepDownInput body) {
        return allocation.stepDown(body, false);
    }

    /** Step-down allocation of a period: each step submitted for approval. */
    @PostMapping("/step-down")
    @ResponseStatus(HttpStatus.CREATED)
    public List<CostAllocationService.StepResult> stepDown(@RequestBody CostAllocationService.StepDownInput body) {
        return allocation.stepDown(body, true);
    }

    /** The allocation report: by run, rule, target, basis, share and amount. */
    @GetMapping("/report")
    public CostAllocationService.Report report(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String rule) {
        return allocation.report(from, to, rule);
    }

    @GetMapping(value = "/report/export", produces = {"text/csv", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"})
    public ResponseEntity<byte[]> export(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String rule,
            @RequestParam(defaultValue = "csv") String format) {
        if ("xlsx".equalsIgnoreCase(format)) {
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"cost-allocation.xlsx\"").body(allocation.reportXlsx(from, to, rule));
        }
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"cost-allocation.csv\"")
                .body(allocation.reportCsv(from, to, rule).getBytes(StandardCharsets.UTF_8));
    }

    // --- statistics ---

    @GetMapping("/statistics")
    public List<AllocationStatistics.StatisticView> statistics() {
        return statistics.statistics();
    }

    @PostMapping("/statistics")
    @ResponseStatus(HttpStatus.CREATED)
    public AllocationStatistics.StatisticView proposeStatistic(@RequestBody AllocationStatistics.StatisticInput body) {
        return statistics.propose(body);
    }

    /** Each office's figure in force on {@code asOf} (today by default). */
    @GetMapping("/statistics/{id}/figures")
    public List<AllocationStatistics.FigureView> figures(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return statistics.figures(id, asOf);
    }

    /** A month's figures for approval by someone else. */
    @PostMapping("/statistics/{id}/figures")
    @ResponseStatus(HttpStatus.CREATED)
    public AllocationStatistics.BatchView submitFigures(@PathVariable UUID id, @RequestBody AllocationStatistics.FiguresInput body) {
        return statistics.submitFigures(id, body);
    }

    /** Sets of figures entered or uploaded, newest first (of one statistic when given). */
    @GetMapping("/statistic-figures")
    public List<AllocationStatistics.BatchView> batches(@RequestParam(required = false) UUID statistic) {
        return statistics.batches(statistic);
    }

    @GetMapping("/statistic-figures/{id}")
    public AllocationStatistics.BatchView batch(@PathVariable UUID id) {
        return statistics.batch(id);
    }
}
