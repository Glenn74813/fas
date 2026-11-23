package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Penalty rules and letter templates; every rate, period and text here is synthetic. */
@Tag("TOR-25.1.11")
@Tag("TOR-25.1.17")
@Tag("TOR-25.1.18")
class CollectionRulesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void penaltiesFollowTheRule() {
        var problems = new ArrayList<String>();
        var rules = PenaltyRules.parse("""
                [{"code":"LATE","name":"Late","kind":"OVERDUE","graceDays":7,"method":"PERCENT_OF_OPEN","rate":0.02,"rounding":"HALF_UP",
                  "fund":"OPERATING","category":"PENALTY"},
                 {"code":"BOUNCE","name":"Returned check","kind":"MANUAL","method":"FIXED","amount":500,"fund":"OPERATING","category":"FEES"}]""",
                mapper, problems);
        assertThat(problems).isEmpty();
        var late = rules.get(0);
        var d = LocalDate.of(2026, 10, 1);
        assertThat(PenaltyRules.overdue(late, d, d.plusDays(7))).isFalse();
        assertThat(PenaltyRules.overdue(late, d, d.plusDays(8))).isTrue();
        assertThat(PenaltyRules.charge(late, new BigDecimal("1234.25"))).isEqualByComparingTo("24.69");
        assertThat(PenaltyRules.charge(rules.get(1), new BigDecimal("1"))).isEqualByComparingTo("500.00");
        assertThat(PenaltyRules.overdue(rules.get(1), d, d.plusDays(99))).isFalse();
    }

    @Test
    void incompletePenaltyRulesAreRefused() {
        var problems = new ArrayList<String>();
        PenaltyRules.parse("""
                [{"code":"X","kind":"OVERDUE","method":"PERCENT_OF_OPEN","rate":2},{"code":"X","kind":"LATER","method":"FIXED"}]""", mapper, problems);
        assertThat(problems).anyMatch(p -> p.contains("graceDays")).anyMatch(p -> p.contains("rate above 0"))
                .anyMatch(p -> p.contains("unique code")).anyMatch(p -> p.contains("kind must be"))
                .anyMatch(p -> p.contains("positive amount")).anyMatch(p -> p.contains("fund and category"));
    }

    @Test
    void dunningPicksTheOldestFittingTemplateAndRendersIt() {
        var problems = new ArrayList<String>();
        var list = LetterTemplates.parse("""
                [{"code":"D30","name":"First notice","kind":"DUNNING","debtorType":"AGENT","minDays":30,"subject":"Notice to {debtorName}",
                  "body":"{letterNo}: {amountDue} due since {oldestDate}"},
                 {"code":"D60","name":"Second notice","kind":"DUNNING","debtorType":"AGENT","minDays":60,"subject":"Second notice","body":"x"},
                 {"code":"DEM","name":"Demand","kind":"DEMAND","debtorType":"EMPLOYEE","subject":"Demand","body":"Pay {amountDue}"}]""",
                mapper, problems);
        assertThat(problems).isEmpty();
        assertThat(LetterTemplates.dunningFor(list, "AGENT", 29)).isEmpty();
        assertThat(LetterTemplates.dunningFor(list, "AGENT", 45)).get().extracting(LetterTemplates.Template::code).isEqualTo("D30");
        assertThat(LetterTemplates.dunningFor(list, "AGENT", 90)).get().extracting(LetterTemplates.Template::code).isEqualTo("D60");
        assertThat(LetterTemplates.dunningFor(list, "EMPLOYEE", 90)).isEmpty();
        var body = LetterTemplates.render(list.get(0).body(), Map.of("amountDue", "PHP 1,000.00", "oldestDate", "2026-09-01"));
        assertThat(body).isEqualTo("{letterNo}: PHP 1,000.00 due since 2026-09-01");
        assertThat(LetterTemplates.render(body, Map.of("letterNo", "L-1"))).startsWith("L-1:");
    }

    @Test
    void unknownPlaceholdersAreRefused() {
        var problems = new ArrayList<String>();
        LetterTemplates.parse("""
                [{"code":"D","kind":"DUNNING","debtorType":"AGENT","minDays":30,"subject":"Hi {firstName}","body":"b"}]""", mapper, problems);
        assertThat(problems).singleElement().asString().contains("{firstName}");
    }
}
