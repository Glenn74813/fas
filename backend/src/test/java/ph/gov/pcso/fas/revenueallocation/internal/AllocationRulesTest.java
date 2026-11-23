package ph.gov.pcso.fas.revenueallocation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Ratios here are synthetic test values, not PCSO's. */
@Tag("TOR-19.7")
@Tag("TOR-19.10")
class AllocationRulesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private AllocationRules.Rule rule(String json) {
        var problems = new ArrayList<String>();
        var rules = AllocationRules.parse(json, mapper, problems);
        assertThat(problems).isEmpty();
        return rules.get(0);
    }

    @Test
    void sharesAlwaysAddUpToTheGross() {
        var r = rule("""
                [{"game":"G1","rounding":"HALF_UP","deductionsBorneBy":"PRO_RATA","shares":[
                  {"fund":"F1","category":"A","rate":0.333},{"fund":"F2","category":"B","rate":0.333},{"fund":"F3","category":"C","rate":0.334}]}]""");
        var shares = AllocationRules.split(r, new BigDecimal("100.01"), new BigDecimal("10.00"));
        assertThat(shares.stream().map(AllocationRules.Share::gross).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100.01");
        assertThat(shares.stream().map(AllocationRules.Share::deduction).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("10.00");
        assertThat(shares.get(2).gross()).isEqualByComparingTo("33.41"); // 33.40 plus the rounding difference, on the largest rate
        shares.forEach(s -> assertThat(s.net()).isEqualByComparingTo(s.gross().subtract(s.deduction())));
    }

    @Test
    void oneShareCanBearAllDeductions() {
        var r = rule("""
                [{"game":"G1","rounding":"HALF_EVEN","deductionsBorneBy":"F1/OPS","shares":[
                  {"fund":"F1","category":"OPS","rate":0.2},{"fund":"F1","category":"PRINT","rate":0.1},{"fund":"F2","category":"X","rate":0.7}]}]""");
        var shares = AllocationRules.split(r, new BigDecimal("1000.00"), new BigDecimal("150.00"));
        assertThat(shares).extracting(AllocationRules.Share::deduction).map(BigDecimal::toPlainString).containsExactly("150.00", "0", "0");
        assertThat(shares.get(0).net()).isEqualByComparingTo("50.00");
        assertThatThrownBy(() -> AllocationRules.split(r, new BigDecimal("1000.00"), new BigDecimal("200.01")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceed");
    }

    @Test
    void rejectsIncompleteRules() {
        var problems = new ArrayList<String>();
        AllocationRules.parse("""
                [{"game":"G1","rounding":"UP","deductionsBorneBy":"NOPE","shares":[{"fund":"F1","category":"A","rate":0.5}]},
                 {"game":"G1","rounding":"HALF_UP","deductionsBorneBy":"PRO_RATA","shares":[]}]""", mapper, problems);
        assertThat(problems).anyMatch(p -> p.contains("rounding")).anyMatch(p -> p.contains("add up to 0.5"))
                .anyMatch(p -> p.contains("deductionsBorneBy")).anyMatch(p -> p.contains("more than once"))
                .anyMatch(p -> p.contains("at least one share"));
        problems.clear();
        assertThat(AllocationRules.parse("{}", mapper, problems)).isEmpty();
        assertThat(problems).hasSize(1);
    }

    @Test
    void ratesAreReadExactly() {
        var r = rule("""
                [{"game":"G1","rounding":"HALF_UP","deductionsBorneBy":"PRO_RATA","shares":[{"fund":"F1","category":"A","rate":1}]}]""");
        assertThat(AllocationRules.split(r, new BigDecimal("12.34"), BigDecimal.ZERO)).singleElement()
                .satisfies(s -> assertThat(s.gross()).isEqualByComparingTo("12.34"));
        assertThat(List.of(r.shares().get(0).key())).containsExactly("F1/A");
    }

    @Test
    void missingFieldsAreReportedNotThrown() {
        var problems = new ArrayList<String>();
        AllocationRules.parse("""
                [{"game":"G1","shares":[{"fund":"F1","category":"A","rate":1}]}]""", mapper, problems);
        assertThat(problems).anyMatch(p -> p.contains("rounding")).anyMatch(p -> p.contains("deductionsBorneBy"));
    }
}
