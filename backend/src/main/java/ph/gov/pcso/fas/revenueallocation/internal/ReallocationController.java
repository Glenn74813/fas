package ph.gov.pcso.fas.revenueallocation.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Recalculation of posted revenue allocation through an approved request (MP 8.1-10). */
@RestController
@RequestMapping("/api/v1/revenue/reallocations")
class ReallocationController {

    private final ReallocationService reallocation;

    ReallocationController(ReallocationService reallocation) {
        this.reallocation = reallocation;
    }

    /** What a recalculation of the game's sales of the date would change, without saving it. */
    @PostMapping("/preview")
    public ReallocationService.Preview preview(@RequestParam String game, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return reallocation.preview(game, date);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ReallocationService.ReallocationView request(@RequestBody ReallocationService.RequestInput body) {
        return reallocation.request(body);
    }

    @GetMapping
    public List<ReallocationService.ReallocationView> list() {
        return reallocation.list();
    }

    @GetMapping("/{id}")
    public ReallocationService.ReallocationView get(@PathVariable UUID id) {
        return reallocation.get(id);
    }
}
