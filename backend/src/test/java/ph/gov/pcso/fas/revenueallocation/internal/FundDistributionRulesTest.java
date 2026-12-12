package ph.gov.pcso.fas.revenueallocation.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Increment 140 rules, pure (synthetic values). */
@Tag("TOR-19.4")
@Tag("TOR-19.8")
@Tag("TOR-19.9")
class FundDistributionRulesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void aGameWithoutRatiosOfItsOwnTakesTheEntryForEveryGame() {
        var problems = new ArrayList<String>();
        var rules = AllocationRules.parse("[{\"game\":\"OWN\",\"rounding\":\"HALF_UP\",\"deductionsBorneBy\":\"PRO_RATA\","
                + "\"shares\":[{\"fund\":\"PRIZE\",\"category\":\"PRIZE\",\"rate\":1}]}," + RevenuePlaceholders.ALLOCATION_RULES.strip().substring(1), mapper, problems);
        assertThat(problems).isEmpty();
        assertThat(RevSettings.ruleFor(rules, "own").orElseThrow().game()).isEqualTo("OWN");
        assertThat(RevSettings.ruleFor(rules, "NEW_GAME_2030").orElseThrow().game()).isEqualTo(AllocationRules.ANY_GAME);
        assertThat(RevSettings.ruleFor(List.of(rules.get(0)), "NEW_GAME_2030")).isEmpty();
        var split = AllocationRules.split(RevSettings.ruleFor(rules, "X").orElseThrow(), new BigDecimal("100.01"), BigDecimal.ZERO);
        assertThat(split.stream().map(AllocationRules.Share::gross).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100.01");
    }

    @Test
    void theDistributionOfAFundAddsUpToItToTheCentavo() {
        var problems = new ArrayList<String>();
        var entries = FundDistributionRules.parse(RevenuePlaceholders.FUND_DISTRIBUTION, mapper, problems);
        assertThat(problems).isEmpty();
        var charity = entries.stream().filter(e -> e.fund().equals("CHARITY")).findFirst().orElseThrow();
        var parts = FundDistributionRules.split(new BigDecimal("1000.01"), charity.parts());
        assertThat(parts).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("300.00"), new BigDecimal("500.01"), new BigDecimal("200.00"));
    }

    @Test
    void badDistributionsAreListed() {
        var problems = new ArrayList<String>();
        FundDistributionRules.parse("""
                [{"fund":"CHARITY","parts":[{"code":"A","name":"a","rate":0.5},{"code":"A","name":"","rate":0.4}]},
                 {"fund":"charity","parts":[{"code":"bad code","name":"x","rate":1}]}]""", mapper, problems);
        assertThat(problems).anyMatch(p -> p.contains("not 1")).anyMatch(p -> p.contains("more than once")).anyMatch(p -> p.contains("needs a name"))
                .anyMatch(p -> p.contains("capital letters"));
        FundDistributionRules.parse("{}", mapper, problems);
        assertThat(problems).anyMatch(p -> p.contains("JSON list"));
    }

    @Test
    void theDistributionIsReadForThePeriodsLastDay() {
        var to = LocalDate.of(2026, 12, 11);
        assertThat(FundDistribution.lastDay(null, to)).isEqualTo(to);
        assertThat(FundDistribution.lastDay("2026-11", to)).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(FundDistribution.lastDay("2026-12", to)).isEqualTo(to);
        assertThat(FundDistribution.lastDay("2026-12-03", to)).isEqualTo(LocalDate.of(2026, 12, 3));
        assertThat(RevCsv.cell("=SUM(A1)")).isEqualTo("'=SUM(A1)");
        assertThat(RevCsv.cell("a,b")).isEqualTo("\"a,b\"");
    }
}
