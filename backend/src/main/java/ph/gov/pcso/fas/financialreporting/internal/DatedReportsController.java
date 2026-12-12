package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;

/** Date-driven financial reports, the fund utilization reports and their spreadsheet copies (TOR 6.1-6.10). */
@RestController
@RequestMapping("/api/v1/reports/dated")
class DatedReportsController {

    private final DatedReports reports;

    DatedReportsController(DatedReports reports) {
        this.reports = reports;
    }

    private static DatedReports.Query query(LocalDate from, LocalDate to, String frequency, boolean total, List<LocalDate> compare, String fund,
            UUID orgUnitId, boolean subUnits, UUID dimensionUnitId, String dimensionAsOf, boolean eliminate) {
        return new DatedReports.Query(from, to, frequency, total, compare == null ? List.of() : compare, fund, orgUnitId, subUnits,
                new ReportingDimensions.By(dimensionUnitId, dimensionAsOf), eliminate);
    }

    @GetMapping("/statements")
    public List<DatedReports.DatedDefinition> definitions() {
        return reports.definitions();
    }

    @GetMapping("/statements/{code}")
    public DatedReports.DatedStatement statement(@PathVariable String code,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "NONE") String frequency, @RequestParam(defaultValue = "true") boolean total,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) List<LocalDate> compare,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID orgUnitId,
            @RequestParam(defaultValue = "false") boolean subUnits, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf, @RequestParam(defaultValue = "true") boolean eliminate) {
        return reports.statement(code, query(from, to, frequency, total, compare, fund, orgUnitId, subUnits, dimensionUnitId, dimensionAsOf, eliminate));
    }

    @GetMapping(value = "/statements/{code}.csv", produces = "text/csv")
    public ResponseEntity<byte[]> statementCsv(@PathVariable String code,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "NONE") String frequency, @RequestParam(defaultValue = "true") boolean total,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) List<LocalDate> compare,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID orgUnitId,
            @RequestParam(defaultValue = "false") boolean subUnits, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf, @RequestParam(defaultValue = "true") boolean eliminate) {
        var r = reports.statement(code, query(from, to, frequency, total, compare, fund, orgUnitId, subUnits, dimensionUnitId, dimensionAsOf, eliminate));
        return csv(code.toLowerCase(java.util.Locale.ROOT).replace('_', '-') + "-" + from + "-to-" + to + ".csv", statementCsv(r));
    }

    @GetMapping("/fund-utilization/{fund}")
    public DatedReports.DatedStatement fundUtilization(@PathVariable String fund,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "NONE") String frequency, @RequestParam(defaultValue = "true") boolean total,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) List<LocalDate> compare,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(defaultValue = "false") boolean subUnits,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return reports.fundUtilization(fund, query(from, to, frequency, total, compare, fund, orgUnitId, subUnits, dimensionUnitId, dimensionAsOf, true));
    }

    @GetMapping("/trial-balance")
    public DatedReports.DatedTrialBalance trialBalance(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "NONE") String frequency,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) List<LocalDate> compare,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID orgUnitId,
            @RequestParam(defaultValue = "false") boolean subUnits, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf, @RequestParam(defaultValue = "false") boolean eliminate,
            @RequestParam(defaultValue = "0") int level, @RequestParam(defaultValue = "NONE") String groupBy,
            @RequestParam(defaultValue = "false") boolean preClosing, @RequestParam(required = false) String segment) {
        return reports.trialBalance(query(from, to, frequency, false, compare, fund, orgUnitId, subUnits, dimensionUnitId, dimensionAsOf, eliminate),
                level, groupBy, preClosing, segment);
    }

    @GetMapping(value = "/trial-balance.csv", produces = "text/csv")
    public ResponseEntity<byte[]> trialBalanceCsv(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "NONE") String frequency,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) List<LocalDate> compare,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID orgUnitId,
            @RequestParam(defaultValue = "false") boolean subUnits, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf, @RequestParam(defaultValue = "false") boolean eliminate,
            @RequestParam(defaultValue = "0") int level, @RequestParam(defaultValue = "NONE") String groupBy,
            @RequestParam(defaultValue = "false") boolean preClosing, @RequestParam(required = false) String segment) {
        var r = reports.trialBalance(query(from, to, frequency, false, compare, fund, orgUnitId, subUnits, dimensionUnitId, dimensionAsOf, eliminate),
                level, groupBy, preClosing, segment);
        return csv((preClosing ? "pre-closing-" : "") + "trial-balance-" + from + "-to-" + to + ".csv", trialBalanceCsv(r));
    }

    private static ResponseEntity<byte[]> csv(String name, String body) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(body.getBytes(StandardCharsets.UTF_8));
    }

    private static String amount(BigDecimal v) {
        return v == null ? "" : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    static String statementCsv(DatedReports.DatedStatement r) {
        var out = new StringBuilder("﻿");
        out.append(AdHocReportService.cell(r.name(), true)).append("\r\n");
        out.append(AdHocReportService.cell(ReportColumns.rangeLabel(r.from(), r.to()) + " · " + r.fundName()
                + (r.coverage() == null || r.coverage().isBlank() ? "" : " · " + r.coverage()), true)).append("\r\n");
        var head = new ArrayList<String>();
        head.add(AdHocReportService.cell("Line", true));
        r.columns().forEach(c -> head.add(AdHocReportService.cell(c.label(), true)));
        r.variances().forEach(v -> {
            head.add(AdHocReportService.cell("Variance: " + v.label(), true));
            head.add(AdHocReportService.cell("Variance %", true));
        });
        var components = r.components() == null ? List.<String>of() : r.components();
        components.forEach(c -> head.add(AdHocReportService.cell(c + " (" + ReportColumns.rangeLabel(r.from(), r.to()) + ")", true)));
        out.append(String.join(",", head)).append("\r\n");
        for (int i = 0; i < r.lines().size(); i++) {
            var l = r.lines().get(i);
            var cells = new ArrayList<String>();
            cells.add(AdHocReportService.cell(l.label(), true));
            l.amounts().forEach(a -> cells.add(amount(a)));
            for (var v : r.variances()) {
                cells.add(amount(v.amounts().get(i)));
                cells.add(amount(v.percents().get(i)));
            }
            for (int c = 0; c < components.size(); c++) {
                cells.add(l.components() == null ? "" : amount(l.components().get(c)));
            }
            out.append(String.join(",", cells)).append("\r\n");
        }
        for (var e : r.eliminations()) {
            var cells = new ArrayList<String>();
            cells.add(AdHocReportService.cell("Elimination of reciprocal account " + e.accountCode() + " " + e.accountName(), true));
            e.amounts().forEach(a -> cells.add(amount(a)));
            out.append(String.join(",", cells)).append("\r\n");
        }
        if (r.legal() != null) {
            var g = r.legal();
            out.append(AdHocReportService.cell("Legal share " + g.legalShare().movePointRight(2).stripTrailingZeros().toPlainString() + "% of net receipts "
                    + amount(g.totalAllocation()) + " = " + amount(g.legalAmount()) + "; allocated " + amount(g.allocation()) + "; difference "
                    + amount(g.difference()) + " (" + g.basis() + ")", true)).append("\r\n");
        }
        return out.toString();
    }

    static String trialBalanceCsv(DatedReports.DatedTrialBalance r) {
        var out = new StringBuilder("﻿");
        var head = new ArrayList<String>(List.of("Group", "Account code", "Account", "Opening", "Debits", "Credits", "Closing debit", "Closing credit"));
        r.columns().forEach(c -> head.add("Balance " + c.label()));
        r.variances().forEach(v -> {
            head.add("Variance: " + v.label());
            head.add("Variance %");
        });
        out.append(String.join(",", head.stream().map(h -> AdHocReportService.cell(h, true)).toList())).append("\r\n");
        for (int i = 0; i < r.rows().size(); i++) {
            var row = r.rows().get(i);
            var cells = new ArrayList<String>();
            cells.add(AdHocReportService.cell(row.group() == null ? "" : row.group(), true));
            cells.add(AdHocReportService.cell(row.accountCode() == null ? "" : row.accountCode(), true));
            cells.add(AdHocReportService.cell(row.accountName() == null ? "" : row.accountName(), true));
            cells.add(amount(row.opening()));
            cells.add(amount(row.debit()));
            cells.add(amount(row.credit()));
            cells.add(row.closing().signum() > 0 ? amount(row.closing()) : "");
            cells.add(row.closing().signum() < 0 ? amount(row.closing().negate()) : "");
            row.columns().forEach(c -> cells.add(amount(c)));
            for (var v : r.variances()) {
                cells.add(amount(v.amounts().get(i)));
                cells.add(amount(v.percents().get(i)));
            }
            out.append(String.join(",", cells)).append("\r\n");
        }
        out.append(String.join(",", List.of(AdHocReportService.cell("Total", true), "", "", "", amount(r.periodDebit()), amount(r.periodCredit()),
                amount(r.totalDebit()), amount(r.totalCredit())))).append("\r\n");
        return out.toString();
    }
}
