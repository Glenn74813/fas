package ph.gov.pcso.fas.systemconfiguration;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.shared.error.DomainException;

/**
 * Applies the user-defined validation rules approved for a {@link ValidationTarget} (TOR 1.12). The rules in force on
 * {@code date} are used, so a record is judged by the rules of its business date. Values are {@code String},
 * {@code BigDecimal} (or any {@code Number}), {@code LocalDate} or null; keys are the target's field keys.
 */
public interface DataValidation {

    record Subject(Map<String, Object> values, List<Map<String, Object>> lines) {
        public Subject {
            values = values == null ? Map.of() : values;
            lines = lines == null ? List.of() : lines;
        }

        public static Subject of(Map<String, Object> values) {
            return new Subject(values, List.of());
        }
    }

    /** The broken rules, as violations with code {@code USER_RULE}; empty when none are set or all pass. */
    List<DomainException.Violation> check(String target, LocalDate date, Subject subject);

    /**
     * Refuses the record when it breaks a rule: a {@code RuleViolation} ({@code VALIDATION_RULES}) whose message names
     * the record ({@code what}, e.g. "official receipt") and the broken rules by name, with one violation per broken
     * field. Does nothing when no rules are set or all pass.
     */
    void enforce(String target, LocalDate date, Subject subject, String what);

    /** A record's values from alternating keys and values; values may be null (a blank field). */
    static Map<String, Object> values(Object... keysAndValues) {
        if (keysAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("Give keys and values in pairs");
        }
        var out = new java.util.HashMap<String, Object>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            out.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return out;
    }
}
