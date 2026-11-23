package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/**
 * The sample Excel layouts in {@code docs/samples/coa-excel}: PCSO's own report workbooks ({@code docs/REPORT TEMPLATES}),
 * or COA's own form workbooks of GAM Vol. II ({@code docs/phase0/tools/coa-forms}, a spec source starting "coa:"), with
 * their sample data replaced by placeholders, as the specs in {@code docs/phase0/tools/excel-layouts} say (cell texts,
 * and per table the one row kept as the list's row and the sample rows removed; "sheet" keeps the form's own sheet of a
 * workbook holding several). Each layout's sample template ({@code docs/samples/coa-templates}) prints the filled layout
 * itself ({@code {{form}}}), so the printed copy is the form. Regenerate them with
 * {@code ./mvnw test -Dtest=ExcelLayoutsTest -Dfas.excel.write=true}; without it the test checks the samples match their
 * specs, and that each fills without leaving a placeholder.
 */
class ExcelLayoutsTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final Path SPECS = ROOT.resolve("docs/phase0/tools/excel-layouts");
    private static final Path SOURCES = ROOT.resolve("docs/REPORT TEMPLATES");
    private static final Path COA_FORMS = ROOT.resolve("docs/phase0/tools/coa-forms");
    private static final Path OUT = ROOT.resolve("docs/samples/coa-excel");
    private static final Path TEMPLATES = ROOT.resolve("docs/samples/coa-templates");

    /** The sample template of a report kept as a workbook: the form itself, filled, under the copy's label. */
    static final String FORM_TEMPLATE = """
            <!-- Sample template. The printed page is this report's Excel layout (its form, in docs/samples/coa-excel), filled with the
                 document's data, so it is an exact copy of the form. It is approved with the layout under Document templates. -->
            <div style="text-align:right;font:7pt Arial,sans-serif;margin:0 0 2pt">{{copyLabel}}</div>
            {{form}}
            """;

    @Test
    void samplesMatchTheirSpecs() throws Exception {
        var specs = specs();
        var write = Boolean.getBoolean("fas.excel.write");
        if (write) {
            Files.createDirectories(OUT);
        }
        for (var e : specs.entrySet()) {
            var built = build(e.getValue());
            var file = OUT.resolve(e.getKey() + ".xlsx");
            var template = TEMPLATES.resolve(e.getKey() + ".html");
            if (write) {
                Files.write(file, built);
                Files.writeString(template, FORM_TEMPLATE);
            }
            assertThat(Files.readString(template)).as(e.getKey() + " prints its form (regenerate with -Dfas.excel.write=true)").isEqualTo(FORM_TEMPLATE);
            assertThat(file).as(e.getKey() + " (regenerate with -Dfas.excel.write=true)").exists();
            assertThat(ExcelTemplateRenderer.fields(Files.readAllBytes(file))).as(e.getKey()).isEqualTo(ExcelTemplateRenderer.fields(built));
            var filled = ExcelTemplateRenderer.render(Files.readAllBytes(file), Map.of());
            assertThat(texts(filled)).as(e.getKey() + " leaves no placeholder").noneMatch(t -> t.contains("{{"));
        }
        assertThat(specs).hasSizeGreaterThanOrEqualTo(39);
    }

    private static Map<String, JsonNode> specs() throws Exception {
        var out = new TreeMap<String, JsonNode>();
        try (var files = Files.list(SPECS)) {
            for (var f : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                new ObjectMapper().readTree(f.toFile()).properties().forEach(e -> out.put(e.getKey(), e.getValue()));
            }
        }
        return out;
    }

    /** The workbook with the spec applied: cell texts first (original addresses), then each table reduced to its list row. */
    static byte[] build(JsonNode spec) throws Exception {
        var source = spec.get("source").asText();
        var coa = source.startsWith("coa:");
        var path = coa ? COA_FORMS.resolve(source.substring(4)) : SOURCES.resolve(source);
        try (var wb = new XSSFWorkbook(Files.newInputStream(path)); var out = new ByteArrayOutputStream()) {
            if (spec.has("sheet")) {
                var keep = wb.getSheetIndex(spec.get("sheet").asText());
                assertThat(keep).as(source + " has sheet " + spec.get("sheet")).isGreaterThanOrEqualTo(0);
                for (int i = wb.getNumberOfSheets() - 1; i >= 0; i--) {
                    if (i != keep) {
                        wb.removeSheetAt(i);
                    }
                }
            }
            var sheet = wb.getSheetAt(0);
            if (coa) {
                // the manual's page numbers (footer, a number in a corner cell or box) are not part of the form
                sheet.getFooter().setLeft("");
                sheet.getFooter().setCenter("");
                sheet.getFooter().setRight("");
                var drawing = sheet.getDrawingPatriarch();
                if (drawing != null) {
                    var anchors = drawing.getCTDrawing();
                    for (int i = anchors.sizeOfTwoCellAnchorArray() - 1; i >= 0; i--) {
                        var sp = anchors.getTwoCellAnchorArray(i).getSp();
                        var text = sp == null || sp.getTxBody() == null ? "" : sp.getTxBody().xmlText().replaceAll("<[^>]+>", "").trim();
                        if (text.matches("[0-9]+|P?\\s*x+\\.x+")) { // page numbers; sample amounts ("xxx.xx")
                            anchors.removeTwoCellAnchor(i);
                        }
                    }
                }
            }
            // room for the data on the form: cells joined into one, aligned or wrapped as the entry needs
            spec.path("merge").forEach(m -> sheet.addMergedRegion(org.apache.poi.ss.util.CellRangeAddress.valueOf(m.asText())));
            spec.path("align").properties().forEach(e -> restyle(sheet, e.getKey(), st -> {
                var how = e.getValue().asText().split(" ");
                st.setAlignment(org.apache.poi.ss.usermodel.HorizontalAlignment.valueOf(how[0].toUpperCase()));
                if (how.length > 1) {
                    st.setVerticalAlignment(org.apache.poi.ss.usermodel.VerticalAlignment.valueOf(how[1].toUpperCase()));
                }
            }));
            spec.path("wrap").forEach(c -> restyle(sheet, c.asText(), st -> {
                st.setWrapText(true);
                st.setVerticalAlignment(org.apache.poi.ss.usermodel.VerticalAlignment.TOP);
            }));
            spec.path("cells").properties().forEach(e -> set(sheet, e.getKey(), e.getValue().asText()));
            var lists = new ArrayList<JsonNode>();
            spec.path("lists").forEach(lists::add);
            lists.sort((a, b) -> b.get("row").asInt() - a.get("row").asInt()); // bottom up: removing rows never moves a table not yet done
            for (var list : lists) {
                var r = list.get("row").asInt() - 1;
                var row = sheet.getRow(r) == null ? sheet.createRow(r) : sheet.getRow(r);
                // the list row holds only its placeholders: sample values and row-wide merges ("Nothing to report") go; a COA
                // form's own merges on its blank lines are part of the form and stay
                for (int i = coa ? -1 : sheet.getNumMergedRegions() - 1; i >= 0; i--) {
                    var mr = sheet.getMergedRegion(i);
                    if (mr.getFirstRow() == r && mr.getLastRow() == r) {
                        sheet.removeMergedRegion(i);
                    }
                }
                for (var cell : row) {
                    if (cell.getCellType() != CellType.FORMULA) {
                        cell.setBlank();
                    }
                }
                var name = list.get("name").asText();
                list.get("columns").properties().forEach(c -> set(sheet, c.getKey() + (r + 1), "{{" + name + "." + c.getValue().asText() + "}}"));
                if (list.has("deleteRows")) {
                    var from = list.get("deleteRows").get(0).asInt() - 1;
                    var to = list.get("deleteRows").get(1).asInt() - 1;
                    deleteRows(sheet, from, to);
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** Gives one cell its own copy of its style, changed. */
    private static void restyle(XSSFSheet sheet, String address, java.util.function.Consumer<org.apache.poi.xssf.usermodel.XSSFCellStyle> change) {
        var ref = new CellReference(address);
        var row = sheet.getRow(ref.getRow()) == null ? sheet.createRow(ref.getRow()) : sheet.getRow(ref.getRow());
        var cell = row.getCell(ref.getCol()) == null ? row.createCell(ref.getCol()) : row.getCell(ref.getCol());
        var st = sheet.getWorkbook().createCellStyle();
        st.cloneStyleFrom(cell.getCellStyle());
        change.accept(st);
        cell.setCellStyle(st);
    }

    private static void set(XSSFSheet sheet, String address, String text) {
        var ref = new CellReference(address);
        var row = sheet.getRow(ref.getRow()) == null ? sheet.createRow(ref.getRow()) : sheet.getRow(ref.getRow());
        var cell = row.getCell(ref.getCol()) == null ? row.createCell(ref.getCol()) : row.getCell(ref.getCol());
        if (text.isEmpty()) {
            cell.setBlank();
        } else {
            cell.setCellValue(text);
        }
    }

    private static void deleteRows(XSSFSheet sheet, int from, int to) {
        for (int i = sheet.getNumMergedRegions() - 1; i >= 0; i--) {
            var mr = sheet.getMergedRegion(i);
            if (mr.getFirstRow() >= from && mr.getLastRow() <= to) {
                sheet.removeMergedRegion(i);
            }
        }
        for (int r = from; r <= to; r++) {
            if (sheet.getRow(r) != null) {
                sheet.removeRow(sheet.getRow(r));
            }
        }
        if (to < sheet.getLastRowNum()) {
            sheet.shiftRows(to + 1, sheet.getLastRowNum(), -(to - from + 1), true, false);
        }
    }

    static List<String> texts(byte[] xlsx) throws Exception {
        var out = new ArrayList<String>();
        try (var wb = new XSSFWorkbook(new java.io.ByteArrayInputStream(xlsx))) {
            for (var sheet : wb) {
                for (var row : sheet) {
                    for (var cell : row) {
                        if (cell.getCellType() == CellType.STRING) {
                            out.add(cell.getStringCellValue());
                        }
                    }
                }
            }
        }
        return out;
    }
}
