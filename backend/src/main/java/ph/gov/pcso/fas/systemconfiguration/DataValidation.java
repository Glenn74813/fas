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
}
