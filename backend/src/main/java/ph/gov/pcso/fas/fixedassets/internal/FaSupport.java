package ph.gov.pcso.fas.fixedassets.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Names shared by the property services. */
final class Fa {
    static final String MODULE = "fixedassets";
    static final String READ = "fa:read";
    static final String MANAGE = "fa:asset:manage";
    static final String TRANSFER_CREATE = "fa:transfer:create";
    static final String DEPRECIATION_PREPARE = "fa:depreciation:prepare";
    static final String DISPOSE_CREATE = "fa:dispose:create";

    static final String CLASS_WORKFLOW = "FA_CLASS";
    static final String REGISTER_WORKFLOW = "FA_REGISTER";
    static final String TRANSFER_WORKFLOW = "FA_TRANSFER";
    static final String DEPRECIATION_WORKFLOW = "FA_DEPRECIATION";
    static final String DISPOSAL_WORKFLOW = "FA_DISPOSAL";
    static final String COUNT_WORKFLOW = "FA_COUNT";
    static final String IMPAIRMENT_WORKFLOW = "FA_IMPAIRMENT";
    static final String IMPAIRMENT_PREPARE = "fa:impairment:prepare";

    static final String PROPERTY_SERIES = "PROPERTY_NUMBER";
    static final String PAR_SERIES = "PAR";
    static final String ICS_SERIES = "ICS";
    static final String TRANSFER_SERIES = "PROPERTY_TRANSFER";
    static final String DISPOSAL_SERIES = "PROPERTY_DISPOSAL";
    static final String COUNT_SERIES = "PROPERTY_COUNT";
    static final String GATE_PASS_SERIES = "GATE_PASS";

    /** Posting-rule event; roles ASSET, ACCUMULATED_DEPRECIATION, DEPRECIATION_EXPENSE, SEMI_EXPENSE (subtype = class code), DISPOSAL_*,
     *  IMPAIRMENT_LOSS, ACCUMULATED_IMPAIRMENT. */
    static final String EVENT = "FA";

    static final String POLICY_KEY = "fa.depreciation-policy";
    static final String MODES_KEY = "fa.disposal-modes";
    static final String THRESHOLD_KEY = "fa.capitalization-threshold";
    static final String LOW_VALUE_KEY = "fa.semi-expendable-low-value-limit";
    static final String TAG_FIELDS_KEY = "fa.tag-fields";
    static final String IMAGES_KEY = "fa.asset-images";

    private Fa() {
    }
}

/** PCSO's approved property settings (none seeded). */
@Component
class FaSettings {

    record Policy(Depreciation.Start start, UUID versionId) {
    }

    record Mode(String code, String name, boolean proceeds) {
    }

