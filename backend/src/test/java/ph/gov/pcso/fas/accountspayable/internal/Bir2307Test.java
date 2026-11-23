package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

/** The pure parts of BIR Form 2307: TIN groups, quarters, the agent setting and the tax table's form sections. */
class Bir2307Test {

    @Test
    void tinsPrintInTheirGroupsWithTheBranchCode() {
        assertThat(Bir2307Service.tin("123456789")).isEqualTo("123-456-789");
        assertThat(Bir2307Service.tin("12345678900000")).isEqualTo("123-456-789-00000");
        assertThat(Bir2307Service.tin("123-456-789-000")).isEqualTo("123-456-789-000");
        assertThat(Bir2307Service.tin("12345")).isEqualTo("12345"); // too short to group: shown as kept
        assertThat(Bir2307Service.tin(null)).isNull();
    }

    @Test
    void quartersRunThreeCalendarMonths() {
        assertThat(Bir2307Service.quarter(2026, 1)).containsExactly(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31));
        assertThat(Bir2307Service.quarter(2026, 4)).containsExactly(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31));
        assertThatThrownBy(() -> Bir2307Service.quarter(2026, 0)).isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void theAgentAndTheTaxTableAreCheckedBeforeApproval() {
        var v = new WithholdingConfigValidator(new ObjectMapper());
        assertThat(v.validate(Bir2307Service.AGENT_KEY, "{\"tin\":\"000111222000\",\"name\":\"PCSO\",\"address\":\"Mandaluyong\"}")).isEmpty();
        assertThat(v.validate(Bir2307Service.AGENT_KEY, "{\"tin\":\"0001\",\"name\":\"PCSO\",\"address\":\"x\"}")).hasSize(1);
        assertThat(v.validate(Bir2307Service.AGENT_KEY, "not json")).hasSize(1);
        var entry = "{\"code\":\"WC158\",\"rate\":0.01,\"base\":\"GROSS\",\"rounding\":\"HALF_UP\",\"categories\":[\"G\"]";
        assertThat(v.validate(VoucherService.TAX_KEY, "[" + entry + "}]")).isEmpty();
        assertThat(v.validate(VoucherService.TAX_KEY, "[" + entry + ",\"section\":\"BUSINESS\",\"atc\":\"WV010\"}]")).isEmpty();
        assertThat(v.validate(VoucherService.TAX_KEY, "[" + entry + ",\"section\":\"OTHER\"}]")).hasSize(1);
        var parsed = WithholdingTaxes.parse("[" + entry + ",\"atc\":\"WV010\"}]", new ObjectMapper()).getFirst();
        assertThat(parsed.atcOrCode()).isEqualTo("WV010");
        assertThat(parsed.sectionOrDefault()).isEqualTo("EXPANDED");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theTemplateGetsTheFormsBoxesAndItsBlankLines() {
        var f = Bir2307Documents.fields(sampleCertificate());
        assertThat(f).containsEntry("fromMonth", "07").containsEntry("fromDay", "01").containsEntry("fromYear", "26")
                .containsEntry("toMonth", "09").containsEntry("toDay", "30").containsEntry("payeeBranch", "00000");
        assertThat((java.util.List<java.util.Map<String, Object>>) f.get("payeeTin")).extracting(m -> m.get("part")).containsExactly("123", "456", "789");
        var expanded = (java.util.List<java.util.Map<String, Object>>) f.get("expanded");
        assertThat(expanded).hasSize(Bir2307Documents.EXPANDED_LINES);
        assertThat(expanded.getFirst()).containsEntry("atc", "WC-SAMPLE").containsEntry("month1", "5,600.00").containsEntry("month3", "");
        assertThat(expanded.getLast()).containsEntry("description", "");
        assertThat((java.util.List<?>) f.get("business")).hasSize(Bir2307Documents.BUSINESS_LINES);
        assertThat((java.util.Map<String, Object>) f.get("businessTotal")).containsEntry("total", ""); // nothing withheld: left blank
    }

    @Test
    void aCertificateIsReferencedByPayeeYearAndQuarter() {
        var docs = new Bir2307Documents(null);
        assertThatThrownBy(() -> docs.data(Bir2307Documents.TYPE, "not-a-certificate", java.util.Map.of())).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> docs.data(Bir2307Documents.TYPE, java.util.UUID.randomUUID() + ":2026", java.util.Map.of()))
                .isInstanceOf(Errors.NotFound.class);
    }

    private static Bir2307Service.Certificate sampleCertificate() {
        var z = java.math.BigDecimal.ZERO;
        var row = new Bir2307Service.Row("Goods (sample)", "WC-SAMPLE", new java.math.BigDecimal("5600.00"), new java.math.BigDecimal("3360.00"), z,
                new java.math.BigDecimal("8960.00"), new java.math.BigDecimal("80.00"));
        return new Bir2307Service.Certificate(2026, 3, LocalDate.of(2026, 7, 1), LocalDate.of(2026, 9, 30),
                new Bir2307Service.Party("123-456-789-00000", "Sample Supplies Trading", "Mandaluyong", "1550", null),
                new Bir2307Service.Party("000-000-000-00000", "PCSO", "Mandaluyong", "1550", null), java.util.List.of(row), row, java.util.List.of(),
                new Bir2307Service.Row("Total", null, z, z, z, z, z), "Signatory", "000-000-000-00000", "Chief Accountant", java.util.List.of(),
                java.util.List.of(), new Bir2307Service.Row("Total", null, z, z, z, z, z));
    }
}
