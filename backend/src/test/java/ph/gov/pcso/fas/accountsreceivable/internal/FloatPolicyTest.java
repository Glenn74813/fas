package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Increment 183: the float and Not-on-Us definitions (demo placeholder) and the report's arithmetic. */
class FloatPolicyTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void placeholderIsValidAndFallsBackForOtherModes() {
        var problems = new ArrayList<String>();
        var p = FloatPolicy.parse(FloatPolicy.PLACEHOLDER, mapper, problems, null, null);
        assertThat(problems).isEmpty();
        assertThat(p.placeholder()).isTrue();
        assertThat(p.channel("check").clearingDays()).isEqualTo(1);
        assertThat(p.channel("instapay").onUs()).isEqualTo("OTHER_BANK");
        assertThat(p.channel("GCASH").paymentMode()).isEqualTo("*");
        assertThat(p.ageing()).containsExactly(1, 2, 5);
    }

    @Test
    void refusesBadDefinitions() {
        var problems = new ArrayList<String>();
        assertThat(FloatPolicy.parse("""
                {"basis":"x","ageing":[3,2],"channels":[{"paymentMode":"A","name":"A","instrument":"GOLD","onUs":"X","clearingDays":40},
                {"paymentMode":"a","name":"Again","instrument":"CASH","onUs":"DEPOSITORY"}]}""", mapper, problems, null, null)).isNull();
        assertThat(problems).anyMatch(s -> s.contains("smallest up")).anyMatch(s -> s.contains("instrument")).anyMatch(s -> s.contains("depository bank"))
                .anyMatch(s -> s.contains("0 to 30")).anyMatch(s -> s.contains("listed twice"));
        problems.clear();
        assertThat(FloatPolicy.parse("not json", mapper, problems, null, null)).isNull();
        assertThat(problems).hasSize(1);
    }

    @Test
    void bankingDaysSkipWeekends() {
        var friday = LocalDate.of(2026, 12, 11);
        assertThat(friday.getDayOfWeek()).isEqualTo(DayOfWeek.FRIDAY);
        java.util.function.Predicate<LocalDate> weekdays = d -> d.getDayOfWeek().getValue() <= 5;
        assertThat(FloatPolicy.plusBankingDays(friday, 0, weekdays)).isEqualTo(friday);
        assertThat(FloatPolicy.plusBankingDays(friday, 1, weekdays)).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(FloatPolicy.plusBankingDays(friday, 1, weekdays.and(d -> !d.equals(LocalDate.of(2026, 12, 14))))).isEqualTo(LocalDate.of(2026, 12, 15));
    }

    @Test
    void ageingAndBankNames() {
        assertThat(FloatNotOnUsReport.ageingLabels(List.of(1, 2, 5))).containsExactly("0–1 day", "2 days", "3–5 days", "Over 5 days");
        assertThat(FloatNotOnUsReport.ageingLabels(List.of(0, 7))).containsExactly("0 days", "1–7 days", "Over 7 days");
        assertThat(FloatNotOnUsReport.bucket(0, List.of(1, 2, 5))).isZero();
        assertThat(FloatNotOnUsReport.bucket(5, List.of(1, 2, 5))).isEqualTo(2);
        assertThat(FloatNotOnUsReport.bucket(6, List.of(1, 2, 5))).isEqualTo(3);
        assertThat(FloatNotOnUsReport.sameBank("BDO Unibank, Inc.", "bdo unibank inc")).isTrue();
        assertThat(FloatNotOnUsReport.sameBank("Land Bank", "LANDBANK")).isTrue();
        assertThat(FloatNotOnUsReport.sameBank("SYNTHETIC BANK, Inc.", "Synthetic Bank")).isTrue();
        assertThat(FloatNotOnUsReport.sameBank("Bank of Commerce", "Bank of Co")).isFalse();
        assertThat(FloatNotOnUsReport.sameBank("Land Bank", "DBP")).isFalse();
    }
}
