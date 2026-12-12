package ph.gov.pcso.fas.revenueallocation.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;

@RestController
@RequestMapping("/api/v1/revenue")
class RevController {

    private final GameService games;
    private final SalesService sales;
    private final ForfeitureService forfeitures;

    RevController(GameService games, SalesService sales, ForfeitureService forfeitures) {
        this.games = games;
        this.sales = sales;
        this.forfeitures = forfeitures;
    }

    @GetMapping("/forfeitures")
    public ForfeitureService.Report forfeitures(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return forfeitures.report(asOf);
    }

    @GetMapping("/games")
    public List<GameService.GameView> games() {
        return games.list();
    }

    record NewGame(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 200) String name, @Size(max = 60) String productLine) {
    }

    @PostMapping("/games")
    public GameService.GameView create(@Valid @RequestBody NewGame b) {
        return games.create(b.code(), b.name(), b.productLine());
    }

    record GameChange(@NotBlank @Size(max = 200) String name, @Size(max = 60) String productLine, Boolean active) {
    }

    @PutMapping("/games/{id}")
    public GameService.GameView update(@PathVariable UUID id, @Valid @RequestBody GameChange b) {
        return games.update(id, b.name(), b.productLine(), b.active());
    }

    @GetMapping("/allocation")
    public SalesService.AllocationReport allocation(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String level, @RequestParam(required = false) String salesType,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf,
            @RequestParam(required = false) String period) {
        return sales.allocation(from, to, level, salesType, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf), period);
    }

    @GetMapping("/advance-sales")
    public List<SalesService.AdvanceRow> advance(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return sales.advanceSales(from, to);
    }

    record Recognize(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate upTo) {
    }

    @PostMapping("/advance-sales/recognize")
    public SalesService.Recognition recognize(@RequestBody Recognize b) {
        return sales.recognizeAdvance(b.upTo());
    }
}
