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
    public ExchangeRateService.Currency addCurrency(@RequestBody ExchangeRateService.CurrencyInput body) {
        return rates.addCurrency(body);
    }

    @PostMapping("/currencies/{code}/activate")
    public ExchangeRateService.Currency activate(@PathVariable String code) {
        return rates.setActive(code, true);
    }

    @PostMapping("/currencies/{code}/deactivate")
    public ExchangeRateService.Currency deactivate(@PathVariable String code) {
        return rates.setActive(code, false);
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

    @PostMapping("/revaluations")
    @ResponseStatus(HttpStatus.CREATED)
    public FxRevaluationService.Revaluation revalue(@RequestBody FxRevaluationService.RevaluationInput body) {
        return revaluation.revalue(body);
    }

    @GetMapping("/revaluations")
    public List<FxRevaluationService.Run> runs() {
        return revaluation.runs();
    }
}
