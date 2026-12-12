package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

/** The built-in legal defaults of the payables tax settings (TOR 11.2-11.8) parse, validate and compute as the law reads. */
@Tag("TOR-11.3")
@Tag("TOR-11.4")
@Tag("TOR-11.5")
@Tag("TOR-11.8")
class TaxDefaultsTest {

    final ObjectMapper json = new ObjectMapper();

    @Test
    void goodsFromAVatSupplierWithhold1PercentEwtAnd5PercentVatOnTheNetOfVat() {
        var table = WithholdingTaxes.parse(TaxDefaults.WITHHOLDING_TABLE, json);
        var taxes = WithholdingTaxes.compute(table, "GOODS", "VAT", new BigDecimal("112000.00"));
        assertThat(taxes).extracting(WithholdingTaxes.Tax::code).containsExactly("WC158", "WV010");
        assertThat(taxes).extracting(WithholdingTaxes.Tax::amount).containsExactly(new BigDecimal("1000.00"), new BigDecimal("5000.00"));
    }

    @Test
    void servicesFromANonVatSupplierWithhold2PercentOnTheGrossAnd3PercentPercentageTax() {
        var table = WithholdingTaxes.parse(TaxDefaults.WITHHOLDING_TABLE, json);
        var taxes = WithholdingTaxes.compute(table, "SERVICES", "NON_VAT", new BigDecimal("50000.00"));
        assertThat(taxes).extracting(WithholdingTaxes.Tax::code).containsExactly("WC160", "WB080");
        assertThat(taxes).extracting(WithholdingTaxes.Tax::amount).containsExactly(new BigDecimal("1000.00"), new BigDecimal("1500.00"));
    }

    @Test
    void professionalFeesAndRentalsFollowRr11Of2018() {
        var table = WithholdingTaxes.parse(TaxDefaults.WITHHOLDING_TABLE, json);
        assertThat(WithholdingTaxes.compute(table, "PROF_JUR_HIGH", "VAT", new BigDecimal("112000.00"))).extracting(WithholdingTaxes.Tax::amount)
                .containsExactly(new BigDecimal("15000.00"), new BigDecimal("5000.00"));
        assertThat(WithholdingTaxes.compute(table, "PROF_IND", "EXEMPT", new BigDecimal("10000.00"))).extracting(WithholdingTaxes.Tax::amount)
                .containsExactly(new BigDecimal("500.00"));
        assertThat(WithholdingTaxes.compute(table, "RENTAL", "NON_VAT", new BigDecimal("20000.00"))).extracting(WithholdingTaxes.Tax::code)
                .containsExactly("WC100", "WB080");
    }

    @Test
    void dstIsTwentyCentavosPerPesoOrFractionOfTheTicket() {
        var rate = new BigDecimal("0.20");
        assertThat(TaxComputationService.dstPerTicket(rate, BigDecimal.ONE, new BigDecimal("20"))).isEqualByComparingTo("4.00");
        assertThat(TaxComputationService.dstPerTicket(rate, BigDecimal.ONE, new BigDecimal("0.50"))).isEqualByComparingTo("0.20");
        assertThat(TaxComputationService.dstPerTicket(rate, BigDecimal.ONE, new BigDecimal("12.50"))).isEqualByComparingTo("2.60");
    }

    @Test
    void theDefaultDstLguAndAgencySettingsAreValidAndBadOnesAreRefused() {
        assertThat(TaxDefaults.dst(json, TaxDefaults.DST_DEFAULT).ticketPrices()).containsKey("LOTTO");
        var lgu = TaxDefaults.lgu(json, TaxDefaults.LGU_DEFAULT);
        assertThat(lgu.rules().get(0).rate("CITY")).isEqualByComparingTo("0.05");
        assertThat(lgu.rules().get(0).rate("PROVINCE_OF_MUNICIPALITY")).isEqualByComparingTo("0.02");
        assertThat(TaxDefaults.agencies(json, TaxDefaults.REMITTANCE_DEFAULT)).extracting(TaxDefaults.Agency::code)
                .contains("BIR", "GSIS", "PAGIBIG", "PHILHEALTH", "SSS", "LGU");
        assertThatThrownBy(() -> TaxDefaults.lgu(json, "{\"base\":\"NET_SHARE\",\"fund\":\"CHARITY\",\"expenseAccount\":\"1\",\"rules\":[{\"productLines\":[\"LOTTO\"],\"city\":1.5}]}"))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> TaxDefaults.agencies(json, "[{\"code\":\"X\",\"name\":\"X\",\"accounts\":[\"1\"],\"columns\":[\"salary\"]}]"))
                .isInstanceOf(Errors.RuleViolation.class);
        var validator = new TaxSettingsValidator(json);
        assertThat(validator.validate(TaxDefaults.FUND_PREFIX_KEY, "{\"CHARITY\":\"CF\"}")).isEmpty();
        assertThat(validator.validate(TaxDefaults.FUND_PREFIX_KEY, "{\"CHARITY\":\"c-f\"}")).isNotEmpty();
    }
}
