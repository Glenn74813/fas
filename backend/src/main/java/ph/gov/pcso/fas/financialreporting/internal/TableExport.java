package ph.gov.pcso.fas.financialreporting.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Export of what a screen shows (TOR 7.8; increment 82): every list and report on screen can be saved as an Excel
 * workbook (one sheet per table) or as CSV. Amounts and counts are written as numbers, dates as dates, and codes as
 * text, so leading zeros stay. The screen sends the rows it shows: nothing is read that the user could not already see.
 * Each export is recorded in the audit trail.
 */
@Service
class TableExport {

    static final int MAX_SHEETS = 30;
    static final int MAX_COLUMNS = 120;
    static final int MAX_ROWS = 100_000;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("MMMM d, yyyy h:mm a", Locale.ENGLISH);

    /** What a column holds: TEXT (codes and words), AMOUNT (pesos), NUMBER, PERCENT (a fraction, 0.125 for 12.5%) or DATE (yyyy-mm-dd). */
    record Column(String label, String kind) {
    }

    record Sheet(String name, List<Column> columns, List<List<Object>> rows) {
    }

    record Request(String title, String subtitle, String format, List<Sheet> sheets) {
    }

    record File(String fileName, String contentType, byte[] content) {
    }

    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    TableExport(CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional
    public File export(Request in) {
        currentUser.requireId();
        if (in == null || in.sheets() == null || in.sheets().isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_EXPORT", "There is no table on the screen to export");
        }
        if (in.sheets().size() > MAX_SHEETS) {
            throw new Errors.RuleViolation("TOO_MANY_TABLES", "Export at most " + MAX_SHEETS + " tables at a time");
        }
        var rows = 0;
        for (var s : in.sheets()) {
            if (s.columns() == null || s.columns().isEmpty() || s.columns().size() > MAX_COLUMNS) {
                throw new Errors.RuleViolation("EXPORT_COLUMNS", "A table to export has 1 to " + MAX_COLUMNS + " columns");
            }
            rows += s.rows() == null ? 0 : s.rows().size();
        }
        if (rows > MAX_ROWS) {
            throw new Errors.RuleViolation("EXPORT_TOO_LARGE", "Export at most " + String.format("%,d", MAX_ROWS) + " rows at a time; narrow the filters");
        }
        var title = in.title() == null || in.title().isBlank() ? "Export" : in.title().strip();
        var format = in.format() == null ? "xlsx" : in.format().trim().toLowerCase(Locale.ROOT);
        var base = slug(title) + "-" + clock.today();
        var heading = new ArrayList<String>();
        heading.add(title);
        if (in.subtitle() != null && !in.subtitle().isBlank()) {
            heading.add(in.subtitle().strip());
        }
        heading.add("Exported " + STAMP.format(clock.now().atZone(BusinessClock.BUSINESS_ZONE)) + " (Philippine time)");
        File file = switch (format) {
            case "csv" -> new File(base + ".csv", "text/csv", csv(heading, in.sheets()).getBytes(StandardCharsets.UTF_8));
            case "xlsx" -> new File(base + ".xlsx", XLSX, xlsx(heading, in.sheets()));
            default -> throw new Errors.RuleViolation("EXPORT_FORMAT", "Export as xlsx (Excel) or csv");
        };
        audit.record(AuditEntry.of("financialreporting", "export", "SCREEN_EXPORTED").object("Screen", title)
                .after(Map.of("format", format, "tables", in.sheets().size(), "rows", rows)).build());
        return file;
    }

    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    static String slug(String s) {
        var out = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
        return out.isEmpty() ? "export" : out.length() > 60 ? out.substring(0, 60) : out;
    }

    /** CSV (UTF-8 with a byte-order mark): the heading, then each table with its name, columns and rows. */
    static String csv(List<String> heading, List<Sheet> sheets) {
        var out = new StringBuilder("﻿");
        heading.forEach(h -> out.append(AdHocReportService.cell(h, true)).append("\r\n"));
        for (var s : sheets) {
            out.append("\r\n");
            if (sheets.size() > 1 && s.name() != null && !s.name().isBlank()) {
                out.append(AdHocReportService.cell(s.name(), true)).append("\r\n");
            }
            out.append(String.join(",", s.columns().stream().map(c -> AdHocReportService.cell(c.label() == null ? "" : c.label(), true)).toList())).append("\r\n");
            for (var row : s.rows() == null ? List.<List<Object>>of() : s.rows()) {
                var cells = new ArrayList<String>();
                for (int i = 0; i < s.columns().size(); i++) {
                    var v = i < row.size() ? row.get(i) : null;
                    cells.add(v == null ? "" : v instanceof Number n ? new BigDecimal(n.toString()).toPlainString() : AdHocReportService.cell(v.toString(), true));
                }
                out.append(String.join(",", cells)).append("\r\n");
            }
        }
        return out.toString();
    }

    /** An Excel workbook, one sheet per table, numbers as numbers and codes as text. */
    static byte[] xlsx(List<String> heading, List<Sheet> sheets) {
        try (Workbook wb = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var bold = wb.createFont();
            bold.setBold(true);
            var titleStyle = wb.createCellStyle();
            var big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 13);
            titleStyle.setFont(big);
            var head = wb.createCellStyle();
            head.setFont(bold);
            head.setWrapText(true);
            var fmt = wb.createDataFormat();
            var amount = wb.createCellStyle();
            amount.setDataFormat(fmt.getFormat("#,##0.00;(#,##0.00)"));
            var number = wb.createCellStyle();
            number.setDataFormat(fmt.getFormat("#,##0.####"));
            var percent = wb.createCellStyle();
            percent.setDataFormat(fmt.getFormat("0.00%"));
            var date = wb.createCellStyle();
            date.setDataFormat(fmt.getFormat("mm/dd/yyyy"));
            var text = wb.createCellStyle();
            text.setDataFormat(fmt.getFormat("@"));
            var used = new java.util.HashSet<String>();
            var n = 0;
            for (var s : sheets) {
                n++;
                var name = WorkbookUtil.createSafeSheetName(s.name() == null || s.name().isBlank() ? "Table " + n : s.name().strip());
                if (name.length() > 28) {
                    name = name.substring(0, 28);
                }
                var unique = name;
                for (int k = 2; !used.add(unique.toLowerCase(Locale.ROOT)); k++) {
                    unique = name + " " + k;
                }
                var sheet = wb.createSheet(unique);
                var r = 0;
                for (var h : heading) {
                    var c = sheet.createRow(r++).createCell(0);
                    c.setCellValue(h);
                    if (r == 1) {
                        c.setCellStyle(titleStyle);
                    }
                }
                r++;
                var header = sheet.createRow(r++);
                for (int i = 0; i < s.columns().size(); i++) {
                    var c = header.createCell(i);
                    c.setCellValue(s.columns().get(i).label() == null ? "" : s.columns().get(i).label());
                    c.setCellStyle(head);
                }
                sheet.createFreezePane(0, r);
                for (var row : s.rows() == null ? List.<List<Object>>of() : s.rows()) {
                    var x = sheet.createRow(r++);
                    for (int i = 0; i < s.columns().size(); i++) {
                        var v = i < row.size() ? row.get(i) : null;
                        if (v == null || (v instanceof String str && str.isEmpty())) {
                            continue;
                        }
                        var kind = s.columns().get(i).kind() == null ? "TEXT" : s.columns().get(i).kind().toUpperCase(Locale.ROOT);
                        var c = x.createCell(i);
                        write(c, v, kind, amount, number, percent, date, text);
                    }
                }
                for (int i = 0; i < Math.min(s.columns().size(), 40); i++) {
                    sheet.autoSizeColumn(i);
                    if (sheet.getColumnWidth(i) > 60 * 256) {
                        sheet.setColumnWidth(i, 60 * 256);
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(org.apache.poi.ss.usermodel.Cell c, Object v, String kind, CellStyle amount, CellStyle number, CellStyle percent,
            CellStyle date, CellStyle text) {
        if (v instanceof Number num) {
            c.setCellValue(num.doubleValue());
            c.setCellStyle(switch (kind) {
                case "PERCENT" -> percent;
                case "AMOUNT" -> amount;
                case "COUNT", "NUMBER" -> number;
                default -> num.toString().contains(".") ? amount : number;
            });
            return;
        }
        if (v instanceof LocalDate d) {
            c.setCellValue(d);
            c.setCellStyle(date);
            return;
        }
        var s = v.toString();
        if ("DATE".equals(kind) && s.matches("\\d{4}-\\d{2}-\\d{2}")) {
            c.setCellValue(LocalDate.parse(s));
            c.setCellStyle(date);
            return;
        }
        // text stays text: an account code such as 10101010 or a number with leading zeros is not turned into a number
        c.setCellValue(s);
        c.setCellStyle(text);
    }
}

@RestController
@RequestMapping("/api/v1/reports")
class TableExportController {

    private final TableExport export;

    TableExportController(TableExport export) {
        this.export = export;
    }

    /** The tables on a screen as an Excel workbook or CSV file (TOR 7.8). */
    @PostMapping("/export-table")
    public ResponseEntity<byte[]> export(@RequestBody TableExport.Request in) {
        var f = export.export(in);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.fileName()).build().toString())
                .contentType(MediaType.parseMediaType(f.contentType() + ("text/csv".equals(f.contentType()) ? ";charset=UTF-8" : "")))
                .body(f.content());
    }
}
