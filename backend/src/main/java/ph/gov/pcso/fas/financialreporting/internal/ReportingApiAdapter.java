package ph.gov.pcso.fas.financialreporting.internal;

import java.util.List;
import org.springframework.stereotype.Service;
import ph.gov.pcso.fas.financialreporting.ReportingApi;

/** {@link ReportingApi} over the ad hoc report builder and the role dashboards; they do the permission checks. */
@Service
class ReportingApiAdapter implements ReportingApi {

    private final AdHocReportService reports;
    private final DashboardService dashboard;

    ReportingApiAdapter(AdHocReportService reports, DashboardService dashboard) {
        this.reports = reports;
        this.dashboard = dashboard;
    }

    @Override
    public List<Dataset> reportDatasets() {
        return reports.datasets().stream()
                .map(d -> new Dataset(d.code(), d.name(), d.description(), d.periodField(),
                        d.fields().stream().map(f -> new Field(f.key(), f.label(), f.kind(), f.choices(), f.operators())).toList(), d.defaultFields()))
                .toList();
    }

    @Override
    public Table runReport(Query q) {
        var definition = new AdHocQuery.Definition(q.dataset(),
                q.columns() == null ? List.of() : q.columns().stream().map(c -> new AdHocQuery.Column(c.field(), c.aggregate(), c.bucket())).toList(),
                q.filters() == null ? List.of() : q.filters().stream().map(f -> new AdHocQuery.Filter(f.field(), f.op(), f.values())).toList(),
                q.sort() == null ? List.of() : q.sort().stream().map(s -> new AdHocQuery.Sort(s.column(), s.direction())).toList());
        var r = reports.run(new AdHocReportService.RunRequest(definition, q.from(), q.to()));
        return new Table(r.dataset(), r.datasetName(), r.from(), r.to(), r.columns().stream().map(h -> new Header(h.label(), h.kind())).toList(),
                r.rows(), r.totals(), r.truncated(), r.limit());
    }

    @Override
    public List<Figure> myDashboard() {
        return dashboard.mine().stream()
                .map(f -> new Figure(f.area(), f.label(), f.value(), f.kind(), f.note(), f.attention(), f.link())).toList();
    }
}
