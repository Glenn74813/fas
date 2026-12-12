package ph.gov.pcso.fas.systemconfiguration.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.PermissionCatalog;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * The forms of structured settings that the modules contribute (Increment 161), and the Settings catalogue: every setting
 * with its module group, plain name and description, legal basis or placeholder note, and the roles that may propose and
 * approve it.
 */
@Service
class ConfigSchemaRegistry {

    /** Administrators who may see and edit a setting's value as raw JSON on Settings (V17_1). */
    static final String RAW = "cfg:config:raw";

    /** Group of a setting no form names, by its key's prefix (longest first). */
    private static final Map<String, ConfigSchema.Group> BY_PREFIX = new LinkedHashMap<>();

    static {
        var g = BY_PREFIX;
        g.put("intg.", ConfigSchema.Group.INTEGRATIONS);
        g.put("notifications.", ConfigSchema.Group.NOTIFICATIONS);
        g.put("ntf.", ConfigSchema.Group.NOTIFICATIONS);
        g.put("accounting.", ConfigSchema.Group.GL);
        g.put("acct.", ConfigSchema.Group.GL);
        g.put("fr.", ConfigSchema.Group.GL);
        g.put("fa.", ConfigSchema.Group.GL);
        g.put("tax.", ConfigSchema.Group.GL);
        g.put("ar.", ConfigSchema.Group.AR);
        g.put("ap.", ConfigSchema.Group.AP);
        g.put("sup.", ConfigSchema.Group.AP);
        g.put("proc.", ConfigSchema.Group.AP);
        g.put("cash.", ConfigSchema.Group.CASH);
        g.put("checks.", ConfigSchema.Group.CASH);
        g.put("brec.", ConfigSchema.Group.CASH);
        g.put("bill.", ConfigSchema.Group.BILLING);
        g.put("bir.", ConfigSchema.Group.BILLING);
        g.put("bud.", ConfigSchema.Group.BUDGET);
        g.put("budget.", ConfigSchema.Group.BUDGET);
        g.put("inv.", ConfigSchema.Group.BUDGET);
        g.put("rev.", ConfigSchema.Group.REVENUE);
    }

    private static final Pattern BASIS = Pattern.compile(
            "\\(([^()]*(?:TOR|RA |COA|NIRC|PFRS|PAS |GAM|EO |RR |RMC|Circular|Sec\\.|IRR|BSP|PD )[^()]*)\\)");

    private final ConfigService config;
    private final PermissionCatalog permissions;
    private final SettingWording wording;
    private final ObjectMapper json;
    private Map<String, ConfigSchema> schemas = Map.of();

    ConfigSchemaRegistry(ConfigService config, PermissionCatalog permissions, SettingWording wording, ObjectMapper json) {
        this.config = config;
        this.permissions = permissions;
        this.wording = wording;
        this.json = json;
    }

    @Autowired(required = false)
    void setContributors(List<ConfigSchemaContributor> contributors) {
        this.schemas = index(contributors);
    }

    /**
     * Every contributed form by key. A key contributed twice keeps the first form and is logged (the completeness test
     * fails on it), so two builders adding a form for the same setting never stop the application.
     */
    static Map<String, ConfigSchema> index(List<ConfigSchemaContributor> contributors) {
        var out = new java.util.TreeMap<String, ConfigSchema>();
        for (var c : contributors) {
            for (var s : c.schemas()) {
                if (out.putIfAbsent(s.key(), s) != null) {
                    org.slf4j.LoggerFactory.getLogger(ConfigSchemaRegistry.class).warn("Two forms for setting {}; the first is used", s.key());
                }
            }
        }
        return java.util.Collections.unmodifiableMap(out);
    }

    static ConfigSchema.Group groupOf(String key) {
        return BY_PREFIX.entrySet().stream().filter(e -> key.startsWith(e.getKey())).map(Map.Entry::getValue).findFirst()
                .orElse(ConfigSchema.Group.SYSTEM);
    }

    /** One group of the Settings screen. */
    record GroupView(String code, String label) {
    }

