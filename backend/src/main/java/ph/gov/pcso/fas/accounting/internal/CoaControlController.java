package ph.gov.pcso.fas.accounting.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Chart of accounts control (TOR 3.1-3.7): account segments and their value lists, account-segment rules, the ledger by
 * segment, deletion of unused accounts with approval, the change log, comparison of the chart between two dates,
 * scheduled changes and the chart export.
 */
@RestController
@RequestMapping("/api/v1/accounting")
class CoaControlController {

    private final CoaSegmentService segments;
    private final ChartService chart;

    CoaControlController(CoaSegmentService segments, ChartService chart) {
        this.segments = segments;
        this.chart = chart;
    }

    // --- segments (TOR 3.1, 3.6) ---

    @GetMapping("/coa/segments")
    public List<CoaSegmentService.SegmentView> segments() {
        return segments.segments();
    }

    @GetMapping("/coa/segments/{code}/values")
    public List<CoaSegmentService.ValueView> values(@PathVariable String code,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return segments.values(code, asOf);
    }

    @GetMapping("/coa/segment-rules")
    public List<CoaSegmentService.RuleView> rules() {
        return segments.rules();
    }

    @GetMapping("/coa/segment-changes")
    public List<CoaSegmentService.ChangeView> segmentChanges(@RequestParam(defaultValue = "false") boolean all) {
        return segments.changes(all);
    }

    record SegmentBody(@NotBlank @Size(max = 30) String code, @Size(max = 200) String name, @Size(max = 1000) String description,
            Integer seq, Integer minLength, Integer maxLength, Boolean required, LocalDate validFrom, LocalDate validTo,
            @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/coa/segments")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CoaSegmentService.ChangeView proposeSegment(@Valid @RequestBody SegmentBody b) {
        return segments.proposeSegment(new CoaSegmentService.SegmentInput(b.code(), b.name(), b.description(), b.seq(), b.minLength(),
                b.maxLength(), b.required(), b.validFrom(), b.validTo(), b.reason()));
    }

    record ValueBody(@NotBlank @Size(max = 30) String segmentCode, @NotBlank @Size(max = 30) String code, @Size(max = 200) String name,
            @Size(max = 1000) String description, @Size(max = 30) String parentCode, LocalDate validFrom, LocalDate validTo,
            @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/coa/segment-values")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CoaSegmentService.ChangeView proposeValue(@Valid @RequestBody ValueBody b) {
        return segments.proposeValue(new CoaSegmentService.ValueInput(b.segmentCode(), b.code(), b.name(), b.description(), b.parentCode(),
                b.validFrom(), b.validTo(), b.reason()));
    }

    record RuleBody(@NotBlank @Size(max = 50) String accountCode, @NotBlank @Size(max = 30) String segmentCode, @NotBlank String ruleType,
            String appliesTo, List<@Size(max = 30) String> values, LocalDate validFrom, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/coa/segment-rules")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CoaSegmentService.ChangeView proposeRule(@Valid @RequestBody RuleBody b) {
        return segments.proposeRule(new CoaSegmentService.RuleInput(b.accountCode(), b.segmentCode(), b.ruleType(), b.appliesTo(), b.values(),
                b.validFrom(), b.reason()));
    }

    record EndBody(LocalDate lastDay, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/coa/segment-rules/{id}/end")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CoaSegmentService.ChangeView endRule(@PathVariable UUID id, @Valid @RequestBody EndBody b) {
        return segments.endRule(id, b.lastDay(), b.reason());
    }

    @GetMapping("/coa/segments/{code}/report")
    public CoaSegmentService.SegmentReport report(@PathVariable String code,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String fundCode, @RequestParam(required = false) String namesAsOf) {
        return segments.report(code, from, to, fundCode, namesAsOf);
    }

