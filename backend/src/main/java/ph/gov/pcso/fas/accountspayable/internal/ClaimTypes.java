package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * PCSO's kinds of claim and the supporting documents each needs (setting {@value #KEY}; COA Circular 2012-001 lists
 * the documentary requirements per type of disbursement). Nothing is assumed until PCSO approves the list.
 */
@Component
class ClaimTypes {

    static final String KEY = "ap.claim-types";

    record ClaimType(String code, String name, List<String> documents) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    ClaimTypes(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    /** The approved list on {@code date}; empty when PCSO has not set one (no checklist applies). */
    List<ClaimType> on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json)).orElse(List.of());
    }

    Optional<ClaimType> find(String code, LocalDate date) {
        return on(date).stream().filter(c -> c.code().equals(code)).findFirst();
    }

    static List<ClaimType> parse(String value, ObjectMapper json) {
        List<ClaimType> list;
        try {
            list = json.readValue(value, new TypeReference<List<ClaimType>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of {\"code\": \"SUPPLIES\", \"name\": \"Purchase of supplies\", \"documents\": [\"Sales invoice\"]}");
        }
        var codes = new HashSet<String>();
        for (var c : list) {
            if (c.code() == null || !c.code().matches("^[A-Z][A-Z0-9_]{0,29}$") || c.name() == null || c.name().isBlank()) {
                throw new IllegalArgumentException("Each kind of claim needs an upper-case code of up to 30 characters and a name");
            }
            if (!codes.add(c.code())) {
                throw new IllegalArgumentException(c.code() + " is listed twice");
            }
            if (c.documents() == null || c.documents().stream().anyMatch(d -> d == null || d.isBlank() || d.length() > 200)) {
                throw new IllegalArgumentException(c.code() + ": list its documents, each named in up to 200 characters");
            }
        }
        return list;
    }
}
