package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** How the target time for a check is counted ({@value CheckStatusReports#SLA_BASIS_KEY}; CL-083): working or elapsed hours. */
@Component
class CheckSlaBasisValidator implements ConfigValueValidator {

    @Override
    public boolean supports(String key) {
        return CheckStatusReports.SLA_BASIS_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var v = value == null ? "" : value.trim().toUpperCase();
        return v.equals("WORKING_HOURS") || v.equals("ELAPSED_HOURS") ? List.of()
                : List.of("WORKING_HOURS (office hours on working days, from the workflow calendar) or ELAPSED_HOURS (every hour)");
    }
}
