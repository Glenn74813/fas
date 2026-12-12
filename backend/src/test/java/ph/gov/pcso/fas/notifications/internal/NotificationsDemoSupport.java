package ph.gov.pcso.fas.notifications.internal;

import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;

/** Scheduled alerts for the demo portal: subscriptions as their users set them, and today's run of a user's daily ones (synthetic). */
public final class NotificationsDemoSupport {

    private final ApplicationContext ctx;

    public NotificationsDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Subscribes {@code user} to an alert source: DAILY, WEEKLY (weekday 1-7) or MONTHLY (day 1-31). */
    public void subscribe(long user, String source, Integer withinDays, String frequency, Integer weekday, Integer monthDay) {
        Actors.as(user, () -> ctx.getBean(AlertService.class).subscribe(new AlertService.Input(source, withinDays, frequency, weekday, monthDay)));
    }

    /** Runs the daily summary of waiting approvals for {@code day}, as the morning job would; how many were sent. */
    public int runDigest(java.time.LocalDate day) {
        return ctx.getBean(DigestJob.class).run(day);
    }

    /** Sends the queued e-mail and SMS now (through the simulators), as the dispatcher would; how many were attempted. */
    public int dispatch() {
        int total = 0;
        for (int n = ctx.getBean(DispatchJob.class).dispatch(); n > 0; n = ctx.getBean(DispatchJob.class).dispatch()) {
            total += n;
        }
        return total;
    }

    /** {@code user} chooses quiet hours and turns e-mail or SMS off for some kinds of notice ({@code "KIND:CHANNEL"}), on their settings screen. */
    public void settings(long user, java.time.LocalTime quietStart, java.time.LocalTime quietEnd, boolean digest, java.util.List<String> off) {
        var choices = off.stream().map(c -> new NotificationSettings.Choice(c.split(":")[0], c.split(":")[1], false)).toList();
        Actors.as(user, () -> ctx.getBean(NotificationSettings.class).update(new NotificationSettings.Update(quietStart, quietEnd, digest, choices)));
    }

    /** {@code user} verifies their mobile number with the code the simulator sent them, on their settings screen. */
    public void verifyMobile(long user) {
        var settings = ctx.getBean(NotificationSettings.class);
        Actors.as(user, () -> settings.sendCode());
        var text = ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class)
                .sql("SELECT TOP 1 body FROM ntf.notification WHERE recipient_user_id = :u AND category = 'SMS_VERIFY' ORDER BY id DESC")
                .param("u", user).query(String.class).single();
        Actors.as(user, () -> settings.confirmCode(text.replaceAll(".*code is (\\d{6}).*", "$1")));
    }

    /** Runs today's due alerts of {@code user}, as the daily job would, so the notices are in the bell; how many were sent. */
    public int runDue(long user) {
        var alerts = ctx.getBean(AlertService.class);
        var today = ctx.getBean(BusinessClock.class).today();
        return (int) alerts.active().stream().filter(d -> d.userId() == user).filter(d -> alerts.run(d, today) > 0).count();
    }
}
