package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Checks PCSO's three-way match tolerances ({@code ap.match-tolerances}, CL-018) when proposed and at approval. */
@Component
class MatchToleranceValidator implements ConfigValueValidator {

    private final ObjectMapper mapper;

    MatchToleranceValidator(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean supports(String key) {
        return InvoiceMatchService.TOLERANCE_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            MatchRules.parse(value, mapper);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
