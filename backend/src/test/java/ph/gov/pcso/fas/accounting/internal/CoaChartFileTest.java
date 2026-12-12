package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.imports.ImportType;

/** The transcribed COA 2019 chart (docs/samples/coa-chart) is a well-formed ACCOUNTS import, and the demo loads the same file. */
class CoaChartFileTest {

    private static final Path DOCS = Path.of("../docs/samples/coa-chart/chart-of-accounts-2019.csv");
    private static final Path DEMO = Path.of("src/test/resources/localportal/chart-of-accounts-2019.csv");

    private static List<CSVRecord> rows(Path file) throws IOException {
        try (var csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
            return csv.getRecords();
        }
    }

    @Test
    void theDemoCopyIsTheDocumentedChart() throws IOException {
        assertThat(Files.readString(DEMO)).isEqualTo(Files.readString(DOCS));
    }

    @Test
    void everyRowFitsTheImportAndItsParentComesFirst() throws IOException {
        var rows = rows(DOCS);
        var header = new AccountImport(null, null).columns().stream().map(ImportType.Column::name).toList();
        assertThat(rows.getFirst().getParser().getHeaderNames()).containsExactlyElementsOf(header);
        Map<String, String> seen = new HashMap<>();
        var types = Map.of('1', "ASSET", '2', "LIABILITY", '3', "EQUITY", '4', "INCOME", '5', "EXPENSE");
        for (var r : rows) {
            var code = r.get("code");
            assertThat(code).as("code").matches("\\d{1}|\\d{3}|\\d{5}|\\d{8}");
            assertThat(seen).as("duplicate " + code).doesNotContainKey(code);
            assertThat(r.get("type")).as(code).isEqualTo(types.get(code.charAt(0)));
            assertThat(r.get("name")).as(code).isNotBlank();
            var parent = r.get("parent_code");
            if (code.length() == 1) {
                assertThat(parent).isEmpty();
            } else {
                assertThat(seen).as("parent of " + code).containsKey(parent);
                assertThat(code).startsWith(parent);
            }
            assertThat(r.get("postable")).as(code).isEqualTo(code.length() == 8 ? "Y" : "N");
            assertThat(r.get("control_account").equals("Y")).as(code).isEqualTo(!r.get("subledger_type").isEmpty());
            seen.put(code, r.get("name"));
        }
        assertThat(seen).hasSize(1332);
        assertThat(seen.keySet().stream().filter(c -> c.length() == 8).count()).isEqualTo(1140);
        // accounts PCSO's own operations rely on
        assertThat(seen).containsEntry("20101120", "Prizes Payable").containsEntry("40202300", "Income from Gaming Operations")
                .containsEntry("40401020", "Share from PAGCOR/PCSO").containsEntry("50214120", "Charity Expenses")
                .containsEntry("10404180", "Play/Bet Slips and Thermal Rolls Supplies Inventories");
        assertThat(Set.of("20101010", "10301260")).allMatch(seen::containsKey);
    }
}
