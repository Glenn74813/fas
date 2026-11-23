package ph.gov.pcso.fas.notifications.internal;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Scheduled alerts (TOR 22.2.4): each user keeps their own subscriptions to the conditions modules offer
 * ({@link AlertSource}), daily, weekly on a chosen day or monthly on a chosen date. {@link AlertJob} runs the due ones.
 */
@Service
class AlertService {

    static final int MAX_ITEMS = 25;
    static final String CATEGORY = "SCHEDULED_ALERT";

    enum Frequency { DAILY, WEEKLY, MONTHLY }

    private final List<AlertSource> sources;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final NotificationApi notices;
    private final BusinessClock clock;
    private final AuditTrail audit;

    AlertService(List<AlertSource> sources, JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, UserDirectory users, NotificationApi notices,
            BusinessClock clock, AuditTrail audit) {
        this.sources = sources;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.notices = notices;
        this.clock = clock;
        this.audit = audit;
    }

    record SourceView(String code, String name, String description, Integer defaultDays) {
    }

    record SubscriptionView(UUID id, String sourceCode, String sourceName, Integer withinDays, String frequency, Integer weekday, Integer monthDay,
            boolean active, LocalDate lastRunOn, LocalDate lastSentOn, Integer lastCount, String schedule) {
    }

    record Input(String sourceCode, Integer withinDays, String frequency, Integer weekday, Integer monthDay) {
    }

    record Preview(String sourceName, List<AlertSource.Item> items, int total) {
    }

    /** Due on {@code today}: daily every day; weekly on its weekday; monthly on its date (the last day in shorter months). */
    static boolean due(Frequency f, Integer weekday, Integer monthDay, LocalDate today, LocalDate lastRun) {
        if (lastRun != null && !lastRun.isBefore(today)) {
            return false;
        }
        return switch (f) {
            case DAILY -> true;
            case WEEKLY -> weekday != null && today.getDayOfWeek() == DayOfWeek.of(weekday);
            case MONTHLY -> monthDay != null && today.getDayOfMonth() == Math.min(monthDay, today.with(TemporalAdjusters.lastDayOfMonth()).getDayOfMonth());
        };
    }