    record Modes(List<Mode> modes, UUID versionId) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    FaSettings(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    Policy policy(LocalDate date) {
        var v = config.effective(Fa.POLICY_KEY, date).orElseThrow(() -> new Errors.RuleViolation("DEPRECIATION_POLICY_NOT_SET",
                "No approved " + Fa.POLICY_KEY + " is in force on " + date + "; ask Accounting to set when depreciation starts"));
        return new Policy(parsePolicy(v.value(), json), v.versionId());
    }

    Modes modes(LocalDate date) {
        var v = config.effective(Fa.MODES_KEY, date).orElseThrow(() -> new Errors.RuleViolation("DISPOSAL_MODES_NOT_SET",
                "No approved " + Fa.MODES_KEY + " is in force on " + date));
        return new Modes(parseModes(v.value(), json), v.versionId());
    }

    /** The fields PCSO wants in each tag's 2D code besides the tag number; empty until approved. */
    List<String> tagFields(LocalDate date) {
        return config.effective(Fa.TAG_FIELDS_KEY, date).map(v -> parseTagFields(v.value(), json)).orElse(List.of());
    }

    static final List<String> TAG_FIELDS = List.of("PROPERTY_NO", "DESCRIPTION", "CLASS", "SERIAL_NO", "MODEL", "FUND", "OFFICE", "ACQUISITION_DATE",
            "ACQUISITION_COST", "CUSTODIAN", "LOCATION");

    static List<String> parseTagFields(String value, ObjectMapper json) {
        List<String> fields;
        try {
            fields = json.readValue(value, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of field names, e.g. [\"PROPERTY_NO\", \"DESCRIPTION\"]");
        }
        for (var f : fields) {
            if (!TAG_FIELDS.contains(f)) {
                throw new IllegalArgumentException("Unknown tag field " + f + "; use " + TAG_FIELDS);
            }
        }
        if (new HashSet<>(fields).size() != fields.size()) {
            throw new IllegalArgumentException("A field is listed twice");
        }
        return fields;
    }

    /** Limits on property photos (TOR 22.4.6): photos per asset, megabytes per photo, years a removed photo is kept. */
    record Images(int maxPerAsset, int maxMegabytes, int retainYears, UUID versionId) {
    }

    Images images(LocalDate date) {
        var v = config.effective(Fa.IMAGES_KEY, date).orElseThrow(() -> new Errors.RuleViolation("IMAGE_SETTINGS_NOT_SET",
                "No approved " + Fa.IMAGES_KEY + " is in force on " + date + "; ask the property office to set the photo limits"));
        var i = parseImages(v.value(), json);
        return new Images(i.maxPerAsset(), i.maxMegabytes(), i.retainYears(), v.versionId());
    }

    static Images parseImages(String value, ObjectMapper json) {
        try {
            var n = json.readTree(value);
            var i = new Images(n.path("maxPerAsset").asInt(-1), n.path("maxMegabytes").asInt(-1), n.path("retainYears").asInt(-1), null);
            if (i.maxPerAsset() < 1 || i.maxPerAsset() > 100 || i.maxMegabytes() < 1 || i.maxMegabytes() > 25 || i.retainYears() < 0 || i.retainYears() > 50) {
                throw new IllegalArgumentException();
            }
            return i;
        } catch (Exception e) {
            throw new IllegalArgumentException("Give {\"maxPerAsset\": 1-100, \"maxMegabytes\": 1-25, \"retainYears\": 0-50}");
        }
    }

    /** Unit cost up to which a semi-expendable is low-valued (C2022-004 §4.8), when PCSO has set it. */
    Optional<BigDecimal> lowValueLimit(LocalDate date) {
        return config.effective(Fa.LOW_VALUE_KEY, date).map(v -> new BigDecimal(v.value().trim()));
    }

    Optional<BigDecimal> threshold(LocalDate date) {
        return config.effective(Fa.THRESHOLD_KEY, date).map(v -> new BigDecimal(v.value().trim()));
    }

    static Depreciation.Start parsePolicy(String value, ObjectMapper json) {
        try {
            var node = json.readTree(value);
            return Depreciation.Start.valueOf(node.path("start").asText());
        } catch (Exception e) {
            throw new IllegalArgumentException("Give {\"start\": \"SAME_MONTH\"}, {\"start\": \"NEXT_MONTH\"} or {\"start\": \"MID_MONTH\"} (the month of acquisition if on or before the 15th, else the next)");
        }
    }

    static List<Mode> parseModes(String value, ObjectMapper json) {
        List<Mode> modes;
        try {
            modes = json.readValue(value, new TypeReference<List<Mode>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of {\"code\": …, \"name\": …, \"proceeds\": true|false}");
        }
        var codes = new HashSet<String>();
        for (var m : modes) {
            if (m.code() == null || !m.code().matches("^[A-Z][A-Z0-9_]{0,29}$") || m.name() == null || m.name().isBlank()) {
                throw new IllegalArgumentException("Each mode needs an upper-case code of up to 30 characters and a name");
            }
            if (!codes.add(m.code())) {
                throw new IllegalArgumentException("Mode " + m.code() + " is listed twice");
            }
        }
        if (modes.isEmpty()) {
            throw new IllegalArgumentException("List at least one mode");
        }
        return modes;
    }
}

/** Checks the property settings when proposed and at approval. */
@Component
class FaConfigValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    FaConfigValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return Fa.POLICY_KEY.equals(key) || Fa.MODES_KEY.equals(key) || Fa.THRESHOLD_KEY.equals(key) || Fa.TAG_FIELDS_KEY.equals(key)
                || Fa.IMAGES_KEY.equals(key) || Fa.LOW_VALUE_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        try {
            switch (key) {
                case Fa.POLICY_KEY -> FaSettings.parsePolicy(value, json);
                case Fa.MODES_KEY -> FaSettings.parseModes(value, json);
                case Fa.TAG_FIELDS_KEY -> FaSettings.parseTagFields(value, json);
                case Fa.IMAGES_KEY -> FaSettings.parseImages(value, json);
                default -> {
                    if (new BigDecimal(value.trim()).signum() <= 0) {
                        problems.add("The threshold must be a positive amount");
                    }
                }
            }
        } catch (NumberFormatException e) {
            problems.add("Give the threshold as an amount, e.g. 1234.56");
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage());
        }
        return problems;
    }
}

/** Writes the property card. */
@Component
class AssetHistory {

    private final AssetEventRepository events;
    private final BusinessClock clock;

    AssetHistory(AssetEventRepository events, BusinessClock clock) {
        this.events = events;
        this.clock = clock;
    }

    void record(Asset a, LocalDate date, String type, String docType, String docNo, BigDecimal amount, String remarks, Long by) {
        events.save(new AssetEvent(a, date, type, docType, docNo, amount, remarks, by, Instant.from(clock.now())));
    }
}
