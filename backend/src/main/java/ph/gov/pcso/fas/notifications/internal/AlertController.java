package ph.gov.pcso.fas.notifications.internal;

import jakarta.validation.constraints.NotBlank;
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

/** The signed-in user's scheduled alerts (TOR 22.2.4). */
@RestController
@RequestMapping("/api/v1/alerts")
class AlertController {

    private final AlertService alerts;

    AlertController(AlertService alerts) {
        this.alerts = alerts;
    }

    @GetMapping("/sources")
    public List<AlertService.SourceView> sources() {
        return alerts.sources();
    }

    @GetMapping("/sources/{code}/preview")
    public AlertService.Preview preview(@PathVariable String code, @RequestParam(required = false) Integer withinDays) {
        return alerts.preview(code, withinDays);
    }

    @GetMapping("/subscriptions")
    public List<AlertService.SubscriptionView> mine() {
        return alerts.mine();
    }

    @PostMapping("/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    public AlertService.SubscriptionView subscribe(@RequestBody AlertService.Input body) {
        return alerts.subscribe(body);
    }

    record Change(@NotBlank String sourceCode, Integer withinDays, @NotBlank String frequency, Integer weekday, Integer monthDay, boolean active) {
    }

    @PutMapping("/subscriptions/{id}")
    public AlertService.SubscriptionView update(@PathVariable UUID id, @RequestBody Change body) {
        return alerts.update(id, new AlertService.Input(body.sourceCode(), body.withinDays(), body.frequency(), body.weekday(), body.monthDay()), body.active());
    }
}
