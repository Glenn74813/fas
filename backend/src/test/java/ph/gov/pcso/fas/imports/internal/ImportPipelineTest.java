package ph.gov.pcso.fas.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.imports.ImportType;

/** The standard upload pipeline's validation steps and file readers (MP §18, TOR 1.19, 27.5.7). Synthetic data. */
@Tag("MP-18-02")
@Tag("MP-18-03")
@Tag("MP-18-09")
class ImportPipelineTest {

    /** A small payments-like type: reference, amount, date; reference "EXISTING" counts as already imported. */
    static final ImportType TYPE = new ImportType() {
        public String code() { return "TEST"; }
        public String name() { return "Test"; }
        public String requiredPermission() { return "x"; }
        public List<Column> columns() {
            return List.of(new Column("ref", true, ColumnType.CODE, 10, ""),
                    new Column("amount", true, ColumnType.DECIMAL, 20, ""),
                    new Column("date", true, ColumnType.DATE, 10, ""),
                    new Column("note", false, ColumnType.TEXT, 5, ""));
        }
        public List<String> validate(Map<String, String> row, ValidationContext ctx) {
            return new BigDecimal(row.get("amount")).signum() <= 0 ? List.of("amount must be positive") : List.of();
        }
        public String duplicateKey(Map<String, String> row) { return row.get("ref"); }
        public boolean alreadyCommitted(String key) { return key.equals("EXISTING"); }
        public Optional<String> controlTotalColumn() { return Optional.of("amount"); }
        public void commit(List<Map<String, String>> rows, CommitContext ctx) { }
    };

    static ImportValidator.Result run(List<String> header, List<List<String>> rows, Integer declaredRows, String total) {
        return ImportValidator.validate(TYPE, header, rows, declaredRows, total == null ? null : new BigDecimal(total),
                LocalDate.of(2027, 1, 1), 1000);
    }

    static final List<String> HEADER = List.of("REF", " Amount ", "date", "note");

    @Nested
    class Validation {
        @Test
        void cleanFileIsSubmittableWithItsControlTotal() {
            var r = run(HEADER, List.of(List.of("a1", "1,000.50", "2027-01-05", ""), List.of("A2", "99.50", "2027-01-06", "x")),
                    2, "1100.00");
            assertThat(r.fileErrors()).isEmpty();
            assertThat(r.submittable()).isTrue();
            assertThat(r.controlTotal()).isEqualByComparingTo("1100.00");
            assertThat(r.rows().get(0).values()).containsEntry("ref", "A1").containsEntry("amount", "1000.50");
        }

        @Test
        void missingAndUnknownColumnsRejectTheWholeFile() {
            var r = run(List.of("ref", "amount", "colour"), List.of(List.of("A", "1", "")), null, null);
            assertThat(r.fileErrors()).anyMatch(e -> e.contains("\"date\" is missing")).anyMatch(e -> e.contains("Unknown column"));
            assertThat(r.submittable()).isFalse();
        }

        @Test
        void fieldErrorsAreReportedPerRowWithSpreadsheetRowNumbers() {
            var r = run(HEADER, List.of(List.of("", "abc", "05/01/2027", "toolong"), List.of("B", "-5", "2027-01-01", "")), null, null);
            var first = r.rows().get(0);
            assertThat(first.rowNo()).isEqualTo(2);
            assertThat(first.status()).isEqualTo(ImportValidator.RowStatus.INVALID);
            assertThat(first.errors()).anyMatch(e -> e.contains("ref is required")).anyMatch(e -> e.contains("amount is not a valid"))
                    .anyMatch(e -> e.contains("yyyy-mm-dd")).anyMatch(e -> e.contains("longer than 5"));
            assertThat(r.rows().get(1).errors()).containsExactly("amount must be positive");
            assertThat(r.submittable()).isFalse();
        }

        @Test
        void duplicatesWithinTheFileAndAgainstCommittedDataAreCaught() {
            var r = run(HEADER, List.of(List.of("A", "1", "2027-01-01", ""), List.of("a", "2", "2027-01-01", ""),
                    List.of("EXISTING", "3", "2027-01-01", "")), null, null);
            assertThat(r.rows()).extracting(ImportValidator.RowResult::status).containsExactly(
                    ImportValidator.RowStatus.VALID, ImportValidator.RowStatus.DUPLICATE, ImportValidator.RowStatus.DUPLICATE);
            assertThat(r.controlTotal()).isEqualByComparingTo("1");
        }

