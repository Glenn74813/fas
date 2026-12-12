package ph.gov.pcso.fas.financialreporting.internal;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Ad hoc reports: the records one may report on, running and exporting a report, and saved reports. */
@RestController
@RequestMapping("/api/v1/reports/adhoc")
class AdHocReportController {

    private final AdHocReportService reports;

    AdHocReportController(AdHocReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/datasets")
    public List<AdHocReportService.DatasetView> datasets() {
        return reports.datasets();
    }

    @PostMapping("/run")
    public AdHocReportService.Result run(@RequestBody AdHocReportService.RunRequest in) {
        return reports.run(in);
    }

    @PostMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<byte[]> export(@RequestBody AdHocReportService.RunRequest in) {
        var csv = reports.export(in);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(csv.fileName()).build().toString())
                .header("X-FAS-Truncated", String.valueOf(csv.truncated()))
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.content().getBytes(StandardCharsets.UTF_8));
    }

    /** The report as an Excel workbook: numbers as numbers, codes as text (TOR 7.8). */
    @PostMapping(value = "/export.xlsx", produces = TableExport.XLSX)
    public ResponseEntity<byte[]> exportXlsx(@RequestBody AdHocReportService.RunRequest in) {
        var f = reports.exportXlsx(in);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.fileName()).build().toString())
                .contentType(MediaType.parseMediaType(TableExport.XLSX)).body(f.content());
    }

    @GetMapping("/saved")
    public List<AdHocReportService.SavedView> saved() {
        return reports.saved();
    }

    @PostMapping("/saved")
    public AdHocReportService.SavedView create(@RequestBody AdHocReportService.SaveRequest in) {
        return reports.create(in);
    }

    @PutMapping("/saved/{id}")
    public AdHocReportService.SavedView update(@PathVariable UUID id, @RequestBody AdHocReportService.SaveRequest in) {
        return reports.update(id, in);
    }

    @PostMapping("/saved/{id}/archive")
    public ResponseEntity<Void> archive(@PathVariable UUID id) {
        reports.archive(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/saved/{id}/versions")
    public List<AdHocReportService.VersionView> versions(@PathVariable UUID id) {
        return reports.versions(id);
    }
}
