package ph.gov.pcso.fas.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** TOR 16.1: the late-payment penalty rule with optional fees; rules approved before fees existed still read. */
@Tag("TOR-16.1")
class PenaltyRuleFeesTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void aRuleWithoutFeesStillReads() {
        var r = BillingStatements.parseRule("{\"ratePerMonth\":0.02,\"graceDays\":5,\"revenueCode\":\"penalty\"}", json);
        assertThat(r.revenueCode()).isEqualTo("PENALTY");
        assertThat(r.fees()).isEmpty();
    }

    @Test
    void feesAreFixedAmountsOrRates() {
        var r = BillingStatements.parseRule("{\"ratePerMonth\":0.02,\"revenueCode\":\"PENALTY\",\"fees\":["
                + "{\"code\":\"notice_fee\",\"name\":\" Demand letter fee \",\"revenueCode\":\"fees\",\"amount\":250},"
                + "{\"code\":\"COLLECTION\",\"name\":\"Collection charge\",\"revenueCode\":\"FEES\",\"rate\":0.01}]}", json);
        assertThat(r.fees()).hasSize(2);
        assertThat(r.fees().getFirst().code()).isEqualTo("NOTICE_FEE");
        assertThat(r.fees().getFirst().name()).isEqualTo("Demand letter fee");
        assertThat(r.fees().getFirst().revenueCode()).isEqualTo("FEES");
        assertThat(r.fees().getFirst().amount()).isEqualByComparingTo("250");
        assertThat(r.fees().get(1).rate()).isEqualByComparingTo("0.01");
    }

    @Test
    void badFeesAreRefused() {
        var head = "{\"ratePerMonth\":0.02,\"revenueCode\":\"PENALTY\",\"fees\":[";
        assertThatThrownBy(() -> BillingStatements.parseRule(head + "{\"code\":\"A\",\"name\":\"A\",\"revenueCode\":\"FEES\",\"amount\":1,\"rate\":0.1}]}", json))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("either");
        assertThatThrownBy(() -> BillingStatements.parseRule(head + "{\"code\":\"A\",\"name\":\"A\",\"revenueCode\":\"FEES\"}]}", json))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BillingStatements.parseRule(head + "{\"code\":\"A\",\"name\":\"A\",\"revenueCode\":\"FEES\",\"amount\":1},"
                + "{\"code\":\"a\",\"name\":\"B\",\"revenueCode\":\"FEES\",\"amount\":2}]}", json)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("twice");
        assertThatThrownBy(() -> BillingStatements.parseRule(head + "{\"code\":\"PENALTY\",\"name\":\"A\",\"revenueCode\":\"FEES\",\"amount\":1}]}", json))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BillingStatements.parseRule(head + "{\"code\":\"A\",\"name\":\"A\",\"revenueCode\":\"FEES\",\"rate\":1.5}]}", json))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BillingStatements.parseRule(head + "{\"code\":\"A\",\"name\":\"A\",\"revenueCode\":\"FEES\",\"amount\":1.005}]}", json))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BillingStatements.parseRule(head + "{\"code\":\"A\",\"name\":\"\",\"revenueCode\":\"FEES\",\"amount\":1}]}", json))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void notJsonIsRefused() {
        assertThatThrownBy(() -> BillingStatements.parseRule("two percent", json)).isInstanceOf(IllegalArgumentException.class);
    }
}