    static String schedule(Frequency f, Integer weekday, Integer monthDay) {
        return switch (f) {
            case DAILY -> "Every day";
            case WEEKLY -> "Every " + DayOfWeek.of(weekday).getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH);
            case MONTHLY -> "Monthly on day " + monthDay + (monthDay > 28 ? " (or the last day)" : "");
        };
    }

    @Transactional(readOnly = true)
    public List<SourceView> sources() {
        currentUser.requireId();
        return sources.stream().filter(s -> access.can(s.permission(), AccessGuard.Scope.ANY))
                .map(s -> new SourceView(s.code(), s.name(), s.description(), s.defaultDays()))
                .sorted(java.util.Comparator.comparing(SourceView::name)).toList();
    }

    @Transactional(readOnly = true)
    public List<SubscriptionView> mine() {
        var me = currentUser.requireId();
        return jdbc.sql("""
                SELECT public_id, source_code, within_days, frequency, weekday, month_day, active, last_run_on, last_sent_on, last_count
                FROM ntf.alert_subscription WHERE user_id = :me ORDER BY active DESC, created_at""").param("me", me).query((rs, n) -> {
                    var f = Frequency.valueOf(rs.getString(4));
                    Integer wd = rs.getObject(5, Integer.class);
                    Integer md = rs.getObject(6, Integer.class);
                    var code = rs.getString(2);
                    return new SubscriptionView(rs.getObject(1, UUID.class), code, source(code).map(AlertSource::name).orElse(code),
                            rs.getObject(3, Integer.class), f.name(), wd, md, rs.getBoolean(7), rs.getObject(8, LocalDate.class),
                            rs.getObject(9, LocalDate.class), rs.getObject(10, Integer.class), schedule(f, wd, md));
                }).list();
    }

    @Transactional
    public SubscriptionView subscribe(Input in) {
        var me = currentUser.requireId();
        var s = checked(in);
        var id = UUID.randomUUID();
        var f = Frequency.valueOf(in.frequency().trim().toUpperCase(Locale.ROOT));
        jdbc.sql("""
                INSERT INTO ntf.alert_subscription (public_id, user_id, source_code, within_days, frequency, weekday, month_day, active, created_at, row_version)
                VALUES (:id, :me, :src, :days, :f, :wd, :md, 1, SYSUTCDATETIME(), 0)""").param("id", id).param("me", me).param("src", s.code())
                .param("days", s.defaultDays() == null ? null : in.withinDays() == null ? s.defaultDays() : in.withinDays()).param("f", f.name())
                .param("wd", f == Frequency.WEEKLY ? in.weekday() : null).param("md", f == Frequency.MONTHLY ? in.monthDay() : null).update();
        audit.record(AuditEntry.of("notifications", "alerts", "ALERT_SUBSCRIBED").object("AlertSubscription", id).after(in).build());
        return mine().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public SubscriptionView update(UUID id, Input in, boolean active) {
        var me = currentUser.requireId();
        var s = checked(in);
        var f = Frequency.valueOf(in.frequency().trim().toUpperCase(Locale.ROOT));
        var n = jdbc.sql("""
                UPDATE ntf.alert_subscription SET source_code = :src, within_days = :days, frequency = :f, weekday = :wd, month_day = :md, active = :a,
                    row_version = row_version + 1
                WHERE public_id = :id AND user_id = :me""").param("src", s.code())
                .param("days", s.defaultDays() == null ? null : in.withinDays() == null ? s.defaultDays() : in.withinDays()).param("f", f.name())
                .param("wd", f == Frequency.WEEKLY ? in.weekday() : null).param("md", f == Frequency.MONTHLY ? in.monthDay() : null)
                .param("a", active).param("id", id).param("me", me).update();
        if (n == 0) {
            throw new Errors.NotFound("Alert");
        }
        audit.record(AuditEntry.of("notifications", "alerts", active ? "ALERT_CHANGED" : "ALERT_STOPPED").object("AlertSubscription", id).after(in).build());
        return mine().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    /** What an alert would list today, without sending anything. */
    @Transactional(readOnly = true)
    public Preview preview(String code, Integer withinDays) {
        currentUser.requireId();
        var s = source(code).orElseThrow(() -> new Errors.NotFound("Alert"));
        access.require(s.permission());
        var items = s.items(clock.today(), s.defaultDays() == null ? null : withinDays == null ? s.defaultDays() : withinDays);
        return new Preview(s.name(), items.stream().limit(MAX_ITEMS).toList(), items.size());
    }

    record Due(long id, long userId, String sourceCode, Integer withinDays, Frequency frequency, Integer weekday, Integer monthDay, LocalDate lastRun) {
    }

    List<Due> active() {
        return jdbc.sql("SELECT id, user_id, source_code, within_days, frequency, weekday, month_day, last_run_on FROM ntf.alert_subscription WHERE active = 1")
                .query((rs, n) -> new Due(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getObject(4, Integer.class), Frequency.valueOf(rs.getString(5)),
                        rs.getObject(6, Integer.class), rs.getObject(7, Integer.class), rs.getObject(8, LocalDate.class))).list();
    }

    /**
     * Runs one subscription if it is due and no other node has claimed it today; returns how many items were sent
     * (0 when nothing matched or it was not this node's to run, -1 when the subscriber may no longer see the source).
     */
    @Transactional
    int run(Due d, LocalDate today) {
        if (!due(d.frequency(), d.weekday(), d.monthDay(), today, d.lastRun())) {
            return 0;
        }
        var claimed = jdbc.sql("""
                UPDATE ntf.alert_subscription SET last_run_on = :t WHERE id = :id AND active = 1 AND (last_run_on IS NULL OR last_run_on < :t)""")
                .param("t", today).param("id", d.id()).update();
        if (claimed == 0) {
            return 0;
        }
        var source = source(d.sourceCode()).orElse(null);
        var allowed = source != null && users.holders(source.permission(), AccessGuard.Scope.ANY).stream().anyMatch(u -> u.id() == d.userId());
        if (!allowed) {
            jdbc.sql("UPDATE ntf.alert_subscription SET last_count = NULL WHERE id = :id").param("id", d.id()).update();
            return -1;
        }
        var items = source.items(today, d.withinDays());
        jdbc.sql("UPDATE ntf.alert_subscription SET last_count = :c, last_sent_on = CASE WHEN :c > 0 THEN :t ELSE last_sent_on END WHERE id = :id")
                .param("c", items.size()).param("t", today).param("id", d.id()).update();
        if (items.isEmpty()) {
            return 0;
        }
        var body = new StringBuilder();
        items.stream().limit(MAX_ITEMS).forEach(i -> body.append("• ").append(i.text()).append('\n'));
        if (items.size() > MAX_ITEMS) {
            body.append("… and ").append(items.size() - MAX_ITEMS).append(" more.\n");
        }
        var link = items.stream().map(AlertSource.Item::link).filter(java.util.Objects::nonNull).findFirst().orElse("/alerts");
        notices.notify(new NotificationApi.Notice(d.userId(), CATEGORY, source.name() + ": " + items.size() + (items.size() == 1 ? " item" : " items"),
                body.toString().trim(), link));
        return items.size();
    }

    private AlertSource checked(Input in) {
        if (in == null || in.sourceCode() == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose what to be alerted about");
        }
        var s = source(in.sourceCode()).orElseThrow(() -> new Errors.NotFound("Alert"));
        access.require(s.permission());
        Frequency f;
        try {
            f = Frequency.valueOf(in.frequency() == null ? "" : in.frequency().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_FREQUENCY", "Choose daily, weekly or monthly");
        }
        if (f == Frequency.WEEKLY && (in.weekday() == null || in.weekday() < 1 || in.weekday() > 7)) {
            throw new Errors.RuleViolation("INVALID_WEEKDAY", "Choose the day of the week");
        }
        if (f == Frequency.MONTHLY && (in.monthDay() == null || in.monthDay() < 1 || in.monthDay() > 31)) {
            throw new Errors.RuleViolation("INVALID_MONTH_DAY", "Choose a day of the month from 1 to 31");
        }
        if (in.withinDays() != null && (in.withinDays() < 0 || in.withinDays() > 730)) {
            throw new Errors.RuleViolation("INVALID_DAYS", "Look ahead 0 to 730 days");
        }
        return s;
    }

    private java.util.Optional<AlertSource> source(String code) {
        return sources.stream().filter(s -> s.code().equals(code)).findFirst();
    }
}
