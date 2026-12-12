package ph.gov.pcso.fas.accounting.internal;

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
import ph.gov.pcso.fas.shared.error.Errors;

/** Currencies, exchange rates, foreign-currency balances and their revaluation (TOR 1.14, 2.1.14, 10.1.13). */
@RestController
@RequestMapping("/api/v1/accounting/fx")
class FxController {

    private final ExchangeRateService rates;
    private final FxRevaluationService revaluation;

    FxController(ExchangeRateService rates, FxRevaluationService revaluation) {
        this.rates = rates;
        this.revaluation = revaluation;
    }

    @GetMapping("/currencies")
    public List<ExchangeRateService.Currency> currencies() {
        return rates.currencies();
    }

    @PostMapping("/currencies")
    @ResponseStatus(HttpStatus.CREATED)
    public ExchangeRateService.CurrencyChange addCurrency(@RequestBody ExchangeRateService.CurrencyInput body) {
        return rates.addCurrency(body);
    }

    /** Requests the activation; it takes effect once someone else approves (TOR 2.1.14). */
    @PostMapping("/currencies/{code}/activate")
    @ResponseStatus(HttpStatus.CREATED)
    public ExchangeRateService.CurrencyChange activate(@PathVariable String code,
            @RequestBody(required = false) ExchangeRateService.ChangeReason body) {
        return rates.setActive(code, true, body == null ? null : body.reason());
    }

    /** Requests the deactivation; it takes effect once someone else approves (TOR 2.1.14). */
    @PostMapping("/currencies/{code}/deactivate")
    @ResponseStatus(HttpStatus.CREATED)
    public ExchangeRateService.CurrencyChange deactivate(@PathVariable String code,
            @RequestBody(required = false) ExchangeRateService.ChangeReason body) {
        return rates.setActive(code, false, body == null ? null : body.reason());
    }

    @GetMapping("/currency-changes")
    public List<ExchangeRateService.CurrencyChange> currencyChanges() {
        return rates.currencyChanges();
    }

    /** The approved foreign-exchange settings in force on a date (sources, rate types, tolerance, auto-reversal). */
    @GetMapping("/settings")
    public ExchangeRateService.SettingsView settings(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return rates.settings(date);
    }

    @GetMapping("/rates")
    public List<ExchangeRateService.RateView> rates(@RequestParam(required = false) String currency,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return rates.rates(currency, from, to);
    }

    @PostMapping("/rates")
    @ResponseStatus(HttpStatus.CREATED)
    public ExchangeRateService.RateView propose(@RequestBody ExchangeRateService.RateInput body) {
        return rates.propose(body);
    }

    @GetMapping("/rates/{id}")
    public ExchangeRateService.RateView rate(@PathVariable UUID id) {
        return rates.rate(id);
    }

    /** The approved rate in effect on {@code date} (the latest dated on or before it). */
    @GetMapping("/rates/effective")
    public ExchangeRateService.Rate effective(@RequestParam String currency,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return rates.effectiveFor(currency, date).orElseThrow(() -> new Errors.NotFound("Approved " + currency + " rate on or before " + date));
    }

    @GetMapping("/balances")
    public FxRevaluationService.Balances balances(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) String fund) {
        return revaluation.balances(asOf, fund);
    }

    /** What a revaluation as of the date would post (nothing is saved). */
    @PostMapping("/revaluations/preview")
    public FxRevaluationService.Preview previewRevaluation(@RequestBody FxRevaluationService.RevaluationInput body) {
        return revaluation.preview(body);
    }

    /** Prepares the revaluation for someone else's approval; it posts on approval (TOR 2.1.14, 2.1.16). */
    @PostMapping("/revaluations")
    @ResponseStatus(HttpStatus.CREATED)
    public FxRevaluationService.Run revalue(@RequestBody FxRevaluationService.RevaluationInput body) {
        return revaluation.prepare(body);
    }

    @GetMapping("/revaluations/{id}")
    public FxRevaluationService.Run revaluation(@PathVariable UUID id) {
        return revaluation.run(id);
    }

    @GetMapping("/revaluations")
    public List<FxRevaluationService.Run> runs() {
        return revaluation.runs();
    }
}
