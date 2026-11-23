package ph.gov.pcso.fas.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Scheduled alerts on SQL Server (TOR 22.2.4): subscriptions per user, one notice per due run listing what matches,
 * none when nothing does or the subscriber lost the permission, and never twice a day. A synthetic source stands in
 * for the module conditions; the real property and inventory sources are checked to run.
 */
@Import(ScheduledAlertsIT.Probe.class)
@Tag("TOR-22.2.4")
class ScheduledAlertsIT extends SqlServerIntegrationTest {

    static final AtomicReference<List<AlertSource.Item>> ITEMS = new AtomicReference<>(List.of());

    @TestConfiguration
    static class Probe {
        @Bean
        AlertSource probeAlert() {
            return new AlertSource() {
                public String code() {
                    return "TEST_PROBE";
                }

                public String name() {
                    return "Synthetic test alert";
                }

                public String description() {
                    return "whatever the test sets";
                }

                public String permission() {
                    return "inv:read";
                }

                public Integer defaultDays() {
                    return 10;
                }

                public List<Item> items(LocalDate today, Integer withinDays) {
                    return ITEMS.get();
                }
            };
        }
    }

    @Autowired
    ApplicationContext ctx;
    @Autowired
    AlertService alerts;
    @Autowired
    AlertJob job;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    BusinessClock clock;

    long supply, nobody;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        supply = fx.user("Supply Officer");
        fx.activeGrant(supply, "SUPPLY_OFFICER");
        nobody = fx.user("No Roles");
    }

    private long notices(long user) {
        return jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = :c AND channel = 'IN_APP'")
                .param("u", user).param("c", AlertService.CATEGORY).query(Long.class).single();
    }

    @Test
    void aDueAlertSendsOneNoticeListingWhatMatchesOnceADay() {
        assertThat(Actors.as(supply, () -> alerts.sources())).extracting(AlertService.SourceView::code)
                .contains("TEST_PROBE", "INV_REORDER", "INV_EXPIRY").doesNotContain("FA_WARRANTY", "FA_LEASE");
        var sub = Actors.as(supply, () -> alerts.subscribe(new AlertService.Input("TEST_PROBE", null, "daily", null, null)));
        assertThat(sub.withinDays()).isEqualTo(10);
        assertThat(sub.schedule()).isEqualTo("Every day");

        ITEMS.set(List.of(new AlertSource.Item("Synthetic item A", "/inventory"), new AlertSource.Item("Synthetic item B", null)));
        job.runDue();
        assertThat(notices(supply)).isEqualTo(1);
        var body = jdbc.sql("SELECT TOP 1 subject + '|' + body FROM ntf.notification WHERE recipient_user_id = :u AND category = :c ORDER BY id DESC")
                .param("u", supply).param("c", AlertService.CATEGORY).query(String.class).single();
        assertThat(body).isEqualTo("Synthetic test alert: 2 items|• Synthetic item A\n• Synthetic item B");
        job.runDue(); // not twice the same day
        assertThat(notices(supply)).isEqualTo(1);
        var mine = Actors.as(supply, () -> alerts.mine()).stream().filter(s -> s.id().equals(sub.id())).findFirst().orElseThrow();
        assertThat(mine.lastRunOn()).isEqualTo(clock.today());
        assertThat(mine.lastCount()).isEqualTo(2);

        // tomorrow-equivalent: nothing matches, so nothing is sent
        jdbc.sql("UPDATE ntf.alert_subscription SET last_run_on = DATEADD(DAY, -1, last_run_on) WHERE public_id = :id").param("id", sub.id()).update();
        ITEMS.set(List.of());
        job.runDue();
        assertThat(notices(supply)).isEqualTo(1);

        // stopped alerts do not run
        jdbc.sql("UPDATE ntf.alert_subscription SET last_run_on = NULL WHERE public_id = :id").param("id", sub.id()).update();
        ITEMS.set(List.of(new AlertSource.Item("Synthetic item C", null)));
        Actors.as(supply, () -> alerts.update(sub.id(), new AlertService.Input("TEST_PROBE", 5, "WEEKLY", 1, null), false));
        job.runDue();
        assertThat(notices(supply)).isEqualTo(1);
        ITEMS.set(List.of());
    }

    @Test
    void aSubscriberWhoLostThePermissionGetsNothingAndBadInputIsRefused() {
        var lost = new IdentityFixtures(ctx).user("Former Supply Officer");
        jdbc.sql("""
                INSERT INTO ntf.alert_subscription (public_id, user_id, source_code, within_days, frequency, active, created_at, row_version)
                VALUES (NEWID(), :u, 'TEST_PROBE', 10, 'DAILY', 1, SYSUTCDATETIME(), 0)""").param("u", lost).update();
        ITEMS.set(List.of(new AlertSource.Item("Synthetic item", null)));
        job.runDue();
        assertThat(notices(lost)).isZero();
        ITEMS.set(List.of());

        assertThatThrownBy(() -> Actors.as(nobody, () -> alerts.subscribe(new AlertService.Input("TEST_PROBE", null, "DAILY", null, null))))
                .isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(supply, () -> alerts.subscribe(new AlertService.Input("TEST_PROBE", null, "WEEKLY", 9, null))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(supply, () -> alerts.subscribe(new AlertService.Input("TEST_PROBE", null, "HOURLY", null, null))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(supply, () -> alerts.subscribe(new AlertService.Input("NOPE", null, "DAILY", null, null))))
                .isInstanceOf(Errors.NotFound.class);
        // another user's alert cannot be changed
        var other = Actors.as(supply, () -> alerts.subscribe(new AlertService.Input("INV_REORDER", null, "MONTHLY", null, 31)));
        var fx = new IdentityFixtures(ctx);
        var colleague = fx.user("Colleague");
        fx.activeGrant(colleague, "SUPPLY_OFFICER");
        assertThatThrownBy(() -> Actors.as(colleague, () -> alerts.update(other.id(), new AlertService.Input("INV_REORDER", null, "DAILY", null, null), true)))
                .isInstanceOf(Errors.NotFound.class);
        assertThat(other.withinDays()).isNull(); // the reorder list has no window
    }

    @Test
    void theModuleSourcesRunAndPreview() {
        var fx = new IdentityFixtures(ctx);
        var property = fx.user("Property Officer");
        fx.activeGrant(property, "PROPERTY_OFFICER");
        for (var code : List.of("FA_WARRANTY", "FA_INSURANCE", "FA_LEASE")) {
            var p = Actors.as(property, () -> alerts.preview(code, 30));
            assertThat(p.total()).isGreaterThanOrEqualTo(0);
        }
        for (var code : List.of("INV_REORDER", "INV_EXPIRY")) {
            assertThat(Actors.as(supply, () -> alerts.preview(code, null)).sourceName()).isNotBlank();
        }
        assertThatThrownBy(() -> Actors.as(supply, () -> alerts.preview("FA_LEASE", 30))).isInstanceOf(Errors.Forbidden.class);
    }
}
