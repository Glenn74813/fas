package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Increment 160: the write-off policy's parsing, plain-language checks and evaluation (no database). */
class WriteOffPolicyTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);

    private WriteOffPolicy.Policy placeholder() {
        var problems = new ArrayList<String>();
        var p = WriteOffPolicy.parse(WriteOffPolicy.PLACEHOLDER, mapper, problems);
        assertThat(problems).isEmpty();
        return p;
    }

    @Test
    void placeholderFollowsCoaCircular2016005AndFitsTheSettingSize() {
        assertThat(WriteOffPolicy.PLACEHOLDER.length()).isLessThan(4000);
        var p = placeholder();
        assertThat(p.basis()).contains("2016-005").contains("demo");
        assertThat(p.method()).isEqualTo("ALLOWANCE");
        assertThat(p.types()).extracting(WriteOffPolicy.TypeRule::type).containsExactly("AGENT", "EMPLOYEE", "CUSTOMER", "OTHER");
        assertThat(p.types()).allSatisfy(t -> assertThat(t.dormantYears()).isEqualTo(10));
        assertThat(p.bands()).extracting(WriteOffPolicy.Band::upTo).containsExactly(new BigDecimal("100000"), new BigDecimal("1000000"), null);
        assertThat(p.bandNo(new BigDecimal("100000.00"))).isEqualTo(1);
        assertThat(p.bandNo(new BigDecimal("100000.01"))).isEqualTo(2);
        assertThat(p.bandNo(new BigDecimal("5000000"))).isEqualTo(3);
        assertThat(p.residualLimit()).isNull(); // the older ar.writeoff-threshold stays in force
    }

    @Test
    void problemsAreInPlainWords() {
        var problems = new ArrayList<String>();
        WriteOffPolicy.parse("""
                {"method":"SOMETIMES","documentKinds":[{"code":"SL","name":"Ledger"},{"code":"SL","name":"Again"}],
                 "grounds":[{"code":"PRESCRIBED","documents":["XX"]},{"code":"UNECONOMICAL"},{"code":"LUCK"}],
                 "types":[{"type":"OTHER","minAgeYears":-1,"grounds":["DECEASED"],"accounts":[]}],
                 "bands":[{"upTo":1000,"authority":"X","steps":["a"]},{"upTo":500,"steps":[]}]}""", mapper, problems);
        assertThat(problems).contains("Say what the policy is based on (the circular or board resolution)",
                "Choose how write-offs are booked: against the allowance for impairment, or directly as an expense",
                "The document code SL is used twice",
                "The ground \"prescribed claim\" asks for the document XX, which is not in the list of documents",
                "Give the largest amount that is uneconomical to collect",
                "The minimum age in years for other debtors must be a whole number from 0 to 100",
                "The ground debtor deceased allowed for other debtors is not described under Grounds",
                "Choose the receivable accounts that may be written off for other debtors",
                "The band up to 500.00 needs the approving authority",
                "List the bands from the smallest amount up: 500.00 comes after 1000.00",
                "The last band must have no upper limit, so every amount has an approving authority");
        assertThat(problems).anyMatch(s -> s.startsWith("Unknown ground LUCK"));
        var unreadable = new ArrayList<String>();
        assertThat(WriteOffPolicy.parse("{not json", mapper, unreadable)).isNull();
        assertThat(unreadable).hasSize(1);
    }

    @Test
    void aDormantReceivableWithItsDocumentsQualifiesAndFindsItsBand() {
        var p = placeholder();
        var item = new WriteOffPolicy.Item("Invoice 1", new BigDecimal("150000"), LocalDate.of(2010, 1, 5), LocalDate.of(2014, 3, 1), "10301010");
        var e = WriteOffPolicy.evaluate(p, "CUSTOMER", "CANNOT_LOCATE", List.of(item), TODAY,
                List.of("subsidiary ledger and schedule of the account", "DEMAND", "Certification that the debtor cannot be located"));
        assertThat(e.problems()).isEmpty();
        assertThat(e.missingDocuments()).isEmpty();
        assertThat(e.qualifies()).isTrue();
        assertThat(e.bandNo()).isEqualTo(2);
        assertThat(e.band().authority()).isEqualTo("COA Cluster or Regional Director");
        assertThat(e.band().steps()).hasSize(4);
    }

    @Test
    void whatIsMissingIsListed() {
        var p = placeholder();
        var young = new WriteOffPolicy.Item("Invoice 2", new BigDecimal("6000"), LocalDate.of(2020, 6, 1), LocalDate.of(2025, 1, 1), "10399990");
        var e = WriteOffPolicy.evaluate(p, "CUSTOMER", "UNECONOMICAL", List.of(young), TODAY, List.of("Subsidiary ledger and schedule of the account"));
        assertThat(e.qualifies()).isFalse();
        assertThat(e.problems()).anyMatch(s -> s.startsWith("Invoice 2 is 6 years") && s.contains("at least 10 years"));
        assertThat(e.problems()).anyMatch(s -> s.startsWith("Invoice 2 last moved on 2025-01-01"));
        assertThat(e.problems()).anyMatch(s -> s.contains("the account 10399990 is not one the policy allows for billing customers"));
        assertThat(e.problems()).contains("The total 6000.00 is above 5000.00, the limit for \"Collection would cost more than the amount\"");
        assertThat(e.missingDocuments()).containsExactly("Computation of the cost of collection");

        var notAllowed = WriteOffPolicy.evaluate(p, "EMPLOYEE", "INSOLVENT", List.of(young), TODAY, List.of());
        assertThat(notAllowed.problems()).contains("The ground \"Debtor declared insolvent or bankrupt\" is not allowed for officers and employees");
    }
}