    /**
     * A setting on the Settings screen.
     *
     * @param title      plain name
     * @param legalBasis the law or standard it follows, or what PCSO has to confirm about its placeholder
     * @param proposers  roles that may propose a value
     * @param approvers  roles that may approve it (always a different person: SOD-06)
     * @param hasForm    whether a form is drawn for it (otherwise a single field of its value type)
     */
    record SettingView(String key, String group, String groupLabel, String title, String description, String valueType, String scopeType,
            String legalBasis, List<String> proposers, List<String> approvers, boolean hasForm) {
    }

    record Catalog(List<GroupView> groups, List<SettingView> settings) {
    }

    @Transactional(readOnly = true)
    public Catalog catalog() {
        var keys = config.keys(); // checks cfg:config:read
        var proposers = permissions.rolesHolding(ConfigService.PROPOSE);
        var approvers = permissions.rolesHolding(ConfigService.APPROVE);
        var out = new ArrayList<SettingView>();
        for (var k : keys) {
            var s = schemas.get(k.key());
            var group = s != null ? s.group() : groupOf(k.key());
            var title = s != null ? s.title() : SettingWording.shortName(k.description());
            String basis;
            if (s != null && s.legalBasis() != null) {
                basis = s.legalBasis();
            } else if (k.placeholderNote() != null) {
                basis = "Placeholder: " + k.placeholderNote();
            } else {
                var m = BASIS.matcher(k.description());
                basis = m.find() ? m.group(1) : "PCSO policy: no law fixes this value; it is set and approved on Settings (maker-checker)";
            }
            out.add(new SettingView(k.key(), group.name(), group.label(), title, k.description(), k.valueType(), k.scopeType(), basis, proposers,
                    approvers, s != null && "JSON".equals(k.valueType())));
        }
        var groups = java.util.Arrays.stream(ConfigSchema.Group.values()).map(g -> new GroupView(g.name(), g.label())).toList();
        return new Catalog(groups, out);
    }

    /** The forms of the settings that exist (a contributed key without a setting yet is left out). */
    @Transactional(readOnly = true)
    public List<ConfigSchema> schemas() {
        var existing = config.keys().stream().map(ConfigService.KeyView::key).collect(java.util.stream.Collectors.toSet());
        return schemas.values().stream().filter(s -> existing.contains(s.key())).toList();
    }

    Map<String, ConfigSchema> all() {
        return schemas;
    }

    /**
     * @param problems     what the setting's own checks find (the same as on submission), in plain words
     * @param formProblems what its form finds, field by field (advice only)
     */
    record CheckResult(boolean ok, List<String> problems, List<String> formProblems) {
    }

    @Transactional(readOnly = true)
    public CheckResult check(String key, String value) {
        var problems = config.check(key, value).stream().map(wording::reword).toList();
        var form = new ArrayList<String>();
        var s = schemas.get(key);
        if (s != null && value != null && !value.isBlank()) {
            try {
                form.addAll(ConfigSchemaCheck.check(s.root(), json.readTree(value)));
            } catch (Exception e) {
                // not JSON: already reported by the setting's checks
            }
        }
        return new CheckResult(problems.isEmpty(), problems, form);
    }
}

/** Settings catalogue, forms and the "Check" of a value before it is submitted (Increment 161). */
@RestController
@RequestMapping("/api/v1/config")
class ConfigSchemaController {

    private final ConfigSchemaRegistry registry;

    ConfigSchemaController(ConfigSchemaRegistry registry) {
        this.registry = registry;
    }

    @GetMapping("/catalog")
    public ConfigSchemaRegistry.Catalog catalog() {
        return registry.catalog();
    }

    @GetMapping("/schemas")
    public List<ConfigSchema> schemas() {
        return registry.schemas();
    }

    record CheckInput(@NotBlank String key, @NotNull @Size(max = 4000) String value) {
    }

    @PostMapping("/check")
    public ConfigSchemaRegistry.CheckResult check(@Valid @RequestBody CheckInput body) {
        return registry.check(body.key(), body.value());
    }
}
