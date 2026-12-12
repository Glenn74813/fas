package ph.gov.pcso.fas.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Every billing placeholder would pass its setting's own checks if a maker proposed it as it is, and each says what PCSO must confirm. */
class BillingPlaceholdersTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void placeholdersAreValidValuesWithANote() {
        var all = new BillingPlaceholders().placeholders();
        assertThat(all).containsKeys(BillingStatements.PENALTY_KEY, Bill.COLLECTION_KEY, Bill.PRIORITY_KEY, Bill.TAX_KEY, Bill.SELLER_KEY, Bill.REALTIME_KEY);
        var bills = new BillConfigValidator(json, null, null);
        var penalty = new LatePaymentPenaltyValidator(json);
        all.forEach((key, p) -> {
            assertThat(p.note()).as(key).isNotBlank();
            if (penalty.supports(key)) {
                assertThat(penalty.validate(key, p.value())).as(key).isEmpty();
            } else if (bills.supports(key) && !key.equals(Bill.REALTIME_KEY)) {
                assertThat(bills.validate(key, p.value())).as(key).isEmpty();
            }
        });
        var rule = BillingStatements.parseRule(all.get(BillingStatements.PENALTY_KEY).value(), json);
        assertThat(rule.ratePerMonth()).isEqualByComparingTo("0.005"); // 6% a year, BSP MB Circular 799
        assertThat(rule.fees()).isEmpty();
        assertThat(new BillingPlaceholders().inForceUntilApproved()).isTrue();
        all.values().forEach(p -> assertThat(p.note()).contains("Placeholder"));
    }
}
