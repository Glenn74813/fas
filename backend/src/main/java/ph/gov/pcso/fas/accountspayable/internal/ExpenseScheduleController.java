package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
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

/** Schedules of prepaid and accrued expenses (TOR 13.8(3)). */
@RestController
@RequestMapping("/api/v1/ap/expense-schedules")
class ExpenseScheduleController {

    private final ExpenseScheduleService schedules;

    ExpenseScheduleController(ExpenseScheduleService schedules) {
        this.schedules = schedules;
    }

    @GetMapping
    public ExpenseScheduleService.Report report(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund) {
        return schedules.report(asOf, fund);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseScheduleService.ScheduleView create(@RequestBody ExpenseScheduleService.ScheduleInput body) {
        return schedules.create(body);
    }

    @GetMapping("/{id}")
    public ExpenseScheduleService.ScheduleView get(@PathVariable UUID id) {
        return schedules.get(id);
    }

    record PostDue(LocalDate asOf) {
    }

    @PostMapping("/post-due")
    public ExpenseScheduleService.PostResult postDue(@RequestBody(required = false) PostDue body) {
        return schedules.postDue(body == null ? null : body.asOf());
    }

    record Settlement(UUID dvId, BigDecimal amount) {
    }

    @PostMapping("/{id}/settlements")
    public ExpenseScheduleService.ScheduleView settle(@PathVariable UUID id, @RequestBody Settlement body) {
        return schedules.settle(id, body.dvId(), body.amount());
    }
}