        @Test
        void declaredControlFiguresMustMatch() {
            var rows = List.of(List.of("A", "10", "2027-01-01", ""));
            assertThat(run(HEADER, rows, 2, null).fileErrors()).anyMatch(e -> e.contains("Declared 2 rows"));
            assertThat(run(HEADER, rows, 1, "10.01").fileErrors()).anyMatch(e -> e.contains("Control total mismatch"));
        }

        @Test
        void rowLimitIsEnforced() {
            var rows = new ArrayList<List<String>>();
            for (int i = 0; i < 3; i++) rows.add(List.of("R" + i, "1", "2027-01-01", ""));
            var r = ImportValidator.validate(TYPE, HEADER, rows, null, null, LocalDate.of(2027, 1, 1), 2);
            assertThat(r.fileErrors()).anyMatch(e -> e.contains("limit per upload is 2"));
        }
    }

    @Nested
    class Readers {
        @Test
        void csvWithBomQuotesAndBlankLines() throws Exception {
            var csv = "﻿ref,amount,date,note\n\"A,1\",\"1,000.00\",2027-01-01,\"say \"\"hi\"\"\"\n\n";
            var sheet = SheetReader.csv(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
            assertThat(sheet.header()).containsExactly("ref", "amount", "date", "note");
            assertThat(sheet.rows()).hasSize(1);
            assertThat(sheet.rows().get(0)).containsExactly("A,1", "1,000.00", "2027-01-01", "say \"hi\"");
        }

        @Test
        void xlsxDatesNumbersAndFormulas() throws Exception {
            var bytes = new ByteArrayOutputStream();
            try (var wb = new XSSFWorkbook()) {
                var s = wb.createSheet();
                var h = s.createRow(0);
                h.createCell(0).setCellValue("ref");
                h.createCell(1).setCellValue("amount");
                h.createCell(2).setCellValue("date");
                var r = s.createRow(1);
                r.createCell(0).setCellValue("A1");
                r.createCell(1).setCellFormula("1000.5+0.25");
                var dateCell = r.createCell(2);
                dateCell.setCellValue(LocalDate.of(2027, 3, 15));
                var style = wb.createCellStyle();
                style.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd/mm/yyyy"));
                dateCell.setCellStyle(style);
                wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
                wb.write(bytes);
            }
            var sheet = SheetReader.xlsx(new ByteArrayInputStream(bytes.toByteArray()), 100);
            assertThat(sheet.rows().get(0)).containsExactly("A1", "1000.75", "2027-03-15");
        }
    }

    @Test
    void csvReportsNeutralizeSpreadsheetFormulas() {
        assertThat(ImportService.neutralize("=HYPERLINK(\"x\")")).startsWith("'=");
        assertThat(ImportService.neutralize("-5")).isEqualTo("'-5");
        assertThat(ImportService.neutralize("Cebu")).isEqualTo("Cebu");
    }

    @Test
    void contextExposesEarlierKeysForInFileReferences() {
        var seen = new ArrayList<Set<String>>();
        var type = new ImportType() {
            public String code() { return "T2"; }
            public String name() { return "T2"; }
            public String requiredPermission() { return "x"; }
            public List<Column> columns() { return List.of(new Column("k", true, ColumnType.CODE, 5, "")); }
            public List<String> validate(Map<String, String> row, ValidationContext ctx) { seen.add(ctx.earlierKeys()); return List.of(); }
            public String duplicateKey(Map<String, String> row) { return row.get("k"); }
            public boolean alreadyCommitted(String key) { return false; }
            public void commit(List<Map<String, String>> rows, CommitContext ctx) { }
        };
        ImportValidator.validate(type, List.of("k"), List.of(List.of("A"), List.of("B")), null, null, LocalDate.now(), 10);
        assertThat(seen).containsExactly(Set.of(), Set.of("A"));
    }
}
