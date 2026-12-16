package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("TOR-25.1.5")
@Tag("TOR-25.1.6")
class RemittanceSplitTest {

    private static final LocalDate D1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 10, 2);

    // Day 1: 550 prize, 300 charity, 150 operating; day 2: 55 prize. Synthetic amounts.
    private final List<RemittanceSplit.OpenItem> items = List.of(
            new RemittanceSplit.OpenItem(1, D1, "PRIZE", new BigDecimal("550.00")),
            new RemittanceSplit.OpenItem(2, D1, "CHARITY", new BigDecimal("300.00")),
            new RemittanceSplit.OpenItem(3, D1, "OPERATING", new BigDecimal("150.00")),
            new RemittanceSplit.OpenItem(4, D2, "PRIZE", new BigDecimal("55.00")));

    private RemittanceSplit.Rule rule(String shortMethod) {
        return new RemittanceSplit.Rule(shortMethod, List.of("OPERATING", "CHARITY", "PRIZE"), "AGENT_CREDIT", "OPERATING");
    }

    private static BigDecimal total(RemittanceSplit.Result r) {
        return r.applied().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void exactRemittanceClearsEverythingWithoutARule() {
        var r = RemittanceSplit.split(items, new BigDecimal("1055.00"), null);
        assertThat(r.outcome()).isEqualTo("EXACT");
        assertThat(r.applied()).containsOnlyKeys(1L, 2L, 3L, 4L);
        assertThat(total(r)).isEqualByComparingTo("1055.00");
    }

    @Test
    void shortOrExcessNeedsTheApprovedRule() {
        assertThatThrownBy(() -> RemittanceSplit.split(items, new BigDecimal("1000.00"), null)).isInstanceOf(RemittanceSplit.NeedsRule.class);
        assertThatThrownBy(() -> RemittanceSplit.split(items, new BigDecimal("2000.00"), null)).isInstanceOf(RemittanceSplit.NeedsRule.class);
        assertThatThrownBy(() -> RemittanceSplit.split(List.of(), new BigDecimal("5.00"), null)).isInstanceOf(RemittanceSplit.NeedsRule.class);
    }

    @Test
    void proRataNeverOverpaysAnItemAndAddsUp() {
        var r = RemittanceSplit.split(items, new BigDecimal("333.33"), rule("PRO_RATA"));
        assertThat(r.outcome()).isEqualTo("SHORT");
        assertThat(total(r)).isEqualByComparingTo("333.33");
        items.forEach(i -> assertThat(r.applied().getOrDefault(i.id(), BigDecimal.ZERO)).isLessThanOrEqualTo(i.open()));
        assertThat(r.applied().get(1L)).isBetween(new BigDecimal("173.75"), new BigDecimal("173.78"));
    }

    @Test
    void oldestFirstAndFundPriority() {
        var oldest = RemittanceSplit.split(items, new BigDecimal("900.00"), rule("OLDEST_FIRST"));
        assertThat(oldest.applied()).containsOnlyKeys(1L, 2L, 3L);
        assertThat(oldest.applied().get(3L)).isEqualByComparingTo("50.00");
        var priority = RemittanceSplit.split(items, new BigDecimal("500.00"), rule("FUND_PRIORITY"));
        assertThat(priority.applied().keySet()).containsExactly(3L, 2L, 1L);
        assertThat(priority.applied().get(1L)).isEqualByComparingTo("50.00");
    }

    @Test
    void excessIsKeptAsAgentCredit() {
        var r = RemittanceSplit.split(items, new BigDecimal("1100.00"), rule("PRO_RATA"));
        assertThat(r.outcome()).isEqualTo("EXCESS");
        assertThat(r.excess()).isEqualByComparingTo("45.00");
        assertThat(total(r)).isEqualByComparingTo("1055.00");
    }

    @Test
    void parsesAndChecksTheRule() {
        var problems = new ArrayList<String>();
        var rule = RemittanceSplit.parse("""
                {"short":"FUND_PRIORITY","fundPriority":["PRIZE"],"excess":"AGENT_CREDIT","excessFund":"OPERATING"}""", new ObjectMapper(), problems);
        assertThat(problems).isEmpty();
        assertThat(rule.fundPriority()).containsExactly("PRIZE");
        RemittanceSplit.parse("""
                {"short":"FUND_PRIORITY","excess":"REFUND"}""", new ObjectMapper(), problems);
        assertThat(problems).hasSize(3);
    }

    @Test
    void missingMethodIsReportedNotThrown() {
        var problems = new ArrayList<String>();
        RemittanceSplit.parse("{}", new ObjectMapper(), problems);
        assertThat(problems).anyMatch(p -> p.startsWith("short must be"));
    }

    // --- Increment 182: the demo rule (TOR 25.1.6) ---

    private static final RemittanceSplit.Rule DEMO = new RemittanceSplit.Rule("OLDEST_DRAW_PRO_RATA", List.of(), "LATER_DUES_THEN_CREDIT",
            "OPERATING", "REFUND", "Demo", "Demo basis");

    @Test
    void oldestDrawIsPaidFirstAndThePartlyPaidDayIsSharedProRata() {
        // day 1 (1,000) is paid in full only from 1,000.00; 500.00 pays day 1 pro rata: 275 / 150 / 75, day 2 nothing
        var r = RemittanceSplit.split(items, new BigDecimal("500.00"), DEMO);
        assertThat(r.outcome()).isEqualTo("SHORT");
        assertThat(r.applied()).containsOnlyKeys(1L, 2L, 3L);
        assertThat(r.applied().get(1L)).isEqualByComparingTo("275.00");
        assertThat(r.applied().get(2L)).isEqualByComparingTo("150.00");
        assertThat(r.applied().get(3L)).isEqualByComparingTo("75.00");
        // 1,030.00 pays day 1 in full and 30 of day 2
        var r2 = RemittanceSplit.split(items, new BigDecimal("1030.00"), DEMO);
        assertThat(r2.applied().get(3L)).isEqualByComparingTo("150.00");
        assertThat(r2.applied().get(4L)).isEqualByComparingTo("30.00");
        assertThat(total(r2)).isEqualByComparingTo("1030.00");
    }

    @Test
    void excessGoesToLaterDuesOldestFirstThenCredit() {
        var later = List.of(new RemittanceSplit.OpenItem(5, D2.plusDays(1), "PRIZE", new BigDecimal("40.00")),
                new RemittanceSplit.OpenItem(6, D2.plusDays(1), "CHARITY", new BigDecimal("20.00")),
                new RemittanceSplit.OpenItem(7, D2.plusDays(2), "PRIZE", new BigDecimal("100.00")));
        // 1,055 due; 1,145 remitted: 90 over pays the next day (60) and 30 of the day after; nothing is left
        var r = RemittanceSplit.split(items, later, new BigDecimal("1145.00"), DEMO);
        assertThat(r.outcome()).isEqualTo("EXCESS");
        assertThat(r.due()).isEqualByComparingTo("1055.00");
        assertThat(r.applied().get(5L)).isEqualByComparingTo("40.00");
        assertThat(r.applied().get(7L)).isEqualByComparingTo("30.00");
        assertThat(r.excess()).isZero();
        // with more than every later due, the rest is the excess left over (credit or refund)
        var r2 = RemittanceSplit.split(items, later, new BigDecimal("1300.00"), DEMO);
        assertThat(r2.excess()).isEqualByComparingTo("85.00");
        // a rule that keeps the excess whole ignores the later dues
        var keep = RemittanceSplit.split(items, later, new BigDecimal("1145.00"), rule("PRO_RATA"));
        assertThat(keep.excess()).isEqualByComparingTo("90.00");
        assertThat(keep.applied()).doesNotContainKeys(5L, 6L, 7L);
    }

    @Test
    void parsesTheDemoRule() {
        var problems = new ArrayList<String>();
        var rule = RemittanceSplit.parse(ArConfigSchemas.DEFAULT_REMITTANCE_RULE, new ObjectMapper(), problems);
        assertThat(problems).isEmpty();
        assertThat(rule.shortMethod()).isEqualTo("OLDEST_DRAW_PRO_RATA");
        assertThat(rule.excessToLaterDues()).isTrue();
        assertThat(rule.refundIfInactive()).isTrue();
        assertThat(rule.name()).contains("(demo)");
        // an older version without inactiveExcess keeps the excess as credit
        var old = RemittanceSplit.parse("""
                {"short":"PRO_RATA","fundPriority":[],"excess":"AGENT_CREDIT","excessFund":"OPERATING"}""", new ObjectMapper(), problems);
        assertThat(old.refundIfInactive()).isFalse();
        RemittanceSplit.parse("""
                {"short":"PRO_RATA","excess":"AGENT_CREDIT","excessFund":"OPERATING","inactiveExcess":"KEEP"}""", new ObjectMapper(), problems);
        assertThat(problems).containsExactly("inactiveExcess must be AGENT_CREDIT or REFUND");
    }
}
