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
}
