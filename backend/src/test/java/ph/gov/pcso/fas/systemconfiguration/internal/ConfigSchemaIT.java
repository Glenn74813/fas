package ph.gov.pcso.fas.systemconfiguration.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Increment 161: the Settings catalogue groups every setting by module with its plain name, legal basis and the roles
 * that may change it; and each form's example value passes the module's own validator (the round trip the form editor
 * relies on: what the form writes is what the validator reads).
 */
class ConfigSchemaIT extends SqlServerIntegrationTest {

    /** Examples that cannot pass in the test database, and why. */
    static final Map<String, String> EXAMPLE_NEEDS_DEMO_DATA = Map.of();

    private static final java.util.regex.Pattern NO_CHART = java.util.regex.Pattern.compile(
            "does not exist in the chart|does not exist$|not an existing detail account|No account of the chart|not a postable, non-control account");

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ConfigSchemaRegistry registry;

    long maker;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        maker = fx.user("Settings Form Maker");
        fx.activeGrant(maker, "CONFIG_ADMIN");
    }

    @Test
    void catalogueGroupsEverySettingWithItsBasisAndWhoMayChangeIt() {
        var catalog = Actors.as(maker, () -> registry.catalog());
        assertThat(catalog.groups()).extracting(ConfigSchemaRegistry.GroupView::label).containsExactly("General ledger and closing", "AR and write-offs",
                "AP and tax", "Cash and checks", "Billing", "Budget", "Revenue allocation", "Notifications", "Integrations", "System");
        assertThat(catalog.settings()).hasSizeGreaterThan(90);
        assertThat(catalog.settings()).allSatisfy(s -> {
            assertThat(s.title()).isNotBlank();
            assertThat(s.legalBasis()).isNotBlank();
            assertThat(s.proposers()).contains("Configuration Maker", "Configuration Administrator");
            assertThat(s.approvers()).contains("Configuration Approver");
        });
        var writeOff = catalog.settings().stream().filter(s -> s.key().equals("ar.writeoff-policy")).findFirst().orElseThrow();
        assertThat(writeOff.group()).isEqualTo("AR");
        assertThat(writeOff.hasForm()).isTrue();
        var threshold = catalog.settings().stream().filter(s -> s.key().equals("ar.writeoff-threshold")).findFirst().orElseThrow();
        assertThat(threshold.groupLabel()).isEqualTo("AR and write-offs");
        assertThat(threshold.hasForm()).isFalse();
        // only settings that exist get a form
        assertThat(Actors.as(maker, () -> registry.schemas())).extracting(s -> s.key()).contains("ar.writeoff-policy", "ap.withholding-taxes");
    }

    @Test
    void everyFormsExamplePassesTheModulesOwnValidator() {
        var failures = new ArrayList<String>();
        for (var s : registry.all().values()) {
            if (EXAMPLE_NEEDS_DEMO_DATA.containsKey(s.key())) {
                continue;
            }
            var r = Actors.as(maker, () -> registry.check(s.key(), s.example()));
            // the test database has no chart of accounts: a code the PCSO chart has is reported missing here, and passes in DemoDataIT
            var problems = r.problems().stream().filter(p -> !NO_CHART.matcher(p).find()).toList();
            if (!problems.isEmpty() || !r.formProblems().isEmpty()) {
                failures.add(s.key() + ": " + problems + " " + r.formProblems());
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void theCheckReportsTheValidatorsAndTheFormsProblemsInPlainWords() {
        var r = Actors.as(maker, () -> registry.check("ar.impairment-rates", "[{\"overDays\":0,\"rate\":2}]"));
        assertThat(r.ok()).isFalse();
        assertThat(r.problems()).isNotEmpty();
        assertThat(r.formProblems()).contains("Rates by age, row 1: Loss rate must be at most 1");
    }
}
