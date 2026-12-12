package ph.gov.pcso.fas.financialreporting.internal;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Saved ad hoc reports for the demo portal, saved through the service as their owners would (synthetic definitions). */
public final class ReportingDemoSupport {

    private final ApplicationContext ctx;

    public ReportingDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Saves a report as {@code owner}. A column is "field", "field:AGGREGATE", "field::BUCKET" or ":COUNT"; a filter is
     * "field|OP|value1;value2"; a sort is "column index|ASC or DESC". Its ID.
     */
    public UUID save(long owner, String name, boolean shared, String dataset, List<String> columns, List<String> filters, List<String> sort) {
        var cols = columns.stream().map(c -> {
            var p = (c + "::").split(":", -1);
            return new AdHocQuery.Column(p[0].isEmpty() ? null : p[0], p[1].isEmpty() ? null : p[1], p[2].isEmpty() ? null : p[2]);
        }).toList();
        var fs = filters.stream().map(f -> f.split("\\|", -1)).map(p -> new AdHocQuery.Filter(p[0], p[1], Arrays.asList(p[2].split(";")))).toList();
        var ss = sort.stream().map(s -> s.split("\\|")).map(p -> new AdHocQuery.Sort(Integer.parseInt(p[0]), p[1])).toList();
        var service = ctx.getBean(AdHocReportService.class);
        return Actors.as(owner, () -> service.create(new AdHocReportService.SaveRequest(name, shared, new AdHocQuery.Definition(dataset, cols, fs, ss)))).id();
    }

    /** Puts a saved report on {@code owner}'s schedule and runs it once, as the job would (increment 81); the run's ID. */
    public UUID scheduleAndRun(long owner, UUID report, String frequency, String dateRange) {
        var schedules = ctx.getBean(AdHocSchedules.class);
        var s = Actors.as(owner, () -> schedules.schedule(new AdHocSchedules.ScheduleRequest(report, frequency, dateRange)));
        return Actors.as(owner, () -> schedules.runNow(s.id())).id();
    }
}
