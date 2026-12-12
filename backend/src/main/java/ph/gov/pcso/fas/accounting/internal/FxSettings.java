package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * The approved foreign-exchange settings (TOR 2.1.14), each effective-dated like any setting and read as of the rate's
 * or the revaluation's date:
 * <ul>
 * <li>{@value #SOURCES}: the sources a rate may come from (entered or uploaded); none set means any source;</li>
 * <li>{@value #TYPES}: the rate type each use takes (PAS 21 ¶21-23: the spot rate of the transaction, or an average rate
 * as a practical approximation; ¶23(a): monetary items at the closing rate); a use left out takes any type;</li>
 * <li>{@value #TOLERANCE}: the change from the previous approved rate that is warned of, and above which a rate is
 * refused;</li>
 * <li>{@value #AUTO_REVERSE}: whether an approved revaluation is reversed on the first day of the next period.</li>
 * </ul>
 */
@Component
class FxSettings {

    static final String SOURCES = "acct.fx-rate-sources";
    static final String TYPES = "acct.fx-rate-types";
    static final String TOLERANCE = "acct.fx-rate-tolerance";
    static final String AUTO_REVERSE = "acct.fx-revaluation-auto-reverse";

    /** Uses of a rate: documents and journals in a foreign currency, and the period-end revaluation. */
    static final String TRANSACTIONS = "TRANSACTIONS";
    static final String REVALUATION = "REVALUATION";
    static final List<String> USES = List.of(TRANSACTIONS, REVALUATION);
    static final List<String> RATE_TYPES = List.of("CLOSING", "AVERAGE", "TRANSACTION");

    /** Percentages; null when not set. */
    record Tolerance(BigDecimal warnPercent, BigDecimal refusePercent) {
        static final Tolerance NONE = new Tolerance(null, null);
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    FxSettings(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    /** The allowed sources on {@code date}; empty when any source may be used. */
    List<String> sources(LocalDate date) {
        return config.effective(SOURCES, date).map(v -> parseSources(v.value(), json)).orElse(List.of());
    }

    /** The rate type {@code use} takes on {@code date}; empty when it takes any type. */
    Optional<String> rateType(String use, LocalDate date) {
        return config.effective(TYPES, date).map(v -> parseTypes(v.value(), json).get(use));
    }

    Tolerance tolerance(LocalDate date) {
        return config.effective(TOLERANCE, date).map(v -> parseTolerance(v.value(), json)).orElse(Tolerance.NONE);
    }

    boolean autoReverse(LocalDate date) {
        return config.effective(AUTO_REVERSE, date).map(v -> "true".equalsIgnoreCase(v.value().trim())).orElse(false);
    }

    /** The allowed source that {@code source} names (ignoring case and surrounding spaces), if any. */
    static Optional<String> allowed(List<String> sources, String source) {
        var s = source == null ? "" : source.trim();
        return sources.stream().filter(x -> x.equalsIgnoreCase(s)).findFirst();
    }

    // --- parsing, shared with the validator ---

    static List<String> parseSources(String value, ObjectMapper json) {
        List<String> list;
        try {
            list = json.readValue(value, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON array of source names, e.g. [\"BSP reference rate\"]");
        }
        if (list == null || list.size() > 20 || list.stream().anyMatch(s -> s == null || s.isBlank() || s.trim().length() > 200)) {
            throw new IllegalArgumentException("Give up to 20 source names of up to 200 characters each");
        }
        return list.stream().map(String::trim).distinct().toList();
    }

    static Map<String, String> parseTypes(String value, ObjectMapper json) {
        Map<String, String> map;
        try {
            map = json.readValue(value, new TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object of use and rate type, e.g. {\"TRANSACTIONS\":\"TRANSACTION\",\"REVALUATION\":\"CLOSING\"}");
        }
        var out = new LinkedHashMap<String, String>();
        var problems = new ArrayList<String>();
        (map == null ? Map.<String, String>of() : map).forEach((use, type) -> {
            var u = use == null ? "" : use.trim().toUpperCase(Locale.ROOT);
            var t = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
            if (!USES.contains(u)) {
                problems.add("Unknown use " + use + " (TRANSACTIONS or REVALUATION)");
            } else if (!RATE_TYPES.contains(t)) {
                problems.add("Unknown rate type " + type + " for " + u + " (CLOSING, AVERAGE or TRANSACTION)");
            } else {
                out.put(u, t);
            }
        });
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }
        return out;
    }

    static Tolerance parseTolerance(String value, ObjectMapper json) {
        Map<String, BigDecimal> map;
        try {
            map = json.readValue(value, new TypeReference<LinkedHashMap<String, BigDecimal>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object, e.g. {\"warnPercent\":2,\"refusePercent\":10}");
        }
        if (map == null || map.keySet().stream().anyMatch(k -> !k.equals("warnPercent") && !k.equals("refusePercent"))) {
            throw new IllegalArgumentException("Only warnPercent and refusePercent may be given");
        }
        var warn = map.get("warnPercent");
        var refuse = map.get("refusePercent");
        for (var p : new BigDecimal[] {warn, refuse}) {
            if (p != null && (p.signum() <= 0 || p.compareTo(BigDecimal.valueOf(100)) > 0)) {
                throw new IllegalArgumentException("A percentage is above 0 and at most 100");
            }
        }
        if (warn != null && refuse != null && warn.compareTo(refuse) >= 0) {
            throw new IllegalArgumentException("The warning percentage must be below the refusal percentage");
        }
        return new Tolerance(warn, refuse);
    }
}

/** Checks {@value FxSettings#SOURCES} when proposed and at approval (TOR 2.1.14). */
@Component
class FxRateSourcesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    FxRateSourcesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return FxSettings.SOURCES.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            FxSettings.parseSources(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

/** Checks {@value FxSettings#TYPES} when proposed and at approval (TOR 2.1.14). */
@Component
class FxRateTypesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    FxRateTypesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return FxSettings.TYPES.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            FxSettings.parseTypes(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

/** Checks {@value FxSettings#TOLERANCE} when proposed and at approval (TOR 2.1.14). */
@Component
class FxRateToleranceValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    FxRateToleranceValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return FxSettings.TOLERANCE.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            FxSettings.parseTolerance(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

/** Checks {@value FxSettings#AUTO_REVERSE} when proposed and at approval (TOR 2.1.14). */
@Component
class FxRevaluationAutoReverseValidator implements ConfigValueValidator {

    @Override
    public boolean supports(String key) {
        return FxSettings.AUTO_REVERSE.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var v = value == null ? "" : value.trim();
        return "true".equalsIgnoreCase(v) || "false".equalsIgnoreCase(v) ? List.of() : List.of("Give true or false");
    }
}
