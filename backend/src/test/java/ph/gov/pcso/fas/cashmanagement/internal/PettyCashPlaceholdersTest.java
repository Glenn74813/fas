package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The petty cash placeholders (TOR 17; CL-115) pass their settings' own checks as they are, and say what PCSO must confirm. */
class PettyCashPlaceholdersTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void placeholdersAreValidValuesWithANote() {
        var all = new PettyCashPlaceholders().placeholders();
        assertThat(all).containsKeys(PettyCashRules.LIQUIDATION_KEY, PettyCashRules.KEY);
        var validator = new PettyCashRulesValidator(json);
        all.forEach((key, p) -> {
            assertThat(p.note()).as(key).contains("PLACEHOLDER");
            assertThat(validator.supports(key)).as(key).isTrue();
            assertThat(validator.validate(key, p.value())).as(key).isEmpty();
        });
        var l = PettyCashRules.parseLiquidation(all.get(PettyCashRules.LIQUIDATION_KEY).value(), json);
        assertThat(l.liquidateWithinDays()).isEqualTo(5);
        assertThat(l.allowsAdvances()).isTrue();
        assertThat(l.certificationLimit()).isEqualByComparingTo("300.00");
        assertThat(l.replenishAtPercent()).isEqualByComparingTo("25"); // GAM Sec. 35: replenished at 75% disbursed
        assertThat(all.get(PettyCashRules.LIQUIDATION_KEY).note()).contains("GAM", "PD 1445", "COA Circular 2017-001");
        assertThat(PettyCashRules.Liquidation.NONE.certificationLimit()).isEqualByComparingTo("300.00");
        assertThat(validator.validate(PettyCashRules.LIQUIDATION_KEY, "{\"replenishAtPercent\":120}")).isNotEmpty();
        assertThat(validator.validate(PettyCashRules.LIQUIDATION_KEY, "{\"liquidateWithinDays\":0}")).isNotEmpty();
        assertThat(PettyCashRules.Liquidation.NONE.tolerance()).isZero();
    }
}