    @GetMapping(value = "/coa/segments/{code}/report.csv", produces = "text/csv")
    public ResponseEntity<byte[]> reportCsv(@PathVariable String code,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String fundCode, @RequestParam(required = false) String namesAsOf) throws IOException {
        var r = segments.report(code, from, to, fundCode, namesAsOf);
        var out = new StringWriter();
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT.builder().setHeader(r.segmentName() + " value", "Value title", "Account", "Account title",
                "Debit", "Credit", "Net").get())) {
            for (var row : r.rows()) {
                csv.printRecord(cell(row.valueCode()), cell(row.valueName()), cell(row.accountCode()), cell(row.accountName()),
                        row.debit().toPlainString(), row.credit().toPlainString(), row.net().toPlainString());
            }
            csv.printRecord("", "Totals", "", "", r.totalDebit().toPlainString(), r.totalCredit().toPlainString(),
                    r.totalDebit().subtract(r.totalCredit()).toPlainString());
            csv.printRecord("", "Posted journals " + from + " to " + to + (r.fundCode() == null ? "" : ", fund " + r.fundCode())
                    + "; account titles as of " + ("CURRENT".equals(r.namesAsOf()) ? "today" : to), "", "", "", "", "");
        }
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"segment-" + r.segmentCode() + "-" + from + ".csv\"")
                .body(("﻿" + out).getBytes(StandardCharsets.UTF_8));
    }

    // --- deletion, change log, comparison (TOR 3.4, 3.5, 3.7) ---

    record DeletionBody(@NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/accounts/{code}/deletion")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ChartService.ChangeView requestDeletion(@PathVariable String code, @Valid @RequestBody DeletionBody b) {
        return chart.requestDelete(ChartService.normalizeCode(code), b.reason());
    }

    /** What stops the account from being deleted (empty: it may be deleted, with approval). */
    @GetMapping("/accounts/{code}/deletion-check")
    public Map<String, Object> deletionCheck(@PathVariable String code) {
        var blockers = chart.deletionBlockers(ChartService.normalizeCode(code));
        return Map.of("deletable", blockers.isEmpty(), "blockers", blockers);
    }

    @GetMapping("/accounts/{code}/change-log")
    public List<ChartService.ChangeLogEntry> changeLog(@PathVariable String code) {
        return chart.changeLog(ChartService.normalizeCode(code));
    }

    @GetMapping("/accounts-deleted")
    public List<ChartService.DeletedAccount> deleted() {
        return chart.deleted();
    }

    @GetMapping("/accounts-compare")
    public List<ChartService.ChartDifference> compare(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return chart.compare(from, to);
    }

    @GetMapping("/accounts-scheduled")
    public List<ChartService.ScheduledChange> scheduled() {
        return chart.scheduled();
    }

    /** The chart as of a date in Excel: codes are text cells (leading zeros kept), titles in full (TOR 3.2, 3.3). */
    @GetMapping(value = "/accounts-export.xlsx", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf)
            throws IOException {
        var nodes = chart.chart(asOf);
        try (var wb = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var text = wb.createCellStyle();
            text.setDataFormat(wb.createDataFormat().getFormat("@"));
            var wrap = wb.createCellStyle();
            wrap.setDataFormat(wb.createDataFormat().getFormat("@"));
            wrap.setWrapText(true);
            var sheet = wb.createSheet("Chart of accounts");
            String[] header = {"code", "type", "name", "parent_code", "postable", "control_account", "subledger_type", "active", "valid_from", "contra"};
            var h = sheet.createRow(0);
            for (int i = 0; i < header.length; i++) {
                h.createCell(i).setCellValue(header[i]);
                sheet.setDefaultColumnStyle(i, text);
            }
            sheet.setColumnWidth(2, 80 * 256);
            int r = 1;
            for (var n : nodes) {
                var row = sheet.createRow(r++);
                String[] cells = {n.code(), n.type(), n.name(), n.parentCode() == null ? "" : n.parentCode(), n.postable() ? "Y" : "N",
                        n.controlAccount() ? "Y" : "N", n.subledgerType() == null ? "" : n.subledgerType(), n.active() ? "Y" : "N",
                        n.validFrom().toString(), n.contra() ? "Y" : "N"};
                for (int i = 0; i < cells.length; i++) {
                    var c = row.createCell(i);
                    c.setCellValue(cell(cells[i]));
                    c.setCellStyle(i == 2 ? wrap : text);
                }
            }
            wb.write(bytes);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"chart-of-accounts-" + (asOf == null ? "today" : asOf) + ".xlsx\"")
                    .body(bytes.toByteArray());
        }
    }

    /** Spreadsheet formula injection guard (the same neutralization the import error report uses). */
    private static String cell(String v) {
        if (v == null) {
            return "";
        }
        return !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
    }
}
