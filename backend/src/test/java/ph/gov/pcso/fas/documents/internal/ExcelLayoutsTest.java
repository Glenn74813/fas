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
        // -Dfas.excel.only=TYPE,TYPE writes those layouts only (the others are left as they are)
        var only = java.util.Set.of(System.getProperty("fas.excel.only", "").split(",")).stream().filter(x -> !x.isBlank()).toList();
        for (var e : specs.entrySet()) {
            var built = build(e.getValue());
            var file = OUT.resolve(e.getKey() + ".xlsx");
            var template = TEMPLATES.resolve(e.getKey() + ".html");
            if (write && (only.isEmpty() || only.contains(e.getKey()))) {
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
            // a short box of the form opened up, so a long entry (the entity's name) runs on over the empty cells beside it
            spec.path("unmerge").forEach(m -> {
                for (int i = sheet.getNumMergedRegions() - 1; i >= 0; i--) {
                    if (sheet.getMergedRegion(i).formatAsString().equals(m.asText())) {
                        sheet.removeMergedRegion(i);
                    }
                }
            });
            spec.path("widths").properties().forEach(e -> sheet.setColumnWidth(CellReference.convertColStringToIndex(e.getKey()), e.getValue().asInt() * 256));
            // a signature line the form draws with underscores stays as a line under the name printed on it
            spec.path("line").forEach(c -> restyle(sheet, c.asText(), st -> st.setBorderBottom(org.apache.poi.ss.usermodel.BorderStyle.THIN)));
            // a column of the sister form split in two: the line between them
            spec.path("border").properties().forEach(e -> restyle(sheet, e.getKey(), st -> {
                for (var side : e.getValue().asText().split(" ")) {
                    switch (side) {
                        case "left" -> st.setBorderLeft(org.apache.poi.ss.usermodel.BorderStyle.THIN);
                        case "right" -> st.setBorderRight(org.apache.poi.ss.usermodel.BorderStyle.THIN);
                        case "top" -> st.setBorderTop(org.apache.poi.ss.usermodel.BorderStyle.THIN);
                        default -> st.setBorderBottom(org.apache.poi.ss.usermodel.BorderStyle.THIN);
                    }
                }
            }));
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
            // a column the form does not have (a form made from its sister form's workbook) is not printed
            spec.path("hide").forEach(c -> sheet.setColumnHidden(CellReference.convertColStringToIndex(c.asText()), true));
            // a drawn tick box takes its field: the box at that cell is ticked when the field is true
            spec.path("ticks").properties().forEach(e -> {
                var at = new CellReference(e.getKey());
                var box = sheet.getDrawingPatriarch().getShapes().stream()
                        .filter(sh -> sh instanceof org.apache.poi.xssf.usermodel.XSSFSimpleShape
                                && sh.getAnchor() instanceof org.apache.poi.xssf.usermodel.XSSFClientAnchor a && a.getRow1() == at.getRow() && a.getCol1() == at.getCol())
                        .map(sh -> (org.apache.poi.xssf.usermodel.XSSFSimpleShape) sh).findFirst();
                assertThat(box).as(source + " has a box at " + e.getKey()).isPresent();
                ExcelTemplateRenderer.label(box.get(), "{{" + e.getValue().asText() + "}}");
            });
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
                if (list.path("likeNext").asBoolean() && sheet.getRow(r + 1) != null) {
                    // the form rules its first line differently (the heading's border); written like the lines under it, the
                    // items fill the form's own blank lines and every line is ruled the same
                    for (var cell : row) {
                        var under = sheet.getRow(r + 1).getCell(cell.getColumnIndex());
                        if (under != null) {
                            cell.setCellStyle(under.getCellStyle());
                        }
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
            addressUnderName(sheet);
            wb.write(out);
            return out.toByteArray();
        }
    }

    /**
     * The agency's address goes on every form, on its own line under the name ("Entity Name: …"), which COA's layouts
     * leave out. The cell wraps and its row gains the height of the lines the address needs at the cell's width, so the
     * Excel copy shows it too; the printed form sizes the row from the text itself.
     */
    private static void addressUnderName(XSSFSheet sheet) {
        for (var row : sheet) {
            for (var cell : row) {
                if (cell.getCellType() == CellType.STRING && cell.getStringCellValue().contains("{{taxpayerAddress}}")) {
                    return; // the form already prints it
                }
            }
        }
        for (var row : sheet) {
            for (var cell : row) {
                if (cell.getCellType() != CellType.STRING || !cell.getStringCellValue().contains("{{taxpayerName}}")) {
                    continue;
                }
                cell.setCellValue(cell.getStringCellValue() + "\n{{taxpayerAddress}}");
                var style = sheet.getWorkbook().createCellStyle();
                style.cloneStyleFrom(cell.getCellStyle());
                style.setWrapText(true);
                cell.setCellStyle(style);
                int first = cell.getColumnIndex();
                int last = first;
                int region = -1;
                for (int i = 0; i < sheet.getNumMergedRegions(); i++) {
                    var mr = sheet.getMergedRegion(i);
                    if (mr.isInRange(cell.getRowIndex(), first) && mr.getFirstRow() == mr.getLastRow()) {
                        last = mr.getLastColumn();
                        region = i;
                    }
                }
                // the name and address take the empty, unruled cells to their right, so they read across the form and do
                // not stack up in a narrow first column
                int end = last;
                while (!ruledBetween(row, end)) {
                    if (free(sheet, row, end + 1)) {
                        end++;
                        continue;
                    }
                    // an empty block merged on this line only (a blank the form leaves beside the name) is taken whole
                    int next = end + 1;
                    int at = -1;
                    for (int i = 0; i < sheet.getNumMergedRegions(); i++) {
                        var mr = sheet.getMergedRegion(i);
                        if (mr.getFirstRow() == row.getRowNum() && mr.getLastRow() == row.getRowNum() && mr.getFirstColumn() == next) {
                            at = i;
                        }
                    }
                    if (at < 0) {
                        break;
                    }
                    var block = sheet.getMergedRegion(at);
                    boolean empty = true;
                    for (int c = block.getFirstColumn(); c <= block.getLastColumn(); c++) {
                        var x = row.getCell(c);
                        empty &= x == null || x.getCellType() == CellType.BLANK || x.getCellType() == CellType.STRING && x.getStringCellValue().isBlank();
                    }
                    if (!empty) {
                        break;
                    }
                    sheet.removeMergedRegion(at);
                    if (region > at) {
                        region--;
                    }
                    end = block.getLastColumn();
                }
                if (end > last && (region >= 0 || !merged(sheet, cell.getRowIndex(), first))) {
                    if (region >= 0) {
                        sheet.removeMergedRegion(region);
                    }
                    sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(cell.getRowIndex(), cell.getRowIndex(), first, end));
                    last = end;
                }
                int width = 0;
                for (int c = first; c <= last; c++) {
                    width += sheet.getColumnWidth(c) / 256;
                }
                int points = sheet.getWorkbook().getFontAt(style.getFontIndex()).getFontHeightInPoints();
                int lines = Math.max(1, (95 + Math.max(width, 10) - 1) / Math.max(width, 10)); // the address is about 95 characters
                row.setHeightInPoints(row.getHeightInPoints() + lines * points * 1.25f);
                ruleUnder(sheet, cell.getRowIndex(), first, last);
                return;
            }
        }
    }

    /**
     * A line the form draws under the name (the name is written on it, its caption below) was as long as a name. With the
     * address above it, the line runs the width of the cell and sits a little lower, so it rules off both lines of text
     * instead of underlining part of the address.
     */
    private static void ruleUnder(XSSFSheet sheet, int row, int first, int last) {
        var drawing = sheet.getDrawingPatriarch();
        if (drawing == null) {
            return;
        }
        for (var shape : drawing.getShapes()) {
            if (shape instanceof org.apache.poi.xssf.usermodel.XSSFSimpleShape line && shape.getAnchor() instanceof org.apache.poi.xssf.usermodel.XSSFClientAnchor a
                    && line.getShapeType() == org.apache.poi.ss.usermodel.ShapeTypes.LINE && a.getRow1() == row + 1 && a.getRow2() == row + 1
                    && a.getDy1() == a.getDy2() && a.getDy1() < 3 * org.apache.poi.util.Units.EMU_PER_POINT && a.getCol1() >= first && a.getCol2() <= last) {
                int inset = 4 * org.apache.poi.util.Units.EMU_PER_POINT;
                int down = a.getDy1() + 2 * org.apache.poi.util.Units.EMU_PER_POINT;
                a.setCol1(first);
                a.setDx1(inset);
                a.setCol2(last);
                a.setDx2(Math.max(0, (int) (sheet.getColumnWidthInPixels(last) * org.apache.poi.util.Units.EMU_PER_PIXEL) - inset));
                a.setDy1(down);
                a.setDy2(down);
            }
        }
    }

    private static boolean merged(XSSFSheet sheet, int row, int col) {
        return sheet.getMergedRegions().stream().anyMatch(mr -> mr.isInRange(row, col));
    }

    /** Whether the cell at the column is inside the form's width, holds nothing and belongs to no merged block. */
    private static boolean free(XSSFSheet sheet, org.apache.poi.ss.usermodel.Row row, int col) {
        int width = 0;
        for (var r : sheet) {
            width = Math.max(width, r.getLastCellNum());
        }
        if (col >= width || sheet.isColumnHidden(col) || merged(sheet, row.getRowNum(), col)) {
            return false;
        }
        var cell = row.getCell(col);
        return cell == null || cell.getCellType() == CellType.BLANK || cell.getCellType() == CellType.STRING && cell.getStringCellValue().isBlank();
    }

    /** Whether a ruled line runs between the cell at the column and the next one. */
    private static boolean ruledBetween(org.apache.poi.ss.usermodel.Row row, int col) {
        var left = row.getCell(col);
        var right = row.getCell(col + 1);
        return left != null && left.getCellStyle().getBorderRight() != org.apache.poi.ss.usermodel.BorderStyle.NONE
                || right != null && right.getCellStyle().getBorderLeft() != org.apache.poi.ss.usermodel.BorderStyle.NONE;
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
