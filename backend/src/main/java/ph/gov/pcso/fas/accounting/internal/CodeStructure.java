package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * The structure of account codes PCSO approves (setting {@value #KEY}; the COA charts use 1-digit class, 2-digit
 * major, 2-digit sub-major and 3-digit account levels): the allowed code lengths and the type that each first digit
 * stands for. A child's code starts with its parent's and is longer. Nothing is checked until the setting is approved.
 */
@Component
class CodeStructure {

    static final String KEY = "acct.code-structure";

    record Rules(List<Integer> lengths, Map<String, String> typeByFirstDigit) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    CodeStructure(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    Optional<Rules> on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json));
    }

    /** What is wrong with {@code code} under the rules; empty when it fits. {@code parentCode} may be null. */
    static List<String> problems(Rules r, String code, String type, String parentCode) {
        var p = new ArrayList<String>();
        if (r.lengths() != null && !r.lengths().isEmpty() && !r.lengths().contains(code.length())) {
            p.add("Code " + code + " has " + code.length() + " characters; the chart's codes have " + r.lengths());
        }
        if (r.typeByFirstDigit() != null && !r.typeByFirstDigit().isEmpty()) {
            var expected = r.typeByFirstDigit().get(code.substring(0, 1));
            if (expected == null) {
                p.add("Code " + code + " starts with " + code.charAt(0) + ", which no account type uses");
            } else if (type != null && !expected.equals(type)) {
                p.add("Codes starting with " + code.charAt(0) + " are " + expected + " accounts, not " + type);
            }
        }
        if (parentCode != null && (!code.startsWith(parentCode) || code.length() <= parentCode.length())) {
            p.add("Code " + code + " must start with its parent's code " + parentCode + " and be longer");
        }
        return p;
    }

    static Rules parse(String value, ObjectMapper json) {
        Rules r;
        try {
            r = json.readValue(value, new TypeReference<Rules>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give {\"lengths\": [1, 3, 5, 8], \"typeByFirstDigit\": {\"1\": \"ASSET\", …}}");
        }
        if (r.lengths() != null && r.lengths().stream().anyMatch(n -> n == null || n < 1 || n > 50)) {
            throw new IllegalArgumentException("Code lengths are 1 to 50");
        }
        if (r.typeByFirstDigit() != null) {
            for (var e : r.typeByFirstDigit().entrySet()) {
                if (e.getKey().length() != 1) {
                    throw new IllegalArgumentException("Map single first characters to types");
                }
                try {
                    Account.Type.valueOf(e.getValue());
                } catch (RuntimeException ex) {
                    throw new IllegalArgumentException(e.getValue() + " is not ASSET, LIABILITY, EQUITY, INCOME or EXPENSE");
                }
            }
        }
        return r;
    }
}

/** Checks the setting when proposed and at approval (kept apart from {@link CodeStructure}, which reads settings). */
@Component
class CodeStructureValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    CodeStructureValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return CodeStructure.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            CodeStructure.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
