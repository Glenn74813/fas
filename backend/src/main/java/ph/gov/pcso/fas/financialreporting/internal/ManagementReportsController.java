package ph.gov.pcso.fas.financialreporting.internal;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The accomplishment report across modules and the cash-flow forecast. */
@RestController
@RequestMapping("/api/v1/reports")
class ManagementReportsController {

    private final AccomplishmentReport accomplishment;
    private final CashFlowForecast forecast;

    ManagementReportsController(AccomplishmentReport accomplishment, CashFlowForecast forecast) {
        this.accomplishment = accomplishment;
        this.forecast = forecast;
    }

    @GetMapping("/accomplishment")
    public AccomplishmentReport.Report accomplishment(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund) {
        return accomplishment.run(from, to, fund);
    }

    @GetMapping("/cash-forecast")
    public CashFlowForecast.Forecast forecast(@RequestParam(required = false) String fund, @RequestParam(defaultValue = "WEEK") String granularity,
            @RequestParam(defaultValue = "8") int periods) {
        return forecast.forecast(fund, granularity, periods);
    }
}
