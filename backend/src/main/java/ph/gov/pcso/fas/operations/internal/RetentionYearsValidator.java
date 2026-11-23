package ph.gov.pcso.fas.operations.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** The retention period is at least ten years (MP 19-06) and a whole number of years up to 100. */
@Component
class RetentionYearsValidator implements ConfigValueValidator {

    @Override
    public boolean supports(String key) {
        return RetentionService.YEARS_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            var y = Integer.parseInt(value.trim());
            return y >= RetentionService.MINIMUM_YEARS && y <= 100 ? List.of() : List.of("Keep records 10 to 100 years");
        } catch (NumberFormatException e) {
            return List.of("Give the number of years");
        }
    }
}
