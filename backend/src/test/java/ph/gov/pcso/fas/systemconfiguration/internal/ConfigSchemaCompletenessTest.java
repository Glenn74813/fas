package ph.gov.pcso.fas.systemconfiguration.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * Increment 161: every JSON setting the migrations define has a form (or is on the allow-list below with its reason),
 * every form names an existing setting, no setting has two forms, each form is well built, and each form's example value
 * fits its own form. The validator round trip (each example passes the module's own checks) is in ConfigSchemaIT.
 */
class ConfigSchemaCompletenessTest {

    /** JSON settings without a form, and why. Keep it short: a setting listed here is edited as raw JSON by administrators only. */
    static final Map<String, String> NO_FORM = Map.of();

    private static final Pattern KEY_ROW = Pattern.compile(
            "\\(\\s*'([a-z][a-z0-9]*(?:\\.[a-zA-Z0-9_-]+)+)'\\s*,\\s*N?'(?:[^']|'')*'\\s*,\\s*'(STRING|INTEGER|DECIMAL|BOOLEAN|DATE|JSON)'\\s*,\\s*'(?:GLOBAL|ORG_UNIT|FUND)'");

    static List<ConfigSchemaContributor> contributors;
    static Map<String, String> settings; // key -> value type, from the migrations

    @BeforeAll
    static void load() throws Exception {
        var scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AssignableTypeFilter(ConfigSchemaContributor.class));
        contributors = new ArrayList<>();
        for (var bd : scan.findCandidateComponents("ph.gov.pcso.fas")) {
            var type = Class.forName(bd.getBeanClassName());
            var ctor = type.getDeclaredConstructor();
            ctor.setAccessible(true);
            contributors.add((ConfigSchemaContributor) ctor.newInstance());
        }
        settings = migrationSettings();
    }

    static Map<String, String> migrationSettings() throws IOException {
        var out = new TreeMap<String, String>();
        try (var files = Files.list(Path.of("src/main/resources/db/migration"))) {
            for (var f : files.filter(p -> p.toString().endsWith(".sql")).sorted().toList()) {
                var m = KEY_ROW.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) {
                    out.put(m.group(1), m.group(2));
                }
            }
        }
        return out;
    }

    private static Map<String, ConfigSchema> forms() {
        return ConfigSchemaRegistry.index(contributors);
    }

    @Test
    void everyJsonSettingHasAFormOrAReason() {
        assertThat(settings).hasSizeGreaterThan(90);
        var missing = settings.entrySet().stream().filter(e -> e.getValue().equals("JSON")).map(Map.Entry::getKey)
                .filter(k -> !forms().containsKey(k) && !NO_FORM.containsKey(k)).toList();
        assertThat(missing).as("JSON settings without a form").isEmpty();
    }

    @Test
    void everyFormNamesAnExistingJsonSettingOnce() {
        var counts = new HashMap<String, Integer>();
        contributors.forEach(c -> c.schemas().forEach(s -> counts.merge(s.key(), 1, Integer::sum)));
        assertThat(counts.entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).toList()).as("settings with two forms").isEmpty();
        for (var key : counts.keySet()) {
            assertThat(settings.get(key)).as("value type of " + key).isEqualTo("JSON");
        }
    }

    @Test
    void groupsFollowTheModules() {
        var f = forms();
        assertThat(f.get("ar.writeoff-policy").group()).isEqualTo(ConfigSchema.Group.AR);
        assertThat(f.get("ap.withholding-taxes").group()).isEqualTo(ConfigSchema.Group.AP);
        assertThat(f.get("rev.allocation-rules").group()).isEqualTo(ConfigSchema.Group.REVENUE);
        assertThat(ConfigSchemaRegistry.groupOf("checks.stale-after-days")).isEqualTo(ConfigSchema.Group.CASH);
        assertThat(ConfigSchemaRegistry.groupOf("notifications.sms.monthly-budget")).isEqualTo(ConfigSchema.Group.NOTIFICATIONS);
        assertThat(ConfigSchemaRegistry.groupOf("numbering.JEV.format")).isEqualTo(ConfigSchema.Group.SYSTEM);
        // every module group the screen offers has at least one form
        var used = f.values().stream().map(ConfigSchema::group).collect(java.util.stream.Collectors.toSet());
        assertThat(used).contains(ConfigSchema.Group.GL, ConfigSchema.Group.AR, ConfigSchema.Group.AP, ConfigSchema.Group.CASH, ConfigSchema.Group.BILLING,
                ConfigSchema.Group.BUDGET, ConfigSchema.Group.REVENUE, ConfigSchema.Group.NOTIFICATIONS, ConfigSchema.Group.INTEGRATIONS);
    }

    @Test
    void formsAreWellBuiltAndTheirExamplesFit() throws Exception {
        var json = new ObjectMapper();
        for (var s : forms().values()) {
            assertThat(s.title()).as("title of " + s.key()).isNotBlank();
            assertThat(s.help()).as("help of " + s.key()).isNotBlank();
            assertThat(s.legalBasis()).as("legal basis of " + s.key()).isNotBlank();
            wellBuilt(s.key(), s.root(), true);
            var problems = ConfigSchemaCheck.check(s.root(), json.readTree(s.example()));
            assertThat(problems).as("example of " + s.key()).isEmpty();
        }
    }

    private static void wellBuilt(String key, ConfigSchema.Field f, boolean root) {
        var where = key + " " + f.name();
        if (!root) {
            assertThat(f.label()).as("label of " + where).isNotBlank();
        }
        switch (f.kind()) {
            case ENUM -> assertThat(f.options()).as("choices of " + where).isNotEmpty();
            case PICK -> assertThat(f.picker()).as("picker of " + where).isNotNull();
            case LIST -> wellBuilt(key, f.item(), false);
            case MAP -> {
                wellBuilt(key, f.key(), false);
                wellBuilt(key, f.item(), false);
                assertThat(Set.of(ConfigSchema.Kind.TEXT, ConfigSchema.Kind.ENUM, ConfigSchema.Kind.PICK)).as("map key of " + where).contains(f.key().kind());
            }
            case TABLE, OBJECT -> {
                assertThat(f.fields()).as("fields of " + where).isNotEmpty();
                f.fields().forEach(c -> {
                    assertThat(c.name()).as("field name in " + where).isNotBlank();
                    wellBuilt(key, c, false);
                });
            }
            default -> {
            }
        }
    }

    @Test
    void theCheckWordsProblemsByLabelAndRow() throws Exception {
        var s = forms().get("ap.withholding-taxes");
        var problems = ConfigSchemaCheck.check(s.root(), new ObjectMapper().readTree(
                "[{\"code\":\"A\",\"rate\":1.5,\"base\":\"GROSS\",\"rounding\":\"HALF_UP\",\"categories\":[\"GOODS\"]},{\"code\":\"A\",\"base\":\"X\",\"rounding\":\"HALF_UP\",\"categories\":[]}]"));
        assertThat(problems).contains("Taxes, row 1: Rate must be at most 1", "Taxes, row 2: Rate is required",
                "Taxes, row 2: Base must be one of: Gross amount, Net of VAT, Excluding VAT", "Taxes, row 2: Supplier tax categories needs at least one entry",
                "Taxes: Code: A appears in more than one row");
    }
}
