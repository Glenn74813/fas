package ph.gov.pcso.fas.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 83 (TOR 8.1, 8.2): preferences with mandatory e-mails, SMS only to a verified number, quiet hours, approved
 * templates, delivery facts and the gateway's delivery reports, the delivery log with cancel and resend, SMS usage and
 * cost with the monthly quota alert. Through the simulated e-mail and SMS channels only: nothing leaves the test.
 * The SMS settings are approved from 1 January 2197 and the business date is moved there, so other tests (today) still
 * see SMS off.
 */
@Tag("MP-15-09")
class NotificationCenterIT extends SqlServerIntegrationTest {

    static final LocalDate FROM = LocalDate.of(2197, 1, 1);
    static final String TEMPLATES = """
            [{"category":"TASK_PENDING","subject":"[Action needed] {subject}","body":"Dear {name},\\n{body}","sms":"FAS: {subject}"}]""";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    NotificationApi notifications;
    @Autowired
    NotificationService service;
    @Autowired
    NotificationSettings settings;
    @Autowired
    DeliveryAdmin delivery;
    @Autowired
    DispatchJob dispatch;
    @Autowired
    SimulatedSmsSender sms;
    @Autowired
    SimulatedEmailSender email;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;
    @MockitoSpyBean
    BusinessClock clock;

