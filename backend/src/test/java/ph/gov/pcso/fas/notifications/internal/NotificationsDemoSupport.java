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

    /** Runs today's due alerts of {@code user}, as the daily job would, so the notices are in the bell; how many were sent. */
    public int runDue(long user) {
        var alerts = ctx.getBean(AlertService.class);
        var today = ctx.getBean(BusinessClock.class).today();
        return (int) alerts.active().stream().filter(d -> d.userId() == user).filter(d -> alerts.run(d, today) > 0).count();
    }
}
