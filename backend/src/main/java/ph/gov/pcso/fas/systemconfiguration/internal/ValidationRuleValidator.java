package ph.gov.pcso.fas.systemconfiguration.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** Checks proposed {@code validation.<target>} rule sets (TOR 1.12), whichever page proposed them. */
@Component
class ValidationRuleValidator implements ConfigValueValidator {

    static final String PREFIX = "validation.";

    private final List<ValidationTarget> targets;
    private final ObjectMapper json;

    ValidationRuleValidator(List<ValidationTarget> targets, ObjectMapper json) {
        this.targets = targets;
        this.json = json;
    }

    static String key(String target) {
        return PREFIX + target;
    }

    Optional<ValidationTarget> target(String code) {
        return targets.stream().filter(t -> t.code().equals(code)).findFirst();
    }

    List<ValidationTarget> targets() {
        return targets;
    }

    ValidationRules.RuleSet parse(String value) {
        try {
            return json.readValue(value, ValidationRules.RuleSet.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Not a rule set", e);
        }
    }

    @Override
    public boolean supports(String key) {
        return key.startsWith(PREFIX);
    }

    @Override
    public List<String> validate(String key, String value) {
        var target = target(key.substring(PREFIX.length()));
        if (target.isEmpty()) {
            return List.of("No kind of record " + key.substring(PREFIX.length()) + " takes validation rules");
        }
        ValidationRules.RuleSet set;
        try {
            set = parse(value);
        } catch (IllegalArgumentException e) {
            return List.of("The rules could not be read");
        }
        return ValidationRules.problems(target.get(), set);
    }
}