    IdentityFixtures fx;
    long user;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.doReturn(FROM).when(clock).today();
        fx = new IdentityFixtures(ctx);
        approvedOnce("notifications.sms.categories", "TASK_PENDING,TASK_REMINDER,TASK_ESCALATED,TASK_REASSIGNED,WORKFLOW_OUTCOME");
        approvedOnce("notifications.sms.cost-per-segment", "0.5000");
        approvedOnce("notifications.sms.monthly-quota", "1");
        approvedOnce("notifications.sms.alert-percent", "80");
        approvedOnce("notifications.sms.provider-name", "Test gateway (synthetic)");
        approvedOnce(NotificationTemplates.KEY, TEMPLATES);
        user = fx.user("Notice Recipient " + UUID.randomUUID());
        sms.failWith = null;
        email.failWith = null;
    }

    /** Approves a setting from {@link #FROM} unless an earlier run did. */
    private void approvedOnce(String key, String value) {
        if (ctx.getBean(ConfigLookup.class).effective(key, FROM).isPresent()) {
            return;
        }
        long maker = fx.user("Notice Config Maker");
        long approver = fx.user("Notice Config Approver");
        fx.activeGrant(maker, "CONFIG_MAKER");
        fx.activeGrant(approver, "CONFIG_APPROVER");
        new ConfigTestSupport(ctx).approved(maker, approver, key, value, FROM);
    }

    private void notifyUser(String category, String subject) {
        tx.executeWithoutResult(s -> notifications.notify(new NotificationApi.Notice(user, category, subject, "Body of " + subject, "/tasks")));
    }

    private long count(String channel, String subject) {
        return jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND channel = :c AND subject LIKE :s").param("u", user)
                .param("c", channel).param("s", "%" + subject + "%").query(Long.class).single();
    }

    private void mobile(long who, String number) {
        jdbc.sql("UPDATE iam.fas_user SET mobile_number = :m WHERE id = :u").param("m", number).param("u", who).update();
    }

    private void verify(long who) {
        sms.sent.clear();
        Actors.as(who, () -> settings.sendCode());
        var text = jdbc.sql("SELECT TOP 1 body FROM ntf.notification WHERE recipient_user_id = :u AND category = 'SMS_VERIFY' ORDER BY id DESC")
                .param("u", who).query(String.class).single();
        var code = text.replaceAll(".*code is (\\d{6}).*", "$1");
        Actors.as(who, () -> settings.confirmCode(code));
    }

    private void drain() {
        while (dispatch.dispatch() > 0) {
            // keep going
        }
    }

    @Test
    void eMailFollowsPreferencesButApprovalsWaitingCannotBeTurnedOff() {
        Actors.as(user, () -> settings.update(new NotificationSettings.Update(null, null, true,
                List.of(new NotificationSettings.Choice("TASK_REMINDER", "EMAIL", false), new NotificationSettings.Choice("OTHER", "EMAIL", false)))));
        notifyUser("TASK_REMINDER", "Reminder pref");
        notifyUser("INTEGRATION", "Other pref");
        notifyUser("TASK_PENDING", "Pending pref");
        assertThat(count("IN_APP", "Reminder pref")).as("the bell always").isEqualTo(1);
        assertThat(count("EMAIL", "Reminder pref")).isZero();
        assertThat(count("EMAIL", "Other pref")).as("a module's own notice follows Other notices").isZero();
        assertThat(count("EMAIL", "Pending pref")).isEqualTo(1);
        assertThatThrownBy(() -> Actors.as(user, () -> settings.update(new NotificationSettings.Update(null, null, true,
                List.of(new NotificationSettings.Choice("TASK_PENDING", "EMAIL", false))))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("always sent by e-mail");
        var mine = Actors.as(user, () -> settings.mine());
        assertThat(mine.kinds()).filteredOn(k -> k.category().equals("TASK_PENDING")).singleElement()
                .satisfies(k -> assertThat(k.email().mandatory()).isTrue());
        assertThat(mine.kinds()).filteredOn(k -> k.category().equals("TASK_REMINDER")).singleElement()
                .satisfies(k -> assertThat(k.email().enabled()).isFalse());
    }

    @Test
    void approvedTemplatesWordTheEmailAndTheSms() {
        mobile(user, "09170000083");
        verify(user);
        notifyUser("TASK_PENDING", "Templated DV 83");
        var mail = jdbc.sql("SELECT subject + '|' + body FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'EMAIL' AND subject LIKE '%Templated DV 83%'")
                .param("u", user).query(String.class).single();
        assertThat(mail).startsWith("[Action needed] Templated DV 83|Dear Notice Recipient");
        var text = jdbc.sql("SELECT body FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'SMS' AND subject LIKE '%Templated DV 83%'")
                .param("u", user).query(String.class).single();
        assertThat(text).isEqualTo("FAS: Templated DV 83");
        // the in-system notice keeps the module's own words
        assertThat(jdbc.sql("SELECT subject FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'IN_APP' AND category = 'TASK_PENDING'")
                .param("u", user).query(String.class).single()).isEqualTo("Templated DV 83");
        var problems = new java.util.ArrayList<String>();
        NotificationTemplates.parse("[{\"category\":\"TASK_PENDING\",\"subject\":\"{amount}\"}]", new com.fasterxml.jackson.databind.ObjectMapper(), problems);
        assertThat(problems).anyMatch(p -> p.contains("unknown placeholder {amount}"));
    }

    @Test
    void smsGoesOnlyToAVerifiedNumberAndStopsWhenTheNumberChanges() {
        mobile(user, "09171234583");
        notifyUser("TASK_PENDING", "Before verifying");
        assertThat(count("SMS", "Before verifying")).as("unverified number").isZero();

        Actors.as(user, () -> settings.sendCode());
        assertThatThrownBy(() -> Actors.as(user, () -> settings.sendCode())).as("one code a minute").isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(user, () -> settings.confirmCode("000000x"))).isInstanceOf(Errors.RuleViolation.class);
        var text = jdbc.sql("SELECT TOP 1 body FROM ntf.notification WHERE recipient_user_id = :u AND category = 'SMS_VERIFY' ORDER BY id DESC")
                .param("u", user).query(String.class).single();
        var code = text.replaceAll(".*code is (\\d{6}).*", "$1");
        assertThat(Actors.as(user, () -> settings.confirmCode(code)).mobileVerified()).isTrue();
        assertThat(jdbc.sql("SELECT code_hash FROM ntf.user_setting WHERE user_id = :u").param("u", user).query(String.class).optional().orElse(null))
                .as("the code is not kept").isNull();

        notifyUser("TASK_PENDING", "After verifying");
        var row = jdbc.sql("SELECT body, segments FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'SMS' AND subject LIKE '%After verifying%'")
                .param("u", user).query((rs, n) -> new Object[] {rs.getString(1), rs.getInt(2)}).single();
        assertThat(SmsText.units((String) row[0])).isLessThanOrEqualTo(160 - NotificationService.SMS_PREFIX_RESERVE);
        assertThat(row[1]).isEqualTo(1);
        notifyUser("TASK_PROGRESS", "Not an SMS kind");
        assertThat(count("SMS", "Not an SMS kind")).as("not in the approved SMS kinds").isZero();

        mobile(user, "09179999983");
        notifyUser("TASK_PENDING", "After the number changed");
        assertThat(count("SMS", "After the number changed")).isZero();
    }

    @Test
    void quietHoursHoldTheSmsUntilTheyEnd() {
        mobile(user, "09171111183");
        verify(user);
        var now = java.time.ZonedDateTime.now(BusinessClock.BUSINESS_ZONE);
        var start = now.minusHours(1).toLocalTime().withSecond(0).withNano(0);
        var end = now.plusHours(2).toLocalTime().withSecond(0).withNano(0);
        Actors.as(user, () -> settings.update(new NotificationSettings.Update(start, end, true, List.of())));
        notifyUser("TASK_PENDING", "In quiet hours");
        var next = jdbc.sql("SELECT next_attempt_at FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'SMS' AND subject LIKE '%In quiet hours%'")
                .param("u", user).query(java.time.LocalDateTime.class).single().toInstant(ZoneOffset.UTC);
        assertThat(next).isAfter(Instant.now().plusSeconds(3600));
        assertThat(next.atZone(BusinessClock.BUSINESS_ZONE).toLocalTime()).isEqualTo(end);
        assertThat(count("EMAIL", "In quiet hours")).as("e-mail is not held").isEqualTo(1);
        assertThat(NotificationSettings.quietUntil(LocalTime.of(22, 0), LocalTime.of(6, 0),
                java.time.ZonedDateTime.of(2197, 1, 1, 23, 30, 0, 0, BusinessClock.BUSINESS_ZONE).toInstant()))
                .contains(java.time.ZonedDateTime.of(2197, 1, 2, 6, 0, 0, 0, BusinessClock.BUSINESS_ZONE).toInstant());
    }

    @Test
    void sentSmsRecordsProviderCostAndTheGatewaysDeliveryReport() {
        mobile(user, "09172222283");
        verify(user);
        // this month's alerts again, for this test
        jdbc.sql("DELETE FROM ntf.sms_quota_alert WHERE month_start = :m").param("m", YearMonth.now(BusinessClock.BUSINESS_ZONE).atDay(1)).update();
        long admin = fx.user("Delivery Admin " + UUID.randomUUID());
        fx.activeGrant(admin, "INTEGRATION_ADMIN");
        notifyUser("TASK_PENDING", "Delivered SMS 83");
        drain();
        var row = jdbc.sql("""
                SELECT status, provider, provider_message_id, unit_cost FROM ntf.notification
                WHERE recipient_user_id = :u AND channel = 'SMS' AND subject LIKE '%Delivered SMS 83%'""").param("u", user)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4)}).single();
        assertThat(row[0]).isEqualTo("SENT");
        assertThat((String) row[1]).startsWith("Simulator");
        assertThat((String) row[2]).startsWith("SIM-");
        assertThat((BigDecimal) row[3]).isEqualByComparingTo("0.50");

        // the gateway's delivery report: refused without the configured token
        var report = new NotificationCenterController.DeliveryReport((String) row[2], "DELIVRD", null);
        var off = new NotificationCenterController(settings, delivery, "", "X-FAS-DLR-Token");
        assertThat(off.deliveryReport(report, new MockHttpServletRequest()).getStatusCode().value()).isEqualTo(404);
        var on = new NotificationCenterController(settings, delivery, "dlr-test-token", "X-FAS-DLR-Token");
        var wrong = new MockHttpServletRequest();
        wrong.addHeader("X-FAS-DLR-Token", "guess");
        assertThat(on.deliveryReport(report, wrong).getStatusCode().value()).isEqualTo(401);
        var right = new MockHttpServletRequest();
        right.addHeader("X-FAS-DLR-Token", "dlr-test-token");
        assertThat(on.deliveryReport(report, right).getStatusCode().value()).isEqualTo(202);
        assertThat(on.deliveryReport(new NotificationCenterController.DeliveryReport("no-such-id", "DELIVRD", null), right).getStatusCode().value())
                .isEqualTo(404);
        assertThat(jdbc.sql("SELECT delivery_status FROM ntf.notification WHERE provider_message_id = :m").param("m", row[2]).query(String.class).single())
                .isEqualTo("DELIVERED");

        // usage and cost for budgeting the recurring cost (TOR 8.2), and the quota alert (quota 1 segment)
        var usage = Actors.as(admin, () -> delivery.usage(YearMonth.now(BusinessClock.BUSINESS_ZONE).getYear()));
        var month = YearMonth.now(BusinessClock.BUSINESS_ZONE).toString();
        assertThat(usage.months()).filteredOn(m -> m.month().equals(month)).singleElement().satisfies(m -> {
            assertThat(m.messages()).isPositive();
            assertThat(m.cost()).isPositive();
        });
        assertThat(usage.monthlyQuota()).isEqualTo(1L);
        assertThat(usage.rows()).anyMatch(r -> r.month().equals(month) && r.delivered() > 0);
        assertThat(usage.providerName()).isEqualTo("Test gateway (synthetic)");
        assertThat(usage.costPerSegment()).isEqualByComparingTo("0.50");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level IN ('THRESHOLD', 'QUOTA')").param("m", YearMonth.now(BusinessClock.BUSINESS_ZONE).atDay(1))
                .query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'SMS_USAGE' AND channel = 'IN_APP'")
                .param("u", admin).query(Integer.class).single()).isEqualTo(2);
        drain();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level IN ('THRESHOLD', 'QUOTA')").param("m", YearMonth.now(BusinessClock.BUSINESS_ZONE).atDay(1))
                .query(Integer.class).single()).as("once a month").isEqualTo(2);
    }

    /**
     * Increment 100 (CL-041): the monthly peso budget for SMS, alerted once a month at the alert percent and when used
     * up; the simulator's own delivery receipt (a number ending in 99 is not delivered). The budget takes effect in 2198,
     * so the quota test (2197) is not affected.
     */
    @Test
    void smsCostIsWatchedAgainstTheMonthlyBudgetAndTheSimulatorReportsDelivery() {
        var later = LocalDate.of(2198, 1, 1);
        if (ctx.getBean(ConfigLookup.class).effective(DeliveryAdmin.BUDGET_KEY, later).isEmpty()) {
            long maker = fx.user("Notice Config Maker");
            long approver = fx.user("Notice Config Approver");
            fx.activeGrant(maker, "CONFIG_MAKER");
            fx.activeGrant(approver, "CONFIG_APPROVER");
            new ConfigTestSupport(ctx).approved(maker, approver, DeliveryAdmin.BUDGET_KEY, "0.50", later);
        }
        org.mockito.Mockito.doReturn(later).when(clock).today();
        var month = YearMonth.now(BusinessClock.BUSINESS_ZONE).atDay(1);
        jdbc.sql("DELETE FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level IN ('BUDGET', 'BUDGET_PCT')").param("m", month).update();
        long admin = fx.user("Budget Delivery Admin " + UUID.randomUUID());
        fx.activeGrant(admin, "INTEGRATION_ADMIN");
        mobile(user, "09173333399");
        verify(user);
        notifyUser("TASK_PENDING", "Unreachable SMS 100");
        drain();
        assertThat(jdbc.sql("""
                SELECT delivery_status FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'SMS' AND subject LIKE '%Unreachable SMS 100%'""")
                .param("u", user).query(String.class).single()).as("the simulator's receipt for a number ending in 99").isEqualTo("UNDELIVERED");
        assertThat(jdbc.sql("SELECT alert_level FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level IN ('BUDGET', 'BUDGET_PCT')")
                .param("m", month).query(String.class).list()).containsExactlyInAnyOrder("BUDGET", "BUDGET_PCT");
        assertThat(jdbc.sql("SELECT budget FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level = 'BUDGET'").param("m", month)
                .query(BigDecimal.class).single()).isEqualByComparingTo("0.50");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'SMS_USAGE' AND channel = 'IN_APP' AND subject LIKE '%budget%'""")
                .param("u", admin).query(Integer.class).single()).isEqualTo(2);
        var usage = Actors.as(admin, () -> delivery.usage(YearMonth.now(BusinessClock.BUSINESS_ZONE).getYear()));
        assertThat(usage.monthlyBudget()).isEqualByComparingTo("0.50");
        assertThat(usage.alerts()).anyMatch(a -> a.contains("budget"));
        // once a month
        notifyUser("TASK_PENDING", "Second SMS 100");
        drain();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level IN ('BUDGET', 'BUDGET_PCT')").param("m", month)
                .query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void administratorsSeeTheLogCancelAndSendAgain() {
        long admin = fx.user("Delivery Manager " + UUID.randomUUID());
        fx.activeGrant(admin, "INTEGRATION_ADMIN");
        long reader = fx.user("Delivery Reader " + UUID.randomUUID());
        fx.activeGrant(reader, "AUDITOR");
        notifyUser("TASK_PENDING", "Cancel me 83");
        var id = jdbc.sql("SELECT public_id FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'EMAIL' AND subject LIKE '%Cancel me 83%'")
                .param("u", user).query(UUID.class).single();
        var log = Actors.as(reader, () -> delivery.log("EMAIL", "PENDING", null, null, false, 1000));
        assertThat(log).filteredOn(r -> r.id().equals(id)).singleElement().satisfies(r -> {
            assertThat(r.address()).startsWith("n***@").doesNotContain("notice.recipient");
            assertThat(r.kind()).isEqualTo("Approval waiting for you");
        });
        assertThatThrownBy(() -> Actors.as(reader, () -> delivery.cancel(id, "no"))).isInstanceOf(Errors.Forbidden.class);
        var cancelled = Actors.as(admin, () -> delivery.cancel(id, "Sent to the wrong office"));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        drain();
        assertThat(email.sent).noneMatch(m -> m.subject().contains("Cancel me 83"));
        var again = Actors.as(admin, () -> delivery.resend(id, "Office confirmed"));
        assertThat(again.status()).isEqualTo("PENDING");
        drain();
        assertThat(email.sent).anyMatch(m -> m.subject().contains("Cancel me 83") && "/tasks".equals(m.link()));
        assertThat(Actors.as(reader, () -> delivery.log(null, null, null, null, true, 1000))).noneMatch(r -> r.id().equals(id));
        assertThat(Actors.as(reader, () -> delivery.summary()).smsChannel()).startsWith("Simulator");
    }

    @Test
    void theEmailHasAnHtmlPartWithAButtonToTheTask() {
        var html = EmailLayout.html("Approval needed: DV <1>", "Line one\nLine & two", EmailLayout.url("https://fas.pcso.test/", "/tasks?task=1"));
        assertThat(html).contains("Approval needed: DV &lt;1&gt;", "<p style=\"margin:0 0 10px;font-size:14px;line-height:1.5\">Line &amp; two</p>",
                "href=\"https://fas.pcso.test/tasks?task=1\"", "Open in FAS");
        assertThat(EmailLayout.text("Body", null)).doesNotContain("Open in FAS");
        assertThat(SmsText.segments("x".repeat(161))).isEqualTo(2);
        assertThat(SmsText.segments("ñ".repeat(10) + "€")).isEqualTo(1);
        assertThat(SmsText.segments("Approval needed: ₱1,500")).as("the peso sign is not GSM: UCS-2").isEqualTo(1);
        assertThat(SmsText.fit("₱" + "a".repeat(100), 12)).hasSizeLessThanOrEqualTo(58);
        assertThat(DeliveryAdmin.deliveryStatus("DELIVRD")).isEqualTo("DELIVERED");
        assertThat(DeliveryAdmin.deliveryStatus("UNDELIV")).isEqualTo("UNDELIVERED");
    }
}
