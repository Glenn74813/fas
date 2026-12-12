package ph.gov.pcso.fas.documents.internal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Fills an Excel layout (PCSO's own workbook of a report, kept with the report's approved template) with a document's
 * data, so the electronic copy is the same workbook as the form: titles, borders, merged cells, widths and print setup
 * stay as they are.
 *
 * <p>A cell holds {@code {{field}}} placeholders within the form's wording; {@code {{total.amount}}} reads a field of an
 * object. A row holding {@code {{rows.field}}} is the list's row: it is written once per item, each copy keeping the
 * row's formatting, and the rows below move down. Rows of a grouped list ({@code groups[name, rows[...]]}) form a block
 * written once per group: {@code {{groups.name}}} on its heading or subtotal rows, and {@code {{groups.rows.field}}} on
 * the row written once per row of the group. A cell that is exactly one placeholder of an amount or quantity is written
 * as a number; a true/false field fills a tick cell with "✓", and within text ("[{{complete}}] Complete") an "X".
 */
final class ExcelTemplateRenderer {

    static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Pattern FIELD = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*)\\s*}}");
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9][0-9]{0,2}(,[0-9]{3})+|[1-9][0-9]*)(\\.[0-9]+)?|-?0\\.[0-9]+");

    private ExcelTemplateRenderer() {
    }

    /** What makes a layout unusable: not an Excel workbook, too large, or holding no placeholder at all. */
    static List<String> problems(byte[] layout) {
        var out = new ArrayList<String>();
        if (layout == null || layout.length == 0) {
            return out;
        }
        if (layout.length > MAX_BYTES) {
            out.add("An Excel layout is limited to 5 MB");
            return out;
        }
        try {
            if (fields(layout).isEmpty()) {
                out.add("The Excel layout has no {{field}} placeholder, so nothing of the document would be written into it");
            }
        } catch (IOException | RuntimeException e) {
            out.add("The Excel layout is not an Excel workbook (.xlsx)");
        }
        return out;
    }

    /** The placeholders a layout uses, e.g. "asOf", "rows.amount", "groups.rows.cost". */
    static Set<String> fields(byte[] layout) throws IOException {
        var out = new LinkedHashSet<String>();
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(layout))) {
            for (var sheet : wb) {
                for (var row : sheet) {
                    for (var cell : row) {
                        if (cell.getCellType() == CellType.STRING) {
                            var m = FIELD.matcher(cell.getStringCellValue());
                            while (m.find()) {
                                out.add(m.group(1));
                            }
                        }
                    }
                }
                for (var box : boxes((XSSFSheet) sheet)) {
                    var m = FIELD.matcher(textOf(box));
                    while (m.find()) {
                        out.add(m.group(1));
                    }
                }
            }
        }
        return out;
    }

    /** The drawn boxes of a sheet that hold text (a tick box's field, a text box). */
    private static List<org.apache.poi.xssf.usermodel.XSSFSimpleShape> boxes(XSSFSheet sheet) {
        var out = new ArrayList<org.apache.poi.xssf.usermodel.XSSFSimpleShape>();
        var drawing = sheet.getDrawingPatriarch();
        if (drawing != null) {
            for (var shape : drawing.getShapes()) {
                if (shape instanceof org.apache.poi.xssf.usermodel.XSSFSimpleShape sp && textOf(sp).contains("{{")) {
                    out.add(sp);
                }
            }
        }
        return out;
    }

    /** Writes a box's text, centred in it: its field in a layout, a tick or the value in the filled copy. */
    static void label(org.apache.poi.xssf.usermodel.XSSFSimpleShape box, String text) {
        var shape = box.getCTShape();
        if (shape.isSetTxBody()) {
            shape.unsetTxBody();
        }
        var body = shape.addNewTxBody();
        var props = body.addNewBodyPr();
        props.setAnchor(org.openxmlformats.schemas.drawingml.x2006.main.STTextAnchoringType.CTR);
        props.setLIns(0);
        props.setRIns(0);
        props.setTIns(0);
        props.setBIns(0);
        var para = body.addNewP();
        para.addNewPPr().setAlgn(org.openxmlformats.schemas.drawingml.x2006.main.STTextAlignType.CTR);
        var run = para.addNewR();
        var font = run.addNewRPr();
        font.setSz(900);
        font.addNewSolidFill().addNewSrgbClr().setVal(new byte[] {0, 0, 0});
        run.setT(text);
    }

    /** A box's text as the sheet holds it. */
    private static String textOf(org.apache.poi.xssf.usermodel.XSSFSimpleShape box) {
        var sb = new StringBuilder();
        var body = box.getCTShape().getTxBody();
        if (body != null) {
            for (var para : body.getPArray()) {
                for (var run : para.getRArray()) {
                    sb.append(run.getT());
                }
            }
        }
        return sb.toString();
    }

    static byte[] render(byte[] layout, Map<String, Object> data) {
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(layout)); var out = new ByteArrayOutputStream()) {
            var styles = new HashMap<String, CellStyle>();
            for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                var sheet = wb.getSheetAt(s);
                var root = new Context(data, Map.of());
                // lists from the bottom up, so moving rows down never moves a list not yet written
                for (int r = sheet.getLastRowNum(); r >= 0; r--) {
                    var list = listOf(sheet.getRow(r), "", root);
                    if (list == null) {
                        continue;
                    }
                    var start = r;
                    while (start > 0 && list.equals(listOf(sheet.getRow(start - 1), "", root))) {
                        start--;
                    }
                    expand(sheet, start, r, list, items(data.get(list)), root, styles);
                    r = start;
                }
                for (var row : sheet) {
                    for (var cell : row) {
                        write(cell, root, styles);
                    }
                }
                for (var box : boxes(sheet)) {
                    var whole = FIELD.matcher(textOf(box).trim());
                    label(box, whole.matches() && root.value(whole.group(1)) instanceof Boolean b ? (b ? "\u2713" : "") : text(textOf(box), root));
                }
                var header = sheet.getHeader();
                var footer = sheet.getFooter();
                header.setLeft(text(header.getLeft(), root));
                header.setCenter(text(header.getCenter(), root));
                header.setRight(text(header.getRight(), root));
                footer.setLeft(text(footer.getLeft(), root));
                footer.setCenter(text(footer.getCenter(), root));
                footer.setRight(text(footer.getRight(), root));
            }
            wb.setForceFormulaRecalculation(true);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Excel layout could not be filled", e);
        }
    }

    /** The lists being written and their current items, by path ("groups", "groups.rows"); innermost last. */
    private record Context(Map<String, Object> data, Map<String, Map<String, Object>> items) {

        Context with(String path, Map<String, Object> item) {
            var m = new LinkedHashMap<>(items);
            m.put(path, item);
            return new Context(data, m);
        }

        Object value(String path) {
            String best = null;
            for (var p : items.keySet()) {
                if (path.startsWith(p + ".") && (best == null || p.length() > best.length())) {
                    best = p;
                }
            }
            if (best != null) {
                return walk(items.get(best), path.substring(best.length() + 1));
            }
            if (!path.contains(".")) { // a plain field: the innermost item that has it (a group's rows carry the group's), then the document
                var paths = new ArrayList<>(items.keySet());
                for (int i = paths.size() - 1; i >= 0; i--) {
                    if (items.get(paths.get(i)).containsKey(path)) {
                        return items.get(paths.get(i)).get(path);
                    }
                }
            }
            return walk(data, path);
        }

        private static Object walk(Map<String, Object> from, String path) {
            Object v = from;
            for (var part : path.split("\\.")) {
                v = v instanceof Map<?, ?> m ? m.get(part) : null;
            }
            return v;
        }
    }

    /**
     * The list a row writes, below {@code prefix} (e.g. "" for the document's lists, "groups." for a group's nested
     * list): the first placeholder naming a list that is not already being written.
     */
    private static String listOf(XSSFRow row, String prefix, Context ctx) {
        if (row == null) {
            return null;
        }
        for (var cell : row) {
            if (cell.getCellType() != CellType.STRING) {
                continue;
            }
            var m = FIELD.matcher(cell.getStringCellValue());
            while (m.find()) {
                var path = m.group(1);
                if (!path.startsWith(prefix)) {
                    continue;
                }
                var rest = path.substring(prefix.length());
                var dot = rest.indexOf('.');
                if (dot <= 0) {
                    continue;
                }
                var list = prefix + rest.substring(0, dot);
                if (!ctx.items().containsKey(list) && ctx.value(list) instanceof List) {
                    return list;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Object v) {
        return v instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
    }

    /** Writes rows start..end once per item; within each copy a nested list's row is written once per nested item. */
    private static void expand(XSSFSheet sheet, int start, int end, String path, List<Map<String, Object>> items, Context ctx,
            Map<String, CellStyle> styles) {
        var height = end - start + 1;
        var nested = false;
        for (int r = start; r <= end && !nested; r++) {
            nested = items.stream().anyMatch(i -> i.values().stream().anyMatch(v -> v instanceof List)) && listOf(sheet.getRow(r), path + ".", ctx.with(path,
                    items.get(0))) != null;
        }
        if (!nested && height == 1) {
            // a plain list row; a grouped list written as plain rows carries each group's fields on its rows
            items = DocumentTemplateService.Csv.flatten(items, List.of());
        }
        var n = items.size();
        if (n > 1 && height == 1) {
            // the form's own blank lines under the list row take the items first, so the form keeps its length
            var blank = blankLines(sheet, end, n - 1);
            if (blank > 0) {
                deleteRows(sheet, end + 1, end + blank);
            }
        }
        if (n > 1) {
            copyDown(sheet, start, end, n - 1);
        }
        for (int i = Math.max(n, 1) - 1; i >= 0; i--) {
            var inner = ctx.with(path, n == 0 ? Map.of() : items.get(i));
            var from = start + i * height;
            for (int r = from + height - 1; r >= from; r--) {
                var sub = n == 0 ? null : listOf(sheet.getRow(r), path + ".", inner);
                if (sub != null) {
                    expand(sheet, r, r, sub, items(inner.value(sub)), inner, styles);
                } else if (sheet.getRow(r) != null) {
                    for (var cell : sheet.getRow(r)) {
                        write(cell, inner, styles);
                    }
                }
            }
        }
    }

    /** How many rows right under a list row are blank lines of the same table (same cell styles, no text), up to {@code max}. */
    private static int blankLines(XSSFSheet sheet, int listRow, int max) {
        var model = sheet.getRow(listRow);
        int count = 0;
        for (int r = listRow + 1; count < max && r <= sheet.getLastRowNum(); r++, count++) {
            var row = sheet.getRow(r);
            if (row == null) {
                break;
            }
            var same = true;
            for (var cell : model) {
                var other = row.getCell(cell.getColumnIndex());
                if (other == null || other.getCellStyle().getIndex() != cell.getCellStyle().getIndex() || other.getCellType() == CellType.STRING
                        && !other.getStringCellValue().isBlank() || other.getCellType() == CellType.NUMERIC || other.getCellType() == CellType.FORMULA) {
                    same = false;
                    break;
                }
            }
            if (!same) {
                break;
            }
        }
        return count;
    }

    /** Removes rows from..to, moving the rows under them (and the shapes drawn there) up. */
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
        var height = to - from + 1;
        if (to < sheet.getLastRowNum()) {
            sheet.shiftRows(to + 1, sheet.getLastRowNum(), -height, true, false);
        }
        moveShapes(sheet, to + 1, -height);
    }

    /** Shapes anchored at or below a row move with the rows (POI moves cells, not drawings). */
    private static void moveShapes(XSSFSheet sheet, int fromRow, int delta) {
        var drawing = sheet.getDrawingPatriarch();
        if (drawing == null) {
            return;
        }
        for (var shape : drawing.getShapes()) {
            if (shape.getAnchor() instanceof org.apache.poi.xssf.usermodel.XSSFClientAnchor a && a.getRow1() >= fromRow) {
                a.setRow1(a.getRow1() + delta);
                a.setRow2(a.getRow2() + delta);
            }
        }
    }

    /** Copies rows start..end {@code times} times right below them, moving the rows under them down. */
    private static void copyDown(XSSFSheet sheet, int start, int end, int times) {
        var height = end - start + 1;
        var merges = new ArrayList<CellRangeAddress>();
        for (var mr : sheet.getMergedRegions()) {
            if (mr.getFirstRow() >= start && mr.getLastRow() <= end) {
                merges.add(mr);
            }
        }
        if (end < sheet.getLastRowNum()) {
            sheet.shiftRows(end + 1, sheet.getLastRowNum(), height * times, true, false);
        }
        moveShapes(sheet, end + 1, height * times);
        for (int t = 1; t <= times; t++) {
            for (int r = start; r <= end; r++) {
                var from = sheet.getRow(r);
                var to = sheet.createRow(r + t * height);
                if (from == null) {
                    continue;
                }
                to.setHeight(from.getHeight());
                for (var cell : from) {
                    var c = to.createCell(cell.getColumnIndex());
                    c.setCellStyle(cell.getCellStyle());
                    if (cell.getCellType() == CellType.STRING) {
                        c.setCellValue(cell.getStringCellValue());
                    } else if (cell.getCellType() == CellType.NUMERIC) {
                        c.setCellValue(cell.getNumericCellValue());
                    }
                }
            }
            for (var mr : merges) {
                sheet.addMergedRegionUnsafe(new CellRangeAddress(mr.getFirstRow() + t * height, mr.getLastRow() + t * height, mr.getFirstColumn(),
                        mr.getLastColumn()));
            }
        }
    }

    private static void write(Cell cell, Context ctx, Map<String, CellStyle> styles) {
        if (cell.getCellType() != CellType.STRING) {
            return;
        }
        var raw = cell.getStringCellValue();
        if (!raw.contains("{{")) {
            return;
        }
        var whole = FIELD.matcher(raw.trim());
        if (whole.matches()) {
            var v = ctx.value(whole.group(1));
            var s = v instanceof Boolean b ? (b ? "\u2713" : "") : shown(v); // a tick column, as on the forms
            if (v instanceof Number num) {
                number(cell, new BigDecimal(num.toString()), styles);
            } else if (NUMBER.matcher(s).matches()) {
                number(cell, new BigDecimal(s.replace(",", "")), styles);
            } else {
                cell.setCellValue(s);
            }
            return;
        }
        cell.setCellValue(text(raw, ctx));
    }

    private static String text(String raw, Context ctx) {
        if (raw == null || !raw.contains("{{")) {
            return raw;
        }
        var m = FIELD.matcher(raw);
        var sb = new StringBuilder();
        while (m.find()) {
            var v = ctx.value(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(Boolean.FALSE.equals(v) ? " " : shown(v))); // "[ ] Partial" keeps its box
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String shown(Object v) {
        if (v == null || v instanceof List || v instanceof Map) {
            return "";
        }
        if (v instanceof Boolean b) {
            return b ? "X" : "";
        }
        return v.toString();
    }

    /** A number keeps the cell's own format; a General cell gets thousands separators (and centavos when it had them). */
    private static void number(Cell cell, BigDecimal v, Map<String, CellStyle> styles) {
        cell.setCellValue(v.doubleValue());
        var style = cell.getCellStyle();
        if (style.getDataFormat() != 0 && !"General".equalsIgnoreCase(style.getDataFormatString())) {
            return;
        }
        var format = v.scale() > 0 ? "#,##0.00" : "#,##0";
        var wb = cell.getSheet().getWorkbook();
        cell.setCellStyle(styles.computeIfAbsent(style.getIndex() + ":" + format, k -> {
            var c = wb.createCellStyle();
            c.cloneStyleFrom(style);
            c.setDataFormat(wb.createDataFormat().getFormat(format));
            return c;
        }));
    }
}
