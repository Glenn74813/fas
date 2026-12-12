package ph.gov.pcso.fas.documents.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.PageMargin;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFConnector;
import org.apache.poi.xssf.usermodel.XSSFSimpleShape;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFPicture;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * A filled Excel layout as a printable page: each sheet drawn cell for cell as the workbook has it (column widths, row
 * heights, merged cells, borders, fonts, alignment, shading and pictures, within the sheet's print area and on its paper
 * size and orientation), so the printed copy is the form itself and not a redrawing of it. Hidden rows and columns are
 * left out; each sheet starts a new page.
 */
final class ExcelHtml {

    private static final double PX_TO_PT = 0.75;
    private static final String CLASS_PREFIX = "xf";

    private ExcelHtml() {
    }

    static String render(byte[] xlsx) {
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var evaluator = wb.getCreationHelper().createFormulaEvaluator();
            var formatter = new DataFormatter(Locale.US);
            var css = new LinkedHashMap<String, String>();
            var pages = new ArrayList<String>();
            String page = null;
            for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                if (wb.isSheetHidden(s) || wb.isSheetVeryHidden(s)) {
                    continue;
                }
                var sheet = wb.getSheetAt(s);
                var area = area(wb, s, sheet);
                if (area == null) {
                    continue;
                }
                var paper = new Paper(sheet);
                page = page == null ? paper.page() : page;
                pages.add(new SheetWriter(sheet, area, paper, evaluator, formatter, css).html());
            }
            var sb = new StringBuilder("<style>");
            if (page != null) {
                sb.append(page);
            }
            sb.append(".xl-sheet{position:relative;margin:0 auto;color:#000}")
                    .append(".xl-sheet table{border-collapse:collapse;table-layout:fixed;border-spacing:0}")
                    .append(".xl-sheet td{padding:0 1.5pt;overflow:visible;line-height:1.08;font-family:Calibri,Carlito,Arial,sans-serif;font-size:11pt;")
                    .append("vertical-align:bottom;white-space:pre;}")
                    .append(".xl-sheet img,.xl-line{position:absolute}")
                    .append(".xl-break{break-after:page;page-break-after:always}");
            css.forEach((k, v) -> sb.append(".xl-sheet td.").append(k).append('{').append(v).append('}'));
            sb.append("</style>");
            for (int i = 0; i < pages.size(); i++) {
                sb.append(i < pages.size() - 1 ? "<div class=\"xl-break\">" : "<div>").append(pages.get(i)).append("</div>");
            }
            return sb.toString();
        } catch (IOException e) {
            throw new IllegalStateException("Excel layout could not be read", e);
        }
    }

    /** The rows and columns printed: the sheet's print area, else what has a value, a border or a merge. */
    private static CellRangeAddress area(XSSFWorkbook wb, int s, XSSFSheet sheet) {
        var printArea = wb.getPrintArea(s);
        if (printArea != null && !printArea.contains(",")) {
            try {
                var ref = new AreaReference(printArea.substring(printArea.lastIndexOf('!') + 1), wb.getSpreadsheetVersion());
                return new CellRangeAddress(ref.getFirstCell().getRow(), ref.getLastCell().getRow(), ref.getFirstCell().getCol(), ref.getLastCell().getCol());
            } catch (IllegalArgumentException ignored) {
                // fall back to the used cells
            }
        }
        int lastRow = -1;
        int lastCol = -1;
        for (var row : sheet) {
            for (var cell : row) {
                if (shows(cell)) {
                    lastRow = Math.max(lastRow, row.getRowNum());
                    lastCol = Math.max(lastCol, cell.getColumnIndex());
                }
            }
        }
        for (var mr : sheet.getMergedRegions()) {
            if (mr.getFirstRow() <= lastRow + 1) {
                lastRow = Math.max(lastRow, mr.getLastRow());
                lastCol = Math.max(lastCol, mr.getLastColumn());
            }
        }
        return lastRow < 0 ? null : new CellRangeAddress(0, lastRow, 0, lastCol);
    }

    private static boolean shows(Cell cell) {
        if (cell.getCellType() != CellType.BLANK && !(cell.getCellType() == CellType.STRING && cell.getStringCellValue().isEmpty())) {
            return true;
        }
        var st = cell.getCellStyle();
        return st.getBorderTop() != BorderStyle.NONE || st.getBorderBottom() != BorderStyle.NONE || st.getBorderLeft() != BorderStyle.NONE
                || st.getBorderRight() != BorderStyle.NONE || st.getFillPattern() == FillPatternType.SOLID_FOREGROUND;
    }

    /** The sheet's paper, orientation, margins and scale. */
    private static final class Paper {

        final double widthPt;
        final double heightPt;
        final double left;
        final double right;
        final double top;
        final double bottom;
        final boolean landscape;
        final int scale;
        final boolean fit;
        final String size;

        Paper(XSSFSheet sheet) {
            var ps = sheet.getPrintSetup();
            landscape = ps.getLandscape();
            double w;
            double h;
            switch (ps.getPaperSize()) {
                case PrintSetup.LETTER_PAPERSIZE -> {
                    w = 612;
                    h = 792;
                    size = "letter";
                }
                case PrintSetup.LEGAL_PAPERSIZE -> {
                    w = 612;
                    h = 1008;
                    size = "legal";
                }
                case PrintSetup.FOLIO8_PAPERSIZE -> {
                    w = 612;
                    h = 936;
                    size = "8.5in 13in";
                }
                default -> {
                    w = 595.3;
                    h = 841.9;
                    size = "A4";
                }
            }
            widthPt = landscape ? h : w;
            heightPt = landscape ? w : h;
            left = margin(sheet, PageMargin.LEFT, 0.7) * 72;
            right = margin(sheet, PageMargin.RIGHT, 0.7) * 72;
            top = margin(sheet, PageMargin.TOP, 0.75) * 72;
            bottom = margin(sheet, PageMargin.BOTTOM, 0.75) * 72;
            scale = ps.getScale() <= 0 ? 100 : ps.getScale();
            fit = sheet.getFitToPage() && ps.getFitWidth() > 0;
        }

        private static double margin(XSSFSheet sheet, PageMargin m, double dflt) {
            var v = sheet.getMargin(m);
            return v <= 0 || v > 3 ? dflt : v;
        }

        String page() {
            var named = size.contains(" ") ? (landscape ? size.split(" ")[1] + " " + size.split(" ")[0] : size) : size + (landscape ? " landscape" : " portrait");
            return String.format(Locale.ROOT, "@page{size:%s;margin:%.1fpt %.1fpt %.1fpt %.1fpt}", named, top, right, bottom, left);
        }

        /** The scale the sheet prints at: its own, made smaller when it would not fit the page's width. */
        double scaleFor(double sheetWidthPt) {
            var printable = widthPt - left - right;
            var s = fit ? 1.0 : scale / 100.0;
            if (sheetWidthPt * s > printable || fit) {
                s = Math.min(s, printable / sheetWidthPt);
            }
            return s;
        }
    }

    private static final class SheetWriter {

        private final XSSFSheet sheet;
        private final CellRangeAddress area;
        private final FormulaEvaluator evaluator;
        private final DataFormatter formatter;
        private final Map<String, String> css;
        private final double scale;
        private final List<Integer> cols = new ArrayList<>();
        private final Map<Integer, Double> colPt = new HashMap<>();
        private final Map<Long, CellRangeAddress> mergeAt = new HashMap<>();
        private final Map<Long, Boolean> covered = new HashMap<>();
        private final Map<Integer, Double> rowHeight = new HashMap<>();
        private final List<Line> lines = new ArrayList<>();
        /** Cells whose text would not fit on the printed page as the sheet sets it: the smaller size or the wrapping that shows it whole. */
        private final Map<Long, Fit> fits = new HashMap<>();
        /** What a row gains in height so that the wrapped text of its cells shows whole. */
        private final Map<Integer, Double> grown = new HashMap<>();

        private record Fit(double fontPt, boolean wrap) {
        }

        SheetWriter(XSSFSheet sheet, CellRangeAddress area, Paper paper, FormulaEvaluator evaluator, DataFormatter formatter, Map<String, String> css) {
            this.sheet = sheet;
            this.area = area;
            this.evaluator = evaluator;
            this.formatter = formatter;
            this.css = css;
            double width = 0;
            for (int c = area.getFirstColumn(); c <= area.getLastColumn(); c++) {
                if (!sheet.isColumnHidden(c)) {
                    var pt = sheet.getColumnWidthInPixels(c) * PX_TO_PT;
                    cols.add(c);
                    colPt.put(c, pt);
                    width += pt;
                }
            }
            this.scale = paper.scaleFor(Math.max(width, 1));
            for (var mr : sheet.getMergedRegions()) {
                mergeAt.put(key(mr.getFirstRow(), mr.getFirstColumn()), mr);
                for (int r = mr.getFirstRow(); r <= mr.getLastRow(); r++) {
                    for (int c = mr.getFirstColumn(); c <= mr.getLastColumn(); c++) {
                        if (r != mr.getFirstRow() || c != mr.getFirstColumn()) {
                            covered.put(key(r, c), true);
                        }
                    }
                }
            }
        }

        private static long key(int r, int c) {
            return ((long) r << 20) | c;
        }

        String html() {
            var sb = new StringBuilder();
            fit(); // first: it settles the columns' widths and the rows' heights
            double width = cols.stream().mapToDouble(colPt::get).sum() * scale;
            sb.append(String.format(Locale.ROOT, "<div class=\"xl-sheet\" style=\"width:%.2fpt\">", width));
            header(sb, true);
            sb.append(String.format(Locale.ROOT, "<table style=\"width:%.2fpt\"><colgroup>", width));
            for (var c : cols) {
                sb.append(String.format(Locale.ROOT, "<col style=\"width:%.2fpt\">", colPt.get(c) * scale));
            }
            sb.append("</colgroup>");
            var rowTop = new HashMap<Integer, Double>();
            double y = 0;
            for (int r = area.getFirstRow(); r <= area.getLastRow(); r++) {
                var row = sheet.getRow(r);
                if (row != null && row.getZeroHeight()) {
                    continue;
                }
                rowTop.put(r, y);
                var h = height(r) + grown.getOrDefault(r, 0.0);
                rowHeight.put(r, h);
                y += h;
                sb.append(String.format(Locale.ROOT, "<tr style=\"height:%.2fpt\">", h));
                for (var c : cols) {
                    if (covered.containsKey(key(r, c))) {
                        continue;
                    }
                    cell(sb, r, c);
                }
                sb.append("</tr>");
            }
            sb.append("</table>");
            rowTop.put(area.getLastRow() + 1, y);
            lines(sb, rowTop);
            pictures(sb, rowTop);
            header(sb, false);
            return sb.append("</div>").toString();
        }

        private void cell(StringBuilder sb, int r, int c) {
            var row = sheet.getRow(r);
            var cell = row == null ? null : row.getCell(c);
            var mr = mergeAt.get(key(r, c));
            sb.append("<td");
            if (mr != null) {
                int span = 0;
                for (int i = mr.getFirstColumn(); i <= Math.min(mr.getLastColumn(), area.getLastColumn()); i++) {
                    span += colPt.containsKey(i) ? 1 : 0;
                }
                int rows = 0;
                for (int i = mr.getFirstRow(); i <= Math.min(mr.getLastRow(), area.getLastRow()); i++) {
                    rows += sheet.getRow(i) != null && sheet.getRow(i).getZeroHeight() ? 0 : 1;
                }
                if (span > 1) {
                    sb.append(" colspan=\"").append(span).append('"');
                }
                if (rows > 1) {
                    sb.append(" rowspan=\"").append(rows).append('"');
                }
            }
            var style = cell == null ? styleOf(r, c) : (XSSFCellStyle) cell.getCellStyle();
            var text = cell == null ? "" : text(cell);
            var numeric = cell != null && (cell.getCellType() == CellType.NUMERIC || cell.getCellType() == CellType.FORMULA
                    && cell.getCachedFormulaResultType() == CellType.NUMERIC);
            if (style != null) {
                sb.append(" class=\"").append(styleClass(style, numeric)).append('"');
            }
            var css = borders(r, c, mr);
            var fit = fits.get(key(r, c));
            if (fit != null) {
                // Excel cuts text that is longer than its cell; a printed copy shows it whole, smaller or on more lines
                css += String.format(Locale.ROOT, "font-size:%.2fpt;", fit.fontPt());
                if (fit.wrap()) {
                    css += "white-space:pre-wrap;overflow-wrap:anywhere;";
                }
            }
            if (!css.isEmpty()) {
                sb.append(" style=\"").append(css).append('"');
            }
            sb.append('>').append(escape(text)).append("</td>");
        }

        private double height(int r) {
            var row = sheet.getRow(r);
            return (row == null ? sheet.getDefaultRowHeightInPoints() : row.getHeightInPoints()) * scale;
        }

        /** A cell's text as measured for fitting. */
        private record Entry(int r, int c, String text, XSSFCellStyle style, XSSFFont font, double fontPt, double widest, double token, double pad,
                boolean numeric, boolean wraps, boolean words, String[] parts) {
        }

        private Entry entry(int r, int c) {
            var row = sheet.getRow(r);
            var cell = row == null || row.getZeroHeight() ? null : row.getCell(c);
            if (cell == null || covered.containsKey(key(r, c))) {
                return null;
            }
            var text = text(cell);
            var style = (XSSFCellStyle) cell.getCellStyle();
            if (text.isBlank() || style.getRotation() != 0) {
                return null;
            }
            var h = style.getAlignment();
            var numeric = cell.getCellType() == CellType.NUMERIC || cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.NUMERIC
                    || h == HorizontalAlignment.RIGHT;
            var wraps = style.getWrapText() || h == HorizontalAlignment.JUSTIFY || h == HorizontalAlignment.DISTRIBUTED;
            var parts = text.split("\n", -1);
            var font = style.getFont();
            var fontPt = (font == null ? 11 : font.getFontHeightInPoints()) * scale;
            double widest = 0;
            double token = 0;
            for (var part : parts) {
                widest = Math.max(widest, TextWidth.of(part, font, fontPt));
                for (var piece : part.trim().split("\\s+|(?<=-)")) { // a line breaks at a space and after a hyphen
                    token = Math.max(token, TextWidth.of(piece, font, fontPt));
                }
            }
            // text set in place with runs of spaces (beside a drawn box, under a heading) is one line: wrapped, it would lose its place
            var words = text.trim().chars().anyMatch(Character::isWhitespace) && !text.stripTrailing().matches("(?s).*\\S {3,}\\S.*");
            return new Entry(r, c, text, style, font, fontPt, widest, token, 3 + style.getIndention() * 7.5 * scale, numeric, wraps, words, parts);
        }

        private double width(int first, int last) {
            double w = 0;
            for (int i = first; i <= Math.min(last, area.getLastColumn()); i++) {
                w += colPt.getOrDefault(i, 0.0) * scale;
            }
            return w;
        }

        private double height(int first, int last) {
            double h = 0;
            for (int i = first; i <= Math.min(last, area.getLastRow()); i++) {
                h += sheet.getRow(i) != null && sheet.getRow(i).getZeroHeight() ? 0 : height(i);
            }
            return h;
        }

        /** The lines a text takes in a box that wide, broken as a browser breaks it: at a space, after a hyphen, and inside a word longer than the line. */
        private static int lines(String text, XSSFFont font, double fontPt, double room) {
            int lines = 1;
            double used = 0;
            var space = TextWidth.of(" ", font, fontPt);
            for (var word : text.trim().split("\\s+")) {
                var first = true;
                for (var piece : word.split("(?<=-)")) {
                    var w = TextWidth.of(piece, font, fontPt) * 1.05;
                    var gap = first && used > 0 ? space : 0;
                    first = false;
                    if (used > 0 && used + gap + w > room) {
                        lines++;
                        used = 0;
                        gap = 0;
                    }
                    if (w > room) {
                        lines += (int) Math.ceil(w / room) - 1;
                        used = w % room;
                    } else {
                        used += gap + w;
                    }
                }
            }
            return lines;
        }

        /**
         * The last column of the box a text sits in: its cell and the empty cells beside it up to the next ruled line or entry
         * (a list's row under a heading of several columns, a heading line).
         */
        private int boxEnd(int r, int c) {
            var row = sheet.getRow(r);
            int end = c;
            for (int n = c + 1; n <= area.getLastColumn(); n++) {
                if (!colPt.containsKey(n)) {
                    continue;
                }
                var next = row.getCell(n);
                if (covered.containsKey(key(r, n)) || mergeAt.containsKey(key(r, n)) || next != null && !text(next).isBlank()
                        || !edge(r, n, Side.LEFT).isEmpty() || !edge(r, end, Side.RIGHT).isEmpty()) {
                    break;
                }
                end = n;
            }
            return end;
        }

        /**
         * Gives a column whose entries are too long for it some width from the columns that have width to spare, so the entry
         * prints on two or three lines, not as a tall strip. The page stays as wide as it was.
         */
        private void balance() {
            var keep = new HashMap<Integer, Double>(); // what a column's entries need to print as they do now
            var want = new HashMap<Integer, Double>(); // what a column with too long an entry would need
            var spare = new HashMap<Integer, Double>(); // what a column under an entry of several columns can give up
            for (int r = area.getFirstRow(); r <= area.getLastRow(); r++) {
                for (var c : cols) {
                    var e = entry(r, c);
                    if (e == null) {
                        continue;
                    }
                    var mr = mergeAt.get(key(r, c));
                    int end = mr != null ? mr.getLastColumn() : !e.numeric() && e.widest() > width(c, c) - e.pad() ? boxEnd(r, c) : c;
                    var room = width(c, end);
                    var lines = Math.max(1, Math.floor(height(r, mr == null ? r : mr.getLastRow()) / (e.fontPt() * 1.12)));
                    var asNow = (e.wraps() ? Math.max(e.token(), e.widest() * 1.1 / lines) : e.widest()) + e.pad();
                    if (end > c) {
                        int n = 0;
                        for (int i = c; i <= end; i++) {
                            n += colPt.containsKey(i) ? 1 : 0;
                        }
                        for (int i = c; i <= end; i++) {
                            spare.merge(i, Math.max(room - asNow, 0) / Math.max(n, 1), Math::min);
                        }
                    } else if (asNow <= room) {
                        keep.merge(c, asNow, Math::max);
                    } else {
                        var over = e.numeric() ? e.widest() : Math.max(e.token(), e.widest() * 1.1 / (e.words() ? 3 : 2));
                        want.merge(c, Math.min(over + e.pad(), room * 2.5), Math::max);
                    }
                }
            }
            var give = new HashMap<Integer, Double>();
            double asked = 0;
            double offered = 0;
            for (var c : cols) {
                var w = width(c, c);
                if (want.containsKey(c)) {
                    asked += Math.max(want.get(c) - w, 0);
                } else {
                    var g = Math.max(Math.min(Math.min(w - keep.getOrDefault(c, 0.0), w * 0.4), spare.getOrDefault(c, w)), 0);
                    give.put(c, g);
                    offered += g;
                }
            }
            var moved = Math.min(asked, offered);
            if (moved < 2) {
                return;
            }
            for (var c : cols) {
                var w = width(c, c);
                var to = want.containsKey(c) ? w + Math.max(want.get(c) - w, 0) * moved / asked : w - give.get(c) * moved / offered;
                colPt.put(c, to / scale);
            }
        }

        /**
         * Finds the cells whose text is longer than the room the sheet gives it, and decides how each prints whole: at a
         * smaller size on its line when that is enough, else wrapped, with its row made as high as the lines need. The
         * rows' heights are settled here, before anything is placed, so the drawn lines and boxes stay where they belong.
         */
        private void fit() {
            balance();
            for (int r = area.getFirstRow(); r <= area.getLastRow(); r++) {
                for (var c : cols) {
                    var e = entry(r, c);
                    if (e == null) {
                        continue;
                    }
                    var mr = mergeAt.get(key(r, c));
                    if (mr == null && !e.numeric() && e.widest() > width(c, c) - e.pad()) {
                        int end = boxEnd(r, c);
                        if (end > c) { // the box prints as one cell, so the text has all its room
                            mr = new CellRangeAddress(r, r, c, end);
                            mergeAt.put(key(r, c), mr);
                            for (int i = c + 1; i <= end; i++) {
                                covered.put(key(r, i), true);
                            }
                        }
                    }
                    var room = Math.max(width(c, mr == null ? c : mr.getLastColumn()) - e.pad(), 1);
                    var size = 1.0;
                    var wrap = e.wraps();
                    if (!wrap && e.widest() > room) {
                        var shrink = room / e.widest();
                        if (shrink >= (e.words() ? 0.88 : 0.6) && e.fontPt() * shrink >= 5.5) { // words wrap; a number or a code is kept on its line while it stays readable
                            fits.put(key(r, c), new Fit(e.fontPt() * shrink, false));
                            continue;
                        }
                        wrap = true;
                        size = e.words() ? 1.0 : 0.9;
                        // a narrow column: smaller (not under 6 pt), so the text does not stand as a tall strip
                        while (size > 0.7 && e.fontPt() * (size - 0.05) >= 6 && e.widest() * size * 1.12 / room > 3) {
                            size -= 0.05;
                        }
                    }
                    if (!wrap) {
                        // a line of type higher than its row (a name in bold on a signature line): the row makes room for it
                        var tall = e.parts().length * e.fontPt() * 1.12 + 1 - height(r, mr == null ? r : mr.getLastRow());
                        if (tall > 0) {
                            grown.merge(mr == null ? r : Math.min(mr.getLastRow(), area.getLastRow()), tall, Math::max);
                        }
                        continue;
                    }
                    // no word is broken in two while a smaller size (not under 5 pt) keeps it whole
                    if (e.token() * size > room) {
                        size = Math.max(Math.min(size, room / e.token()), Math.min(size, Math.max(0.6, 5 / e.fontPt())));
                    }
                    var fontPt = e.fontPt() * size;
                    if (size < 1 || !e.wraps()) {
                        fits.put(key(r, c), new Fit(fontPt, true));
                    }
                    var count = 0;
                    for (var part : e.parts()) {
                        count += lines(part, e.font(), fontPt, room);
                    }
                    var need = count * fontPt * 1.12 + 1.5;
                    int last = mr == null ? r : Math.min(mr.getLastRow(), area.getLastRow());
                    var have = height(r, last);
                    if (need > have) {
                        grown.merge(last, need - have, Math::max);
                    }
                }
            }
        }

        /** A missing cell keeps the style of its row or column. */
        private XSSFCellStyle styleOf(int r, int c) {
            var row = sheet.getRow(r);
            if (row != null && row.isFormatted()) {
                return (XSSFCellStyle) row.getRowStyle();
            }
            var cs = sheet.getColumnStyle(c);
            return cs == null ? null : (XSSFCellStyle) cs;
        }

        private String text(Cell cell) {
            try {
                if (cell.getCellType() == CellType.FORMULA) {
                    return formatter.formatCellValue(cell, evaluator);
                }
                return formatter.formatCellValue(cell);
            } catch (RuntimeException e) {
                return cell.getCellType() == CellType.FORMULA ? "" : cell.toString();
            }
        }

        /** Borders of a cell, or of a merged region from its edge cells (Excel draws a region's border from them). */
        private String borders(int r, int c, CellRangeAddress mr) {
            int r0 = r;
            int r1 = r;
            int c0 = c;
            int c1 = c;
            if (mr != null) {
                r1 = mr.getLastRow();
                c1 = mr.getLastColumn();
            }
            var sb = new StringBuilder();
            side(sb, "top", r0, r0, c0, c1, Side.TOP);
            side(sb, "bottom", r1, r1, c0, c1, Side.BOTTOM);
            side(sb, "left", r0, r1, c0, c0, Side.LEFT);
            side(sb, "right", r0, r1, c1, c1, Side.RIGHT);
            return sb.toString();
        }

        private enum Side { TOP, BOTTOM, LEFT, RIGHT }

        /** One edge of a cell or region: a CSS border when the edge is drawn alike all along, else lines over the page. */
        private void side(StringBuilder sb, String name, int rFrom, int rTo, int cFrom, int cTo, Side side) {
            var parts = new ArrayList<String>();
            var at = new ArrayList<Integer>();
            for (int r = rFrom; r <= rTo; r++) {
                for (int c = cFrom; c <= cTo; c++) {
                    if (!colPt.containsKey(c) || sheet.getRow(r) != null && sheet.getRow(r).getZeroHeight()) {
                        continue;
                    }
                    parts.add(edge(r, c, side));
                    at.add(rFrom == rTo ? c : r);
                }
            }
            if (parts.isEmpty() || parts.stream().allMatch(String::isEmpty)) {
                return;
            }
            if (parts.stream().distinct().count() == 1) {
                sb.append("border-").append(name).append(':').append(parts.get(0)).append(';');
                return;
            }
            int start = 0;
            for (int i = 1; i <= parts.size(); i++) {
                if (i == parts.size() || !parts.get(i).equals(parts.get(start))) {
                    if (!parts.get(start).isEmpty()) {
                        lines.add(new Line(side, rFrom == rTo ? rFrom : at.get(start), rFrom == rTo ? at.get(start) : cFrom,
                                rFrom == rTo ? rFrom : at.get(i - 1), rFrom == rTo ? at.get(i - 1) : cFrom, parts.get(start)));
                    }
                    start = i;
                }
            }
        }

        /** The border a cell draws on one side, as CSS ("0.75pt solid #000"), or empty. */
        private String edge(int r, int c, Side side) {
            var row = sheet.getRow(r);
            var cell = row == null ? null : row.getCell(c);
            var st = cell == null ? styleOf(r, c) : (XSSFCellStyle) cell.getCellStyle();
            if (st == null) {
                return "";
            }
            var b = switch (side) {
                case TOP -> st.getBorderTop();
                case BOTTOM -> st.getBorderBottom();
                case LEFT -> st.getBorderLeft();
                case RIGHT -> st.getBorderRight();
            };
            if (b == BorderStyle.NONE) {
                return "";
            }
            var color = switch (side) {
                case TOP -> st.getTopBorderXSSFColor();
                case BOTTOM -> st.getBottomBorderXSSFColor();
                case LEFT -> st.getLeftBorderXSSFColor();
                case RIGHT -> st.getRightBorderXSSFColor();
            };
            return border(b) + " " + hex(color, "#000");
        }

        /** Part of a region's edge: rows r0..r1 and columns c0..c1 of the cells it runs along. */
        private record Line(Side side, int r0, int c0, int r1, int c1, String css) {
        }

        private void lines(StringBuilder sb, Map<Integer, Double> rowTop) {
            for (var l : lines) {
                var top = rowTop.get(l.r0());
                var last = rowTop.get(l.r1());
                if (top == null || last == null) {
                    continue;
                }
                var bottom = last + rowHeight.get(l.r1());
                var x0 = x(l.c0());
                var x1 = x(l.c1() + 1);
                switch (l.side()) {
                    case TOP, BOTTOM -> sb.append(String.format(Locale.ROOT, "<div class=\"xl-line\" style=\"left:%.2fpt;top:%.2fpt;width:%.2fpt;border-top:%s\"></div>",
                            x0, l.side() == Side.TOP ? top : bottom, x1 - x0, l.css()));
                    default -> sb.append(String.format(Locale.ROOT, "<div class=\"xl-line\" style=\"left:%.2fpt;top:%.2fpt;height:%.2fpt;border-left:%s\"></div>",
                            l.side() == Side.LEFT ? x0 : x1, top, bottom - top, l.css()));
                }
            }
        }

        private static String border(BorderStyle b) {
            return switch (b) {
                case HAIR -> "0.5pt solid";
                case DOTTED -> "0.75pt dotted";
                case DASHED, DASH_DOT, DASH_DOT_DOT -> "0.75pt dashed";
                case MEDIUM -> "1.5pt solid";
                case MEDIUM_DASHED, MEDIUM_DASH_DOT, MEDIUM_DASH_DOT_DOT, SLANTED_DASH_DOT -> "1.5pt dashed";
                case THICK -> "2.25pt solid";
                case DOUBLE -> "2.25pt double";
                default -> "0.75pt solid";
            };
        }

        /** One CSS class per cell style: font, alignment, wrapping, indent, rotation and shading. */
        private String styleClass(XSSFCellStyle st, boolean numeric) {
            var sb = new StringBuilder();
            var font = st.getFont();
            if (font != null) {
                fontCss(sb, font);
            }
            var h = st.getAlignment();
            var align = switch (h) {
                case CENTER, CENTER_SELECTION -> "center";
                case RIGHT -> "right";
                case JUSTIFY, DISTRIBUTED -> "justify";
                case LEFT, FILL -> "left";
                default -> numeric ? "right" : "left";
            };
            if (!align.equals("left")) {
                sb.append("text-align:").append(align).append(';');
            }
            var v = st.getVerticalAlignment();
            if (v == VerticalAlignment.TOP) {
                sb.append("vertical-align:top;");
            } else if (v == VerticalAlignment.CENTER || v == VerticalAlignment.JUSTIFY || v == VerticalAlignment.DISTRIBUTED) {
                sb.append("vertical-align:middle;");
            }
            if (st.getWrapText() || h == HorizontalAlignment.JUSTIFY || h == HorizontalAlignment.DISTRIBUTED) {
                sb.append("white-space:pre-wrap;overflow-wrap:break-word;");
            }
            if (st.getIndention() > 0) {
                sb.append(String.format(Locale.ROOT, "padding-left:%.2fpt;", st.getIndention() * 7.5 * scale));
            }
            var rot = st.getRotation();
            if (rot == 90) { // reads upwards
                sb.append("writing-mode:vertical-rl;transform:rotate(180deg);");
            } else if (rot == 180) { // reads downwards
                sb.append("writing-mode:vertical-rl;");
            } else if (rot == 255) { // stacked letters
                sb.append("writing-mode:vertical-rl;text-orientation:upright;");
            }
            if (st.getFillPattern() == FillPatternType.SOLID_FOREGROUND) {
                var fill = hex(st.getFillForegroundColorColor(), null);
                if (fill != null && !fill.equalsIgnoreCase("#ffffff")) {
                    sb.append("background:").append(fill).append(';');
                }
            }
            var decl = sb.toString();
            for (var e : css.entrySet()) {
                if (e.getValue().equals(decl)) {
                    return e.getKey();
                }
            }
            var name = CLASS_PREFIX + css.size();
            css.put(name, decl);
            return name;
        }

        private void fontCss(StringBuilder sb, XSSFFont font) {
            var family = font.getFontName();
            if (family != null && !family.isBlank()) {
                sb.append("font-family:'").append(family.replace("'", "")).append("',").append(fallback(family)).append(';');
            }
            sb.append(String.format(Locale.ROOT, "font-size:%.2fpt;", font.getFontHeightInPoints() * scale));
            if (font.getBold()) {
                sb.append("font-weight:bold;");
            }
            if (font.getItalic()) {
                sb.append("font-style:italic;");
            }
            var deco = new ArrayList<String>();
            if (font.getUnderline() != org.apache.poi.ss.usermodel.Font.U_NONE) {
                deco.add("underline");
            }
            if (font.getStrikeout()) {
                deco.add("line-through");
            }
            if (!deco.isEmpty()) {
                sb.append("text-decoration:").append(String.join(" ", deco)).append(';');
            }
            var color = hex(font.getXSSFColor(), null);
            if (color != null && !color.equalsIgnoreCase("#000000")) {
                sb.append("color:").append(color).append(';');
            }
        }

        /** Fonts the forms use, with metrics-compatible ones for a printer that lacks them. */
        private static String fallback(String family) {
            var f = family.toLowerCase(Locale.ROOT);
            if (f.contains("times")) {
                return "'Liberation Serif',serif";
            }
            if (f.contains("calibri")) {
                return "Carlito,Arial,sans-serif";
            }
            if (f.contains("cambria")) {
                return "Caladea,serif";
            }
            return "'Liberation Sans',Arial,sans-serif";
        }

        private static String hex(XSSFColor c, String dflt) {
            if (c == null || c.isAuto()) {
                return dflt;
            }
            var rgb = c.getRGBWithTint();
            if (rgb == null) {
                rgb = c.getRGB();
            }
            return rgb == null || rgb.length < 3 ? dflt : String.format("#%02x%02x%02x", rgb[rgb.length - 3] & 0xff, rgb[rgb.length - 2] & 0xff, rgb[rgb.length - 1] & 0xff);
        }

        /** Pictures (logos, seals) and drawn shapes (lines, boxes, text boxes) where the sheet anchors them. */
        private void pictures(StringBuilder sb, Map<Integer, Double> rowTop) {
            var drawing = sheet.getDrawingPatriarch();
            if (drawing == null) {
                return;
            }
            for (var shape : drawing.getShapes()) {
                if (!(shape.getAnchor() instanceof XSSFClientAnchor a)) {
                    continue;
                }
                var top = rowTop.get(a.getRow1());
                var bottom = rowTop.get(a.getRow2());
                if (top == null) {
                    continue;
                }
                var x0 = x(a.getCol1()) + a.getDx1() / (double) Units.EMU_PER_POINT * scale;
                var y0 = top + a.getDy1() / (double) Units.EMU_PER_POINT * scale;
                var x1 = x(a.getCol2()) + a.getDx2() / (double) Units.EMU_PER_POINT * scale;
                var y1 = (bottom == null ? top : bottom) + a.getDy2() / (double) Units.EMU_PER_POINT * scale;
                if (shape instanceof XSSFPicture pic) {
                    var data = pic.getPictureData();
                    sb.append(String.format(Locale.ROOT, "<img alt=\"\" style=\"left:%.2fpt;top:%.2fpt;width:%.2fpt;height:%.2fpt\" src=\"data:%s;base64,%s\">",
                            x0, y0, Math.max(x1 - x0, 1), Math.max(y1 - y0, 1), data.getMimeType(), Base64.getEncoder().encodeToString(data.getData())));
                } else if (shape instanceof XSSFSimpleShape sp) {
                    var props = sp.getCTShape().getSpPr();
                    var geom = props.isSetPrstGeom() ? props.getPrstGeom().getPrst().toString() : "rect";
                    var ln = props.isSetLn() ? props.getLn() : null;
                    var stroke = ln == null || ln.isSetNoFill() ? null : String.format(Locale.ROOT, "%.2fpt solid %s",
                            Math.max(ln.isSetW() && ln.getW() > 0 ? ln.getW() / (double) Units.EMU_PER_POINT : 0.75, 0.5),
                            ln.isSetSolidFill() && ln.getSolidFill().isSetSrgbClr() ? "#" + hexOf(ln.getSolidFill().getSrgbClr().getVal()) : "#000");
                    if (geom.equals("line") || geom.startsWith("straightConnector")) {
                        line(sb, props.isSetXfrm() && (props.getXfrm().getFlipH() ^ props.getXfrm().getFlipV()), x0, y0, x1, y1, stroke == null ? "0.75pt solid #000" : stroke);
                    } else {
                        box(sb, sp, x0, y0, x1, y1, stroke, props.isSetSolidFill() && props.getSolidFill().isSetSrgbClr() ? "#" + hexOf(props.getSolidFill().getSrgbClr().getVal())
                                : null);
                    }
                } else if (shape instanceof XSSFConnector cx) {
                    var props = cx.getCTConnector().getSpPr();
                    var ln = props.isSetLn() ? props.getLn() : null;
                    var w = ln != null && ln.isSetW() && ln.getW() > 0 ? ln.getW() / (double) Units.EMU_PER_POINT : 0.75;
                    line(sb, props.isSetXfrm() && (props.getXfrm().getFlipH() ^ props.getXfrm().getFlipV()), x0, y0, x1, y1,
                            String.format(Locale.ROOT, "%.2fpt solid #000", w));
                }
            }
        }

        private static String hexOf(byte[] rgb) {
            return rgb == null || rgb.length < 3 ? "000000" : String.format("%02x%02x%02x", rgb[0] & 0xff, rgb[1] & 0xff, rgb[2] & 0xff);
        }

        /** A drawn line: level or upright as a border, slanted as a drawing. */
        private static void line(StringBuilder sb, boolean flipped, double x0, double y0, double x1, double y1, String stroke) {
            if (Math.abs(y1 - y0) < 0.5) {
                sb.append(String.format(Locale.ROOT, "<div class=\"xl-line\" style=\"left:%.2fpt;top:%.2fpt;width:%.2fpt;border-top:%s\"></div>", x0, y0, x1 - x0, stroke));
            } else if (Math.abs(x1 - x0) < 0.5) {
                sb.append(String.format(Locale.ROOT, "<div class=\"xl-line\" style=\"left:%.2fpt;top:%.2fpt;height:%.2fpt;border-left:%s\"></div>", x0, y0, y1 - y0, stroke));
            } else {
                var w = stroke.split(" ")[0];
                sb.append(String.format(Locale.ROOT, "<svg class=\"xl-line\" style=\"left:%.2fpt;top:%.2fpt;overflow:visible\" width=\"%.2fpt\" height=\"%.2fpt\" "
                        + "viewBox=\"0 0 %.2f %.2f\"><line x1=\"0\" y1=\"%.2f\" x2=\"%.2f\" y2=\"%.2f\" stroke=\"#000\" stroke-width=\"%s\"/></svg>", x0, y0, x1 - x0,
                        y1 - y0, x1 - x0, y1 - y0, flipped ? y1 - y0 : 0, x1 - x0, flipped ? 0 : y1 - y0, w.replace("pt", "")));
            }
        }

        /** A box (a tick box, a frame) or a text box, with its text as the sheet sets it. */
        private void box(StringBuilder sb, XSSFSimpleShape sp, double x0, double y0, double x1, double y1, String stroke, String fill) {
            var style = new StringBuilder(String.format(Locale.ROOT, "left:%.2fpt;top:%.2fpt;width:%.2fpt;height:%.2fpt;box-sizing:border-box;", x0, y0, x1 - x0, y1 - y0));
            if (stroke != null) {
                style.append("border:").append(stroke).append(';');
            }
            if (fill != null && !fill.equalsIgnoreCase("#ffffff")) {
                style.append("background:").append(fill).append(';');
            }
            var text = new StringBuilder();
            var align = "left";
            var hasText = sp.getCTShape().getTxBody() != null;
            for (var para : hasText ? sp.getTextParagraphs() : List.<org.apache.poi.xssf.usermodel.XSSFTextParagraph>of()) {
                if (para.getTextAlign() == org.apache.poi.xssf.usermodel.TextAlign.CENTER) {
                    align = "center";
                } else if (para.getTextAlign() == org.apache.poi.xssf.usermodel.TextAlign.RIGHT) {
                    align = "right";
                }
                if (!text.isEmpty()) {
                    text.append("<br>");
                }
                for (var run : para.getTextRuns()) {
                    var t = run.getText();
                    if (t == null || t.isEmpty()) {
                        continue;
                    }
                    var css = new StringBuilder(String.format(Locale.ROOT, "font-size:%.2fpt;", (run.getFontSize() > 0 ? run.getFontSize() : 11) * scale));
                    if (run.isBold()) {
                        css.append("font-weight:bold;");
                    }
                    if (run.isItalic()) {
                        css.append("font-style:italic;");
                    }
                    if (run.getFontFamily() != null) {
                        css.append("font-family:'").append(run.getFontFamily().replace("'", "")).append("',").append(fallback(run.getFontFamily())).append(';');
                    }
                    text.append("<span style=\"").append(css).append("\">").append(escape(t)).append("</span>");
                }
            }
            var anchor = hasText ? sp.getVerticalAlignment() : null;
            var justify = anchor == VerticalAlignment.CENTER || anchor == null ? "center"
                    : anchor == VerticalAlignment.BOTTOM ? "flex-end" : "flex-start";
            style.append("display:flex;flex-direction:column;justify-content:").append(justify).append(";text-align:").append(align)
                    .append(";line-height:1.1;padding:1pt 2pt;overflow:hidden;font-family:Calibri,Carlito,Arial,sans-serif;");
            sb.append("<div class=\"xl-line\" style=\"").append(style).append("\">").append(text).append("</div>");
        }

        private double x(int col) {
            double x = 0;
            for (var c : cols) {
                if (c >= col) {
                    break;
                }
                x += colPt.get(c) * scale;
            }
            return x;
        }

        /** The sheet's printed header (above the form) or footer (below it), without Excel's codes. */
        private void header(StringBuilder sb, boolean top) {
            var hf = top ? sheet.getHeader() : sheet.getFooter();
            var parts = new String[] {clean(hf.getLeft()), clean(hf.getCenter()), clean(hf.getRight())};
            if (String.join("", parts).isBlank()) {
                return;
            }
            sb.append(String.format(Locale.ROOT, "<div style=\"display:flex;justify-content:space-between;font-size:%.2fpt;margin:%s\">", 9 * scale,
                    top ? "0 0 4pt" : "4pt 0 0"));
            for (var p : parts) {
                sb.append("<span>").append(escape(p)).append("</span>");
            }
            sb.append("</div>");
        }

        private static String clean(String s) {
            if (s == null) {
                return "";
            }
            return s.replaceAll("&\"[^\"]*\"", "").replaceAll("&[0-9]+", "").replaceAll("&[PNDTAFZGBIUESXY]", "").replace("&&", "&").trim();
        }
    }

    /** The printed width of a text in points, measured with the sheet's font or the nearest one installed. */
    static final class TextWidth {

        private static final java.awt.font.FontRenderContext CONTEXT = new java.awt.font.FontRenderContext(null, true, true);
        private static final java.util.Set<String> INSTALLED = installed();
        private static final Map<String, java.awt.Font> FONTS = new java.util.concurrent.ConcurrentHashMap<>();

        private static java.util.Set<String> installed() {
            try {
                return java.util.Set.of(java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
            } catch (RuntimeException | Error e) {
                return java.util.Set.of();
            }
        }

        static double of(String text, XSSFFont font, double pt) {
            return of(text, font == null || font.getFontName() == null ? "Calibri" : font.getFontName(), font != null && font.getBold(), pt);
        }

        static double of(String text, String name, boolean bold, double pt) {
            if (text.isEmpty()) {
                return 0;
            }
            var base = FONTS.computeIfAbsent(name + (bold ? "|b" : ""), k -> new java.awt.Font(family(name), bold ? java.awt.Font.BOLD : java.awt.Font.PLAIN, 100));
            try {
                return base.getStringBounds(text, CONTEXT).getWidth() * pt / 100 * 1.04; // a little over, as the reader's font may be wider
            } catch (RuntimeException | Error e) {
                return text.length() * pt * 0.55;
            }
        }

        private static String family(String name) {
            if (INSTALLED.contains(name)) {
                return name;
            }
            // the stand-ins a browser without the font prints with: the ones of the same widths first
            var n = name.toLowerCase(Locale.ROOT);
            var serif = n.matches(".*(times|serif|georgia|cambria|garamond|book).*") && !n.contains("sans");
            var like = n.contains("courier") || n.contains("mono") ? List.of("Liberation Mono", "Cousine", "Nimbus Mono PS", "DejaVu Sans Mono")
                    : serif ? List.of("Liberation Serif", "Tinos", "Nimbus Roman", "DejaVu Serif")
                    : n.contains("calibri") ? List.of("Carlito", "Liberation Sans", "Arimo", "Nimbus Sans", "DejaVu Sans")
                    : List.of("Liberation Sans", "Arimo", "Nimbus Sans", "DejaVu Sans", "Carlito");
            for (var f : like) {
                if (INSTALLED.contains(f)) {
                    return f;
                }
            }
            return serif ? java.awt.Font.SERIF : java.awt.Font.SANS_SERIF;
        }
    }

    /**
     * Makes the entries of a form printed over a fixed page (the BIR's own form) show whole. A box of such a form cannot
     * grow, so an entry longer than its box prints smaller, on one line while that stays readable, else on the lines the
     * box holds. A template marks such a box with {@code data-fit="width,height,size,font"}: the box and the size of its
     * type in millimetres, and its font (c for Courier, a for Arial).
     */
    static final class FitHtml {

        private static final java.util.regex.Pattern BOX = java.util.regex.Pattern
                .compile("<(td|span)\\b([^>]*?)\\sdata-fit=\"([0-9.]+),([0-9.]+),([0-9.]+),([ac])\"([^>]*)>([^<]*)</\\1>");
        private static final java.util.regex.Pattern STYLE = java.util.regex.Pattern.compile("style=\"([^\"]*)\"");
        private static final double PAD_MM = 2.0;
        private static final double MIN_MM = 1.3;

        private FitHtml() {
        }

        static String apply(String html) {
            if (html == null || !html.contains("data-fit=")) {
                return html;
            }
            var m = BOX.matcher(html);
            var out = new StringBuilder();
            while (m.find()) {
                var css = css(unescape(m.group(8)), Double.parseDouble(m.group(3)), Double.parseDouble(m.group(4)), Double.parseDouble(m.group(5)),
                        m.group(6).equals("c"));
                var attrs = m.group(2) + m.group(7);
                if (!css.isEmpty()) {
                    var st = STYLE.matcher(attrs);
                    attrs = st.find() ? st.replaceFirst(java.util.regex.Matcher.quoteReplacement("style=\"" + st.group(1) + ";" + css + "\""))
                            : attrs + " style=\"" + css + "\"";
                }
                m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement("<" + m.group(1) + attrs + ">" + m.group(8) + "</" + m.group(1) + ">"));
            }
            m.appendTail(out);
            return out.toString();
        }

        private static String css(String text, double w, double h, double size, boolean courier) {
            var room = Math.max(w - PAD_MM, 1);
            var width = mm(text, size, courier);
            if (text.isBlank() || width <= room) {
                return "";
            }
            var shrink = room / width;
            if (shrink >= 0.72) {
                return String.format(Locale.ROOT, "font-size:%.2fmm", size * shrink);
            }
            var s = size;
            while (s > MIN_MM && Math.ceil(mm(text, s, courier) * 1.15 / room) * s * 1.05 > h) {
                s *= 0.95;
            }
            return String.format(Locale.ROOT, "font-size:%.2fmm;line-height:1.05;white-space:normal;overflow-wrap:anywhere;overflow:visible", s);
        }

        private static double mm(String text, double sizeMm, boolean courier) {
            // Courier gives every letter six tenths of its size
            return courier ? text.length() * 0.6 * sizeMm * 1.02 : TextWidth.of(text, "Arial", false, sizeMm * 72 / 25.4) * 25.4 / 72;
        }

        private static String unescape(String s) {
            return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&").strip();
        }
    }

    static String escape(String s) {
        var sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            var ch = s.charAt(i);
            switch (ch) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\n' -> sb.append("<br>");
                case '\r' -> {
                }
                default -> sb.append(ch);
            }
        }
        return sb.toString();
    }
}
