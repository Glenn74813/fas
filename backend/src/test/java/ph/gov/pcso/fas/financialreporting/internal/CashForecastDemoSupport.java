package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Forecast scenarios and baselines (TOR 15.16) for the demo, through the real services and their two-person approval. */
public final class CashForecastDemoSupport {

    /** One assumption: fund, IN or OUT, what, basis, yearly amount, yearly change in percent, first and last year. */
    public record Line(String fund, String direction, String category, String basis, String annual, String growthPct, int fromYear, int toYear) {
    }

    private final CashForecastScenarios scenarios;
    private final MultiYearCashForecast forecast;

    public CashForecastDemoSupport(ApplicationContext ctx) {
        this.scenarios = ctx.getBean(CashForecastScenarios.class);
        this.forecast = ctx.getBean(MultiYearCashForecast.class);
    }

    /** Prepares and submits a scenario; approves it as {@code approver} unless that is null (it then waits for approval). */
    public UUID scenario(long preparer, Long approver, String name, String kind, String description, String receiptsPct, int receiptDelay, int paymentDelay,
            List<Line> lines) {
        return scenario(preparer, approver, name, kind, description, receiptsPct, receiptDelay, paymentDelay, lines, false, null);
    }

    /** As above, marked as a placeholder or not, and the forecast's default from {@code defaultFrom} (null: not a default). */
    public UUID scenario(long preparer, Long approver, String name, String kind, String description, String receiptsPct, int receiptDelay, int paymentDelay,
            List<Line> lines, boolean placeholder, java.time.LocalDate defaultFrom) {
        var input = new CashForecastScenarios.ScenarioInput(name, kind, description, new BigDecimal(receiptsPct), receiptDelay, paymentDelay,
                lines.stream().map(l -> new CashForecastScenarios.AssumptionInput(l.fund(), l.direction(), l.category(), l.basis(), new BigDecimal(l.annual()),
                        new BigDecimal(l.growthPct()), l.fromYear(), l.toYear())).toList(), placeholder, defaultFrom != null, defaultFrom);
        var id = Actors.as(preparer, () -> scenarios.create(input)).id();
        Actors.as(preparer, () -> scenarios.submit(id));
        if (approver != null) {
            Actors.as(approver, () -> scenarios.approve(id, "Consistent with the approved corporate operating budget (demo)"));
        }
        return id;
    }

    public UUID baseline(long user, String name, String fund, String granularity, int years, UUID scenarioId) {
        return Actors.as(user, () -> forecast.saveBaseline(name, fund, granularity, years, scenarioId)).id();
    }
}
