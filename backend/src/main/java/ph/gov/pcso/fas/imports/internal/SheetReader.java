package ph.gov.pcso.fas.imports.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** Reads the first sheet of an .xlsx, or a UTF-8 .csv, into a header row plus data rows of strings. */
final class SheetReader {

    record Sheet(List<String> header, List<List<String>> rows) {
    }

    private SheetReader() {
    }

    static Sheet csv(InputStream in) throws IOException {
        Reader reader = new InputStreamReader(skipBom(in), StandardCharsets.UTF_8);
        var format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).setTrim(true).get();
        var all = new ArrayList<List<String>>();
        try (var parser = format.parse(reader)) {
            for (var record : parser) {
                var cells = new ArrayList<String>(record.size());
                record.forEach(cells::add);
                if (cells.stream().anyMatch(c -> !c.isBlank())) {
                    all.add(cells);
                }
            }
        }
        return split(all);
    }

    /** Formulas are read as their cached results; dates are returned in ISO form; numbers without grouping. */
    static Sheet xlsx(InputStream in, int maxRows) throws IOException {
        var formatter = new DataFormatter();
        var all = new ArrayList<List<String>>();
        try (var workbook = new XSSFWorkbook(in)) {
            var sheet = workbook.getSheetAt(0);
            int width = 0;
            for (Row row : sheet) {
                if (all.size() > maxRows + 1) {
                    break; // the validator reports the overflow
                }
                if (row.getRowNum() == sheet.getFirstRowNum()) {
                    width = row.getLastCellNum();
                }
                var cells = new ArrayList<String>();
                for (int c = 0; c < Math.max(width, row.getLastCellNum()); c++) {
                    cells.add(text(row.getCell(c), formatter));
                }
                if (cells.stream().anyMatch(s -> !s.isBlank())) {
                    all.add(cells);
                }
            }
        }
        return split(all);
    }

    private static String text(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        var type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (type == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                return cell.getLocalDateTimeCellValue().toLocalDate().toString();
            }
            return new java.math.BigDecimal(Double.toString(cell.getNumericCellValue())).stripTrailingZeros().toPlainString();
        }
        if (type == CellType.STRING) {
            return cell.getStringCellValue();
        }
        if (type == CellType.BOOLEAN) {
            return Boolean.toString(cell.getBooleanCellValue());
        }
        return formatter.formatCellValue(cell);
    }

    private static Sheet split(List<List<String>> all) {
        if (all.isEmpty()) {
            return new Sheet(List.of(), List.of());
        }
        return new Sheet(all.get(0), all.subList(1, all.size()));
    }

    private static InputStream skipBom(InputStream in) throws IOException {
        var buffered = new java.io.BufferedInputStream(in);
        buffered.mark(3);
        var bom = buffered.readNBytes(3);
        if (!(bom.length == 3 && (bom[0] & 0xFF) == 0xEF && (bom[1] & 0xFF) == 0xBB && (bom[2] & 0xFF) == 0xBF)) {
            buffered.reset();
        }
        return buffered;
    }
}
