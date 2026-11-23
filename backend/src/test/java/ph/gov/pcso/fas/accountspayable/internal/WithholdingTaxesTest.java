package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

/** Withholding computation from an approved table (TOR 11.3). Codes, rates and categories are synthetic. */
@Tag("TOR-11.3")
class WithholdingTaxesTest {

    static final String TABLE = """
            [{"code":"T1","name":"Synthetic 1%","rate":0.01,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS"]},
             {"code":"T5","name":"Synthetic 5%","rate":0.05,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS"]},
             {"code":"T2","name":"Synthetic 2%","rate":0.02,"base":"GROSS","rounding":"HALF_EVEN","categories":["SERVICES"]}]
            """;

    final ObjectMapper json = new ObjectMapper();

    @Test
    void computesEachTaxOfTheCategoryOnItsBase() {
        var taxes = WithholdingTaxes.compute(WithholdingTaxes.parse(TABLE, json), "GOODS", new BigDecimal("11200.00"));
        assertThat(taxes).extracting(WithholdingTaxes.Tax::code).containsExactly("T1", "T5");
        assertThat(taxes.get(0).base()).isEqualByComparingTo("10000.00");
        assertThat(taxes.get(0).amount()).isEqualByComparingTo("100.00");
        assertThat(taxes.get(1).amount()).isEqualByComparingTo("500.00");
    }

    @Test
    void usesTheTablesRounding() {
        var t = WithholdingTaxes.compute(WithholdingTaxes.parse(TABLE, json), "SERVICES", new BigDecimal("100.25"));
        assertThat(t).singleElement().satisfies(x -> assertThat(x.amount()).isEqualByComparingTo("2.00")); // 2.005 half-even
    }

    @Test
    void noCategoryOrNoMatchMeansNoTax() {
        var table = WithholdingTaxes.parse(TABLE, json);
        assertThat(WithholdingTaxes.compute(table, null, BigDecimal.TEN)).isEmpty();
        assertThat(WithholdingTaxes.compute(table, "EXEMPT", BigDecimal.TEN)).isEmpty();
    }

    @Test
    void incompleteEntriesAreRefused() {
        assertThatThrownBy(() -> WithholdingTaxes.parse("[{\"code\":\"X\",\"rate\":0.01,\"base\":\"NET_OF_VAT\",\"rounding\":\"HALF_UP\",\"categories\":[]}]", json))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> WithholdingTaxes.parse("not json", json)).isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void entryWithoutBaseOrRoundingIsRefusedNotThrown() {
        assertThatThrownBy(() -> WithholdingTaxes.parse("""
                [{"code":"X","rate":0.01,"categories":["C"]}]""", new com.fasterxml.jackson.databind.ObjectMapper()))
                .isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.RuleViolation.class).hasMessageContaining("incomplete");
    }
}
