package ph.gov.pcso.fas.checkmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Increment 132: the placeholder bank file layouts are complete, labelled and read back what they write (TOR 15.14,
 * 15.15, 15.19), and each is documented field by field in docs/technical/bank-file-layouts.md.
 */
@Tag("TOR-15.14")
@Tag("TOR-15.15")
@Tag("TOR-15.19")
class PlaceholderLayoutsTest {

    private final ObjectMapper json = new ObjectMapper();
    private static final LocalDate D = LocalDate.of(2026, 12, 11);

    @Test
    void everyPlaceholderIsLabelledValidAndDocumented() throws Exception {
        var all = PlaceholderLayouts.all();
        assertThat(all).extracting(PlaceholderLayouts.Placeholder::kind).filteredOn("POSITIVE_PAY"::equals).hasSizeGreaterThanOrEqualTo(2);
        assertThat(all).extracting(PlaceholderLayouts.Placeholder::kind).filteredOn("STATEMENT"::equals).hasSizeGreaterThanOrEqualTo(2);
        assertThat(all).extracting(PlaceholderLayouts.Placeholder::kind).contains("CHECK_STOCK");
        assertThat(all).filteredOn(p -> p.kind().equals("POSITIVE_PAY")).extracting(PlaceholderLayouts.Placeholder::format).contains("CSV", "FIXED");
        assertThat(all).filteredOn(p -> p.kind().equals("STATEMENT")).extracting(PlaceholderLayouts.Placeholder::format).contains("CSV", "MT940");
        Path doc = null;
        for (var p : new Path[] {Path.of("../docs/technical/bank-file-layouts.md"), Path.of("docs/technical/bank-file-layouts.md")}) {
            if (Files.exists(p)) {
                doc = p;
            }
        }
        assertThat(doc).as("docs/technical/bank-file-layouts.md").isNotNull();
        var text = Files.readString(doc);
        for (var p : all) {
            assertThat(json.readTree(p.layout()).path("label").asText()).startsWith(PlaceholderLayouts.LABEL + " " + p.code());
            assertThat(text).contains("## " + p.code());
            switch (p.kind()) {
                case "POSITIVE_PAY" -> assertThat(BankFileLayouts.problems(BankFileLayouts.positivePay(p.layout(), json))).isEmpty();
                case "STATEMENT" -> BankFileLayouts.statement(p.layout(), json);
                default -> assertThat(p.layout()).contains("micr");
            }
        }
        assertThat(PlaceholderLayouts.CHECK_STOCK).startsWith(PlaceholderLayouts.LABEL).hasSizeLessThanOrEqualTo(200);
    }

    @Test
    void theFixedWidthPositivePayReadsBackWhatItWrites() {
        var l = BankFileLayouts.positivePay(BankFileLayouts.PLACEHOLDER_POSITIVE_PAY_FIXED, json);
        var items = List.of(new BankFileLayouts.Item("ISSUE", "000123", D, new BigDecimal("12345.60"), "Juan dela Cruz"),
                new BankFileLayouts.Item("VOID", "000124", D.minusDays(2), new BigDecimal("500.00"), "Sample Payee, Inc."));
        var text = BankFileLayouts.render(l, "1234567890", items);
        var lines = text.split("\r\n");
        assertThat(lines).hasSize(3);
        assertThat(lines[0]).hasSize(84).startsWith("001234567890    000123202612110000001234560IJuan dela Cruz");
        assertThat(lines[1]).hasSize(84).contains("V" + "Sample Payee, Inc.");
        assertThat(lines[2]).isEqualTo("TRL0000002" + "000000001234560");
        var back = BankFileLayouts.parse(l, text);
        assertThat(back).extracting(BankFileLayouts.Item::checkNo).containsExactly("000123", "000124");
        assertThat(back).extracting(BankFileLayouts.Item::action).containsExactly("ISSUE", "VOID");
        assertThat(back.get(0).amount()).isEqualByComparingTo("12345.60");
        assertThat(back.get(1).payee()).isEqualTo("Sample Payee, Inc.");
        // a record one character short, or a wrong trailer total, is refused
        assertThatThrownBy(() -> BankFileLayouts.parse(l, text.replace("Juan dela Cruz ", "Juan dela Cruz"))).hasMessageContaining("characters");
        assertThatThrownBy(() -> BankFileLayouts.parse(l, text.replace("000000001234560", "000000001234561"))).hasMessageContaining("trailer total");
    }

    @Test
    void theMt940StyleStatementConvertsToTheStatementUploadAndChecksTheClosingBalance() {
        var l = BankFileLayouts.statement(BankFileLayouts.PLACEHOLDER_STATEMENT_MT940, json);
        var lines = List.of(new BankFileLayouts.StatementLine(D, "SIM000001", "Check encashed", "000123", new BigDecimal("12345.60"), null),
                new BankFileLayouts.StatementLine(D.plusDays(1), "SIM000002", "Deposit, collections", null, null, new BigDecimal("1000.00")));
        var text = BankFileLayouts.writeStatement(l, "000123450005", new BigDecimal("1000000.00"), lines);
        assertThat(text).contains(":25:000123450005").contains(":60F:C261211PHP1000000,00").contains(":61:261211D12345,60NCHK000123//SIM000001")
                .contains(":86:Check encashed").contains(":61:261212C1000,00NTRFNONREF//SIM000002").contains(":62F:C261212PHP988654,40");
        var upload = BankFileLayouts.convertStatement(l, "HO-PRZ-01", text).split("\r\n");
        assertThat(upload).hasSize(3);
        assertThat(upload[1]).isEqualTo("HO-PRZ-01,2026-12-11,SIM000001,Check encashed,000123,12345.60,,987654.40,1000000.00,");
        assertThat(upload[2]).isEqualTo("HO-PRZ-01,2026-12-12,SIM000002,\"Deposit, collections\",,,1000.00,988654.40,,988654.40");
        assertThatThrownBy(() -> BankFileLayouts.convertStatement(l, "HO-PRZ-01", text.replace(":62F:C261212PHP988654,40", ":62F:C261212PHP988654,41")))
                .hasMessageContaining("closing balance");
        assertThatThrownBy(() -> BankFileLayouts.convertStatement(l, "HO-PRZ-01", text.replace(":60F:", ":XXX:"))).hasMessageContaining("opening balance");
    }

    @Test
    void theCsvPlaceholdersStillRoundTrip() {
        var st = BankFileLayouts.statement(BankFileLayouts.DEMO_STATEMENT, json);
        var text = BankFileLayouts.writeStatement(st, new BigDecimal("5000.00"),
                List.of(new BankFileLayouts.StatementLine(D, "B1", "Check", "000001", new BigDecimal("100.00"), null)));
        assertThat(BankFileLayouts.convertStatement(st, "X", text)).contains("X,2026-12-11,B1,Check,000001,100.00,,4900.00,5000.00,4900.00");
        var pp = BankFileLayouts.positivePay(BankFileLayouts.DEMO_POSITIVE_PAY, json);
        var items = List.of(new BankFileLayouts.Item("ISSUE", "000001", D, new BigDecimal("100.00"), "Payee"));
        assertThat(BankFileLayouts.parse(pp, BankFileLayouts.render(pp, "1", items))).hasSize(1);
    }
}
