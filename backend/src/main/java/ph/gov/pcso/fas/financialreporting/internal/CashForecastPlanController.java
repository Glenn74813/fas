package ph.gov.pcso.fas.financialreporting.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

/**
 * The multi-year cash-flow forecast (TOR 15.16): by month, quarter or year, one to five years ahead, with approved
 * scenarios of assumptions, baselines and actual versus forecast.
 */
@RestController
@RequestMapping("/api/v1/reports/cash-forecast")
class CashForecastPlanController {

    private final MultiYearCashForecast forecast;
    private final CashForecastScenarios scenarios;

    CashForecastPlanController(MultiYearCashForecast forecast, CashForecastScenarios scenarios) {
        this.forecast = forecast;
        this.scenarios = scenarios;
    }

    @GetMapping("/multi-year")
    public MultiYearCashForecast.Forecast multiYear(@RequestParam(required = false) String fund, @RequestParam(defaultValue = "MONTH") String granularity,
            @RequestParam(defaultValue = "2") int years, @RequestParam(required = false) UUID scenarioId,
            @RequestParam(defaultValue = "false") boolean useDefault) {
        return forecast.forecast(fund, granularity, years, scenarioId, useDefault);
    }

    /** The approved default scenario in force today (204 when none is approved). */
    @GetMapping("/scenarios/default")
    public org.springframework.http.ResponseEntity<CashForecastScenarios.Scenario> defaultScenario() {
        return scenarios.defaultInForce()
                .map(org.springframework.http.ResponseEntity::ok).orElseGet(() -> org.springframework.http.ResponseEntity.noContent().build());
    }

    @GetMapping("/scenarios")
    public List<CashForecastScenarios.Scenario> scenarios() {
        return scenarios.list();
    }

    @PostMapping("/scenarios")
    @ResponseStatus(HttpStatus.CREATED)
    public CashForecastScenarios.Scenario create(@Valid @RequestBody CashForecastScenarios.ScenarioInput body) {
        return scenarios.create(body);
    }

    @PutMapping("/scenarios/{id}")
    public CashForecastScenarios.Scenario update(@PathVariable UUID id, @Valid @RequestBody CashForecastScenarios.ScenarioInput body) {
        return scenarios.update(id, body);
    }

    @PostMapping("/scenarios/{id}/submit")
    public CashForecastScenarios.Scenario submit(@PathVariable UUID id) {
        return scenarios.submit(id);
    }

    record Decision(@Size(max = 1000) String reason) {
    }

    @PostMapping("/scenarios/{id}/approve")
    public CashForecastScenarios.Scenario approve(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        return scenarios.approve(id, body.reason());
    }

    @PostMapping("/scenarios/{id}/reject")
    public CashForecastScenarios.Scenario reject(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        return scenarios.reject(id, body.reason());
    }

    @PostMapping("/scenarios/{id}/retire")
    public CashForecastScenarios.Scenario retire(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        return scenarios.retire(id, body.reason());
    }

    @GetMapping("/baselines")
    public List<MultiYearCashForecast.Baseline> baselines() {
        return forecast.baselines();
    }

    record SaveBaseline(@NotBlank @Size(max = 120) String name, String fund, String granularity, Integer years, UUID scenarioId) {
    }

    @PostMapping("/baselines")
    @ResponseStatus(HttpStatus.CREATED)
    public MultiYearCashForecast.Baseline saveBaseline(@Valid @RequestBody SaveBaseline body) {
        return forecast.saveBaseline(body.name(), body.fund(), body.granularity(), body.years() == null ? 2 : body.years(), body.scenarioId());
    }

    @GetMapping("/baselines/{id}/variance")
    public MultiYearCashForecast.Variance variance(@PathVariable UUID id) {
        return forecast.variance(id);
    }
}
