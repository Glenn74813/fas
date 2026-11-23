package ph.gov.pcso.fas.systemconfiguration.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget.Field;

/** User-defined validation rules (TOR 1.12) on a synthetic kind of record. */
@Tag("TOR-1.12")
class ValidationRulesTest {

    static final LocalDate TODAY = LocalDate.of(2031, 5, 15);

    static final ValidationTarget TARGET = new ValidationTarget() {
        public String code() {
            return "TEST";
        }

        public String name() {
            return "Test records";
        }

        public String appliedWhen() {
            return "always";
        }

        public List<Field> fields() {
            return List.of(Field.text("fund", "Fund"), Field.text("particulars", "Particulars"), Field.date("docDate", "Document date"),
                    Field.amount("total", "Total"), Field.text("account", "Account").onLines(), Field.text("note", "Line note").onLines(),
                    Field.amount("amount", "Line amount").onLines());
        }
    };

    static ValidationRules.Rule rule(String id, String field, String check, String number, String text, List<String> values,
            ValidationRules.Condition when) {
        return new ValidationRules.Rule(id, "Rule " + id, field, check, number == null ? null : new BigDecimal(number), text, values, when, null);
    }

    static ValidationRules.Condition when(String field, String op, String... values) {
        return new ValidationRules.Condition(field, op, List.of(values));
    }

    static Map<String, Object> map(Object... kv) {
        var m = new HashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    static List<String> run(List<ValidationRules.Rule> rules, Map<String, Object> values, List<Map<String, Object>> lines) {
        var set = new ValidationRules.RuleSet(rules);
        assertThat(ValidationRules.problems(TARGET, set)).isEmpty();
        return ValidationRules.evaluate(TARGET, set, TODAY, new DataValidation.Subject(values, lines)).stream()
                .map(v -> v.field() + ": " + v.message()).toList();
    }

    @Test
    void eachCheckOnTheRecord() {
        var rules = List.of(
                rule("R1", "particulars", "REQUIRED", null, null, null, null),
                rule("R2", "particulars", "MIN_LENGTH", "10", null, null, null),
                rule("R3", "fund", "ONE_OF", null, null, List.of("OPERATING", "PRIZE"), null),
                rule("R4", "total", "MAX", "1000000", null, null, null),
                rule("R5", "docDate", "NOT_FUTURE", null, null, null, null),
                rule("R6", "docDate", "MAX_AGE_DAYS", "30", null, null, null),
                rule("R7", "fund", "PATTERN", null, "[A-Z]+", null, null));
        assertThat(run(rules, map("particulars", "Payment of supplies", "fund", "PRIZE", "total", new BigDecimal("999999.99"),
                "docDate", TODAY.minusDays(30)), List.of())).isEmpty();
        assertThat(run(rules, map("particulars", "Short", "fund", "Charity", "total", 1_000_001, "docDate", TODAY.plusDays(1)), List.of()))
                .containsExactly(
                        "particulars: Particulars needs at least 10 characters",
                        "fund: Fund must be one of OPERATING, PRIZE",
                        "total: Total cannot exceed 1000000",
                        "docDate: Document date cannot be in the future",
                        "fund: Fund is not in the required format");
        // Blank passes every check but REQUIRED
        assertThat(run(rules, map("particulars", " "), List.of())).containsExactly("particulars: Particulars is required");
        assertThat(run(rules, map("docDate", TODAY.minusDays(31)), List.of()))
                .contains("docDate: Document date cannot be more than 30 days ago");
    }

    @Test
    void lineRulesWithConditionsOnTheLineOrTheRecord() {
        var rules = List.of(
                // expense lines need a note
                rule("R1", "note", "REQUIRED", null, null, null, when("account", "IS", "5-01", "5-02")),
                // on the prize fund, no line above 50,000
                rule("R2", "amount", "MAX", "50000", null, null, when("fund", "IS", "PRIZE")),
                // big records need particulars
                new ValidationRules.Rule("R3", "Big", "particulars", "REQUIRED", null, null, null, when("total", "MORE_THAN", "100000"),
                        "Explain any entry over ₱100,000"));
        var lines = List.<Map<String, Object>>of(
                map("account", "5-01", "note", "", "amount", new BigDecimal("60000")),
                map("account", "1-01", "amount", new BigDecimal("10")),
                map("account", "5-02", "note", "Fuel", "amount", "40000"));
        assertThat(run(rules, map("fund", "PRIZE", "total", new BigDecimal("100000.01")), lines)).containsExactly(
                "lines[0].note: Line 1: Line note is required",
                "lines[0].amount: Line 1: Line amount cannot exceed 50000",
                "particulars: Explain any entry over ₱100,000");
        assertThat(run(rules, map("fund", "OPERATING", "total", new BigDecimal("100000"), "particulars", null), lines))
                .containsExactly("lines[0].note: Line 1: Line note is required");
    }

    @Test
    void conditionsOnBlankAndExcludedValues() {
        var rules = List.of(rule("R1", "particulars", "REQUIRED", null, null, null, when("fund", "IS_NOT", "OPERATING")),
                rule("R2", "total", "MIN", "1", null, null, when("fund", "NOT_BLANK")));
        assertThat(run(rules, map(), List.of())).containsExactly("particulars: Particulars is required"); // a blank fund is not OPERATING
        assertThat(run(rules, map("fund", "operating", "total", BigDecimal.ZERO), List.of())).containsExactly("total: Total must be at least 1");
    }

    @Test
    void badRulesAreRefusedWithReasons() {
        var set = new ValidationRules.RuleSet(List.of(
                rule("R1", "nope", "REQUIRED", null, null, null, null),
                rule("R1", "fund", "MAX", "5", null, null, null),
                rule("R3", "particulars", "PATTERN", null, "([a-z", null, null),
                rule("R4", "particulars", "MIN_LENGTH", "2.5", null, null, null),
                rule("R5", "fund", "ONE_OF", null, null, List.of(), null),
                rule("R6", "particulars", "REQUIRED", null, null, null, when("account", "IS", "5-01")),
                rule("R7", "note", "REQUIRED", null, null, null, when("total", "MORE_THAN", "lots")),
                rule("R8", "fund", "SOMETIMES", null, null, null, null)));
        assertThat(ValidationRules.problems(TARGET, set)).containsExactly(
                "Rule 1: unknown field nope",
                "Rule 2: needs its own identifier",
                "Rule 2: At most does not apply to Fund",
                "Rule 3: the pattern is not valid (Unclosed character class)",
                "Rule 4: At least N characters needs a whole number",
                "Rule 5: list between 1 and 100 values",
                "Rule 6: a rule on the record cannot depend on a line field (Account)",
                "Rule 7: the condition on Total needs amounts",
                "Rule 8: unknown check SOMETIMES");
    }

    @Test
    void aRunawayPatternFailsInsteadOfStalling() {
        var start = System.nanoTime();
        assertThat(ValidationRules.matches("(a+)+$", "a".repeat(40) + "!")).isFalse();
        assertThat(System.nanoTime() - start).isLessThan(2_000_000_000L);
        assertThat(ValidationRules.matches("\\d{3}-\\d{3}-\\d{3}-\\d{3,5}", "123-456-789-00000")).isTrue();
    }

    @Test
    void violationsCarryTheRuleCode() {
        var v = ValidationRules.evaluate(TARGET, new ValidationRules.RuleSet(List.of(rule("R1", "fund", "REQUIRED", null, null, null, null))),
                TODAY, DataValidation.Subject.of(map()));
        assertThat(v).extracting(DomainException.Violation::code).containsExactly("USER_RULE");
    }
}
