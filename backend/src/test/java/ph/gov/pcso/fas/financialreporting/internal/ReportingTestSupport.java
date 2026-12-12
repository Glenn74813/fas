package ph.gov.pcso.fas.financialreporting.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** The accomplishment report and cash-flow forecast in plain terms, for other modules' tests. */
public final class ReportingTestSupport {

    private final AccomplishmentReport accomplishment;
    private final CashFlowForecast forecast;
    private final ApplicationContext ctx;

    public ReportingTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.accomplishment = ctx.getBean(AccomplishmentReport.class);
        this.forecast = ctx.getBean(CashFlowForecast.class);
    }

    /** Every line of the report as "area|item|count|amount". */
    public List<String> accomplishment(long user, LocalDate from, LocalDate to, String fund) {
        return Actors.as(user, () -> accomplishment.run(from, to, fund)).sections().stream().flatMap(s -> s.lines().stream()
                .map(l -> s.area() + "|" + l.item() + "|" + l.count() + "|" + (l.amount() == null ? "" : l.amount().toPlainString()))).toList();
    }

    /** The forecast items of a fund as "direction|source|reference|amount". */
    public List<String> forecastItems(long user, String fund) {
        return Actors.as(user, () -> forecast.forecast(fund, "WEEK", 8)).funds().stream().filter(f -> f.fundCode().equals(fund))
                .flatMap(f -> f.items().stream()).map(i -> i.direction() + "|" + i.source() + "|" + i.reference() + "|"
                        + i.amount().stripTrailingZeros().toPlainString()).toList();
    }

    /** The subsidiary ledger reconciliation as "code|agrees|records|ledger" per section. */
    public List<String> subledgerReconciliation(long user) {
        return subledgerReconciliation(user, null);
    }

    /** The same as of the end of a date (null: today). */
    public List<String> subledgerReconciliation(long user, LocalDate asOf) {
        return Actors.as(user, () -> ctx.getBean(SubledgerReconciliationService.class).reconcile(asOf)).sections().stream()
                .map(s -> s.code() + "|" + s.agrees() + "|" + s.records().toPlainString() + "|" + s.ledger().toPlainString()).toList();
    }

    /** Runs an ad hoc report of the given fields over a period; returns its rows. */
    public List<List<Object>> adHoc(long user, String dataset, List<String> fields, LocalDate from, LocalDate to) {
        var cols = fields.stream().map(f -> new AdHocQuery.Column(f, null, null)).toList();
        return Actors.as(user, () -> ctx.getBean(AdHocReportService.class).run(new AdHocReportService.RunRequest(new AdHocQuery.Definition(dataset, cols,
                List.of(), List.of()), from, to))).rows();
    }
}
