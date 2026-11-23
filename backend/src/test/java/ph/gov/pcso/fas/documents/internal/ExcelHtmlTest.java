package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The printed copy of a form drawn from its Excel layout: the sample layouts all draw, keep the form's wording, and fill
 * without a placeholder left. Each is written to {@code target/excel-html} for a look in a browser.
 */
class ExcelHtmlTest {

    private static final Path LAYOUTS = Path.of("..").toAbsolutePath().normalize().resolve("docs/samples/coa-excel");
    private static final Path COA = Path.of("..").toAbsolutePath().normalize().resolve("docs/phase0/tools/coa-forms");
    private static final Path OUT = Path.of("target", "excel-html");

    @Test
    void everySampleLayoutPrintsAsAPage() throws Exception {
        Files.createDirectories(OUT);
        try (var files = Files.list(LAYOUTS)) {
            for (var f : files.filter(p -> p.toString().endsWith(".xlsx")).sorted().toList()) {
                var html = ExcelHtml.render(ExcelTemplateRenderer.render(Files.readAllBytes(f), Map.of()));
                assertThat(html).as(f.toString()).contains("<table").doesNotContain("{{");
                Files.writeString(OUT.resolve(f.getFileName().toString().replace(".xlsx", ".html")), page(html));
            }
        }
        // COA's own workbooks (GAM Vol. II), as COA issues them
        try (var files = Files.list(COA)) {
            for (var f : files.filter(p -> p.toString().endsWith(".xlsx")).sorted().toList()) {
                var html = ExcelHtml.render(Files.readAllBytes(f));
                assertThat(html).as(f.toString()).contains("<table");
                Files.writeString(OUT.resolve("coa-" + f.getFileName().toString().replace(".xlsx", ".html").replace(' ', '_')), page(html));
            }
        }
    }

    @Test
    void cellsKeepTheirMergesAndTheirText() throws Exception {
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(); var out = new java.io.ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Form");
            var style = wb.createCellStyle();
            style.setBorderBottom(org.apache.poi.ss.usermodel.BorderStyle.THIN);
            style.setAlignment(org.apache.poi.ss.usermodel.HorizontalAlignment.CENTER);
            var font = wb.createFont();
            font.setBold(true);
            style.setFont(font);
            var title = sheet.createRow(0).createCell(0);
            title.setCellValue("DISBURSEMENT VOUCHER");
            title.setCellStyle(style);
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(0, 0, 0, 3));
            sheet.createRow(1).createCell(0).setCellValue("Payee: {{payee}} & Co.");
            sheet.getRow(1).createCell(3).setCellValue("{{rows.amount}}");
            wb.write(out);
            var html = ExcelHtml.render(ExcelTemplateRenderer.render(out.toByteArray(), Map.of("payee", "<Juan>", "rows",
                    List.of(Map.of("amount", "1,200.00"), Map.of("amount", "300.00")))));
            assertThat(html).contains("colspan=\"4\"").contains("DISBURSEMENT VOUCHER").contains("Payee: &lt;Juan&gt; &amp; Co.")
                    .contains("1,200.00").contains("300.00").contains("font-weight:bold")
                    // the border is under the first cell of the merged title only, as Excel draws it
                    .contains("class=\"xl-line\"").contains("border-top:0.75pt solid #000");
        }
    }

    private static String page(String html) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><style>body{margin:12px;background:#fff}</style></head><body>" + html + "</body></html>";
    }
}
