package ph.gov.pcso.fas.notifications.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The e-mail and SMS delivery log for administrators (status, attempts, errors, the gateway's delivery reports; cancel
 * or send again), the gateway's delivery reports, and the SMS usage and cost report with its monthly quota alert
 * (TOR 8.1, 8.2; CL-041). Addresses are masked (RA 10173).
 */
@Service
class DeliveryAdmin {

    static final String READ = "ntf:delivery:read";
    static final String MANAGE = "ntf:delivery:manage";
    static final String COST_KEY = "notifications.sms.cost-per-segment";
    static final String QUOTA_KEY = "notifications.sms.monthly-quota";
    static final String ALERT_KEY = "notifications.sms.alert-percent";
    static final String STOP_KEY = "notifications.sms.stop-at-quota";
    static final String PROVIDER_KEY = "notifications.sms.provider-name";
    static final String BUDGET_KEY = "notifications.sms.monthly-budget";
    static final int DEFAULT_ALERT_PERCENT = 80;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final NotificationRepository repo;
    private final ConfigLookup config;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final UserDirectory users;
    private final NotificationApi notices;
    private final NotificationService service;

    DeliveryAdmin(JdbcClient jdbc, AccessGuard access, NotificationRepository repo, ConfigLookup config, BusinessClock clock, AuditTrail audit,
            UserDirectory users, NotificationApi notices, NotificationService service) {
        this.jdbc = jdbc;
        this.access = access;
        this.repo = repo;
        this.config = config;
        this.clock = clock;
        this.audit = audit;
        this.users = users;
        this.notices = notices;
        this.service = service;
    }

    // --- the log ---

    record LogRow(UUID id, Instant createdAt, String recipient, String channel, String kind, String subject, String address, String status,
            int attempts, String lastError, Instant nextAttemptAt, Instant sentAt, String provider, Integer segments, BigDecimal cost,
            String deliveryStatus, String deliveryDetail, Instant deliveredAt, String office, String cancelReason) {
    }

    private static final String LOG_SELECT = """
            SELECT n.public_id, n.created_at, u.display_name, n.channel, n.category, n.subject, n.address, n.status, n.attempts, n.last_error,
                   n.next_attempt_at, n.sent_at, n.provider, n.segments, n.unit_cost, n.delivery_status, n.delivery_detail, n.delivered_at,
                   COALESCE(o.department_name, o.name), n.cancel_reason
            FROM ntf.notification n JOIN iam.fas_user u ON u.id = n.recipient_user_id LEFT JOIN org.v_unit o ON o.id = n.org_unit_id
            """;

    /** Messages sent or to be sent by e-mail and SMS, newest first. {@code problem}: failed, cancelled, or reported undelivered. */
    @Transactional(readOnly = true)
    public List<LogRow> log(String channel, String status, LocalDate from, LocalDate to, boolean problem, int limit) {
        access.require(READ);
        var sql = new StringBuilder(LOG_SELECT.replace("SELECT n.public_id", "SELECT TOP (:limit) n.public_id"))
                .append(" WHERE n.channel IN ('EMAIL', 'SMS')");
        var params = new LinkedHashMap<String, Object>();
        params.put("limit", Math.min(Math.max(limit, 1), 1000));
        if (channel != null && !channel.isBlank()) {
            sql.append(" AND n.channel = :ch");
            params.put("ch", channel);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND n.status = :st");
            params.put("st", status);
        }
        if (from != null) {
            sql.append(" AND n.created_at >= :from");
            params.put("from", utc(from.atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant()));
        }
        if (to != null) {
            sql.append(" AND n.created_at < :to");
            params.put("to", utc(to.plusDays(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant()));
        }
        if (problem) {
            sql.append(" AND (n.status IN ('FAILED', 'CANCELLED') OR n.delivery_status IN ('UNDELIVERED', 'EXPIRED', 'REJECTED') OR (n.status = 'PENDING' AND n.attempts > 0))");
        }
        sql.append(" ORDER BY n.created_at DESC, n.id DESC");
        var q = jdbc.sql(sql.toString());
        for (var e : params.entrySet()) {
            q = q.param(e.getKey(), e.getValue());
        }
        return q.query((rs, n) -> row(rs)).list();
    }

    record Summary(long waiting, long retrying, long sentToday, long failed, long undelivered, long cancelledToday, String emailChannel, String smsChannel) {
    }

    @Transactional(readOnly = true)
    public Summary summary() {
        access.require(READ);
        var dayStart = utc(clock.today().atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant());
        var counts = jdbc.sql("""
                SELECT SUM(CASE WHEN status = 'PENDING' AND attempts = 0 THEN 1 ELSE 0 END),
                       SUM(CASE WHEN status IN ('PENDING', 'SENDING') AND attempts > 0 THEN 1 ELSE 0 END),
                       SUM(CASE WHEN status = 'SENT' AND sent_at >= :d THEN 1 ELSE 0 END),
                       SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END),
                       SUM(CASE WHEN delivery_status IN ('UNDELIVERED', 'EXPIRED', 'REJECTED') THEN 1 ELSE 0 END),
                       SUM(CASE WHEN status = 'CANCELLED' AND created_at >= :d THEN 1 ELSE 0 END)
                FROM ntf.notification WHERE channel IN ('EMAIL', 'SMS')""").param("d", dayStart)
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6)}).single();
        return new Summary(counts[0], counts[1], counts[2], counts[3], counts[4], counts[5], channelName(Notification.Channel.EMAIL),
                channelName(Notification.Channel.SMS));
    }

    private String channelName(Notification.Channel ch) {
        return service.sender(ch).map(ChannelSender::provider).orElse("Not set up");
    }

    @Transactional
    public LogRow cancel(UUID id, String reason) {
        access.require(MANAGE);
        var why = required(reason);
        var n = load(id);
        if (n.getStatus() != Notification.Status.PENDING && n.getStatus() != Notification.Status.FAILED) {
            throw new Errors.Conflict("NOT_CANCELLABLE", "Only a message waiting to be sent, or one that failed, can be cancelled");
        }
        n.cancel(me(), why, clock.now());
        repo.flush();
        audit.record(AuditEntry.of("notifications", "delivery", "NOTIFICATION_CANCELLED").object("Notification", id).reason(why).build());
        return get(id);
    }

    @Transactional
    public LogRow resend(UUID id, String reason) {
        access.require(MANAGE);
        var why = required(reason);
        var n = load(id);
        boolean undelivered = jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE public_id = :id AND delivery_status IN ('UNDELIVERED', 'EXPIRED', 'REJECTED')")
                .param("id", id).query(Integer.class).single() > 0;
        if (n.getStatus() != Notification.Status.FAILED && n.getStatus() != Notification.Status.CANCELLED && !undelivered) {
            throw new Errors.Conflict("NOT_RESENDABLE", "Only a failed, cancelled or undelivered message can be sent again");
        }
        n.resend(clock.now());
        repo.flush();
        audit.record(AuditEntry.of("notifications", "delivery", "NOTIFICATION_RESENT").object("Notification", id).reason(why).build());
        return get(id);
    }

    private Notification load(UUID id) {
        return repository().findByPublicId(id).filter(n -> n.getChannel() != Notification.Channel.IN_APP)
                .orElseThrow(() -> new Errors.NotFound("Message"));
    }

    private NotificationRepository repository() {
        return repo;
    }

    private LogRow get(UUID id) {
        return jdbc.sql(LOG_SELECT + " WHERE n.public_id = :id").param("id", id).query((rs, n) -> row(rs)).single();
    }

    private static LogRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        var channel = rs.getString(4);
        Integer segments = rs.getObject(14, Integer.class);
        var unitCost = rs.getBigDecimal(15);
        return new LogRow(rs.getObject(1, UUID.class), instant(rs, 2), rs.getString(3), channel, NoticeKinds.label(rs.getString(5)), rs.getString(6),
                "SMS".equals(channel) ? NotificationSettings.maskMobile(rs.getString(7)) : NotificationSettings.maskEmail(rs.getString(7)), rs.getString(8),
                rs.getInt(9), rs.getString(10), instant(rs, 11), instant(rs, 12), rs.getString(13), segments,
                segments == null || unitCost == null ? null : unitCost.multiply(BigDecimal.valueOf(segments)).setScale(2, RoundingMode.HALF_UP),
                rs.getString(16), rs.getString(17), instant(rs, 18), rs.getString(19), rs.getString(20));
    }

    // --- delivery reports (DLR) from the gateway ---

    /** Maps a gateway's delivery status to ours: DELIVERED, UNDELIVERED, EXPIRED, REJECTED or UNKNOWN. */
    static String deliveryStatus(String reported) {
        var s = reported == null ? "" : reported.trim().toUpperCase(Locale.ROOT);
        return switch (s) {
            case "DELIVERED", "DELIVRD", "DELIVERED_TO_HANDSET", "SUCCESS", "OK" -> "DELIVERED";
            case "UNDELIVERED", "UNDELIV", "FAILED", "FAIL", "ERROR", "UNDELIVERABLE" -> "UNDELIVERED";
            case "EXPIRED", "EXPIRD" -> "EXPIRED";
            case "REJECTED", "REJECTD", "BLOCKED", "DND" -> "REJECTED";
            default -> "UNKNOWN";
        };
    }

    /** Records a delivery report; returns false when no SMS has that gateway message ID. */
    @Transactional
    public boolean deliveryReport(String messageId, String reported, String detail) {
        if (messageId == null || messageId.isBlank()) {
            return false;
        }
        var status = deliveryStatus(reported);
        var row = jdbc.sql("SELECT public_id FROM ntf.notification WHERE provider_message_id = :m AND channel = 'SMS'").param("m", messageId.trim())
                .query(UUID.class).optional();
        if (row.isEmpty()) {
            return false;
        }
        var n = repository().findByPublicId(row.get()).orElseThrow();
        n.delivery(status, detail == null || detail.isBlank() ? reported : detail.trim(), clock.now());
        if (!"DELIVERED".equals(status)) {
            audit.record(AuditEntry.of("notifications", "delivery", "SMS_NOT_DELIVERED").object("Notification", row.get())
                    .outcome(AuditEntry.Outcome.FAILED).reason(status + (detail == null ? "" : ": " + detail)).build());
        }
        return true;
    }

    // --- SMS usage and cost (TOR 8.2) ---

    record UsageRow(String month, String provider, String office, long messages, long segments, long delivered, long notDelivered, BigDecimal cost) {
    }

    record MonthTotal(String month, long messages, long segments, long failed, BigDecimal cost, Long quota, Integer percentOfQuota, BigDecimal budget,
            Integer percentOfBudget) {
    }

    /**
     * @param costPerSegment     the approved price in force today (null until PCSO approves one)
     * @param projectedAnnualCost the average month so far this year times twelve, for budgeting the recurring cost
     * @param monthlyBudget       the approved SMS budget per month in pesos (increment 100), alerted at the alert percent
     */
    record Usage(int year, String providerName, String gateway, boolean simulated, BigDecimal costPerSegment, Long monthlyQuota, int alertPercent,
            boolean stopAtQuota, List<MonthTotal> months, List<UsageRow> rows, long yearMessages, long yearSegments, BigDecimal yearCost,
            BigDecimal projectedAnnualCost, List<String> alerts, BigDecimal monthlyBudget, BigDecimal annualBudget) {
    }

    @Transactional(readOnly = true)
    public Usage usage(int year) {
        access.require(READ);
        if (year < 2000 || year > 2200) {
            throw new Errors.RuleViolation("YEAR_INVALID", "Choose a year");
        }
        var current = costPerSegment().orElse(null);
        var from = utc(LocalDate.of(year, 1, 1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant());
        var to = utc(LocalDate.of(year + 1, 1, 1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant());
        var rows = jdbc.sql("""
                SELECT CONVERT(CHAR(7), DATEADD(HOUR, 8, n.sent_at), 126) AS m, COALESCE(n.provider, N'Not recorded') AS p,
                       COALESCE(o.department_name, o.name, N'No office') AS o, COUNT(*), SUM(COALESCE(n.segments, 1)),
                       SUM(CASE WHEN n.delivery_status = 'DELIVERED' THEN 1 ELSE 0 END),
                       SUM(CASE WHEN n.delivery_status IN ('UNDELIVERED', 'EXPIRED', 'REJECTED') THEN 1 ELSE 0 END),
                       SUM(COALESCE(n.segments, 1) * COALESCE(n.unit_cost, :cost))
                FROM ntf.notification n LEFT JOIN org.v_unit o ON o.id = n.org_unit_id
                WHERE n.channel = 'SMS' AND n.status = 'SENT' AND n.sent_at >= :f AND n.sent_at < :t
                GROUP BY CONVERT(CHAR(7), DATEADD(HOUR, 8, n.sent_at), 126), COALESCE(n.provider, N'Not recorded'), COALESCE(o.department_name, o.name, N'No office')
                ORDER BY m, p, o""").param("cost", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL, current == null ? BigDecimal.ZERO : current))
                .param("f", from).param("t", to)
                .query((rs, n) -> new UsageRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7),
                        current == null && rs.getBigDecimal(8).signum() == 0 ? null : rs.getBigDecimal(8).setScale(2, RoundingMode.HALF_UP)))
                .list();
        var failed = new LinkedHashMap<String, Long>();
        jdbc.sql("""
                SELECT CONVERT(CHAR(7), DATEADD(HOUR, 8, created_at), 126), COUNT(*) FROM ntf.notification
                WHERE channel = 'SMS' AND status IN ('FAILED', 'CANCELLED') AND created_at >= :f AND created_at < :t
                GROUP BY CONVERT(CHAR(7), DATEADD(HOUR, 8, created_at), 126)""").param("f", from).param("t", to)
                .query((rs, n) -> failed.put(rs.getString(1), rs.getLong(2))).list();
        var months = new ArrayList<MonthTotal>();
        long yearMessages = 0;
        long yearSegments = 0;
        BigDecimal yearCost = BigDecimal.ZERO;
        int monthsWithUse = 0;
        var thisMonth = YearMonth.from(clock.today());
        for (int m = 1; m <= 12; m++) {
            var ym = YearMonth.of(year, m);
            var key = ym.toString();
            long msgs = 0;
            long segs = 0;
            BigDecimal cost = BigDecimal.ZERO;
            for (var r : rows) {
                if (r.month().equals(key)) {
                    msgs += r.messages();
                    segs += r.segments();
                    cost = cost.add(r.cost() == null ? BigDecimal.ZERO : r.cost());
                }
            }
            if (msgs == 0 && !failed.containsKey(key) && ym.isAfter(thisMonth)) {
                continue;
            }
            var quota = quota(ym.atDay(1)).orElse(null);
            var budget = budget(ym.atDay(1)).orElse(null);
            months.add(new MonthTotal(key, msgs, segs, failed.getOrDefault(key, 0L), cost.setScale(2, RoundingMode.HALF_UP), quota,
                    quota == null || quota == 0 ? null : (int) (segs * 100 / quota), budget,
                    budget == null || budget.signum() == 0 ? null : cost.multiply(BigDecimal.valueOf(100)).divide(budget, 0, RoundingMode.DOWN).intValue()));
            yearMessages += msgs;
            yearSegments += segs;
            yearCost = yearCost.add(cost);
            if (!ym.isAfter(thisMonth)) {
                monthsWithUse++;
            }
        }
        var projected = monthsWithUse == 0 ? BigDecimal.ZERO : yearCost.multiply(BigDecimal.valueOf(12)).divide(BigDecimal.valueOf(monthsWithUse), 2, RoundingMode.HALF_UP);
        var alerts = jdbc.sql("SELECT month_start, alert_level, sms_count, quota, cost, budget FROM ntf.sms_quota_alert WHERE YEAR(month_start) = :y ORDER BY month_start, alert_level")
                .param("y", year).query((rs, n) -> {
                    var ym = YearMonth.from(rs.getObject(1, LocalDate.class));
                    var level = rs.getString(2);
                    var head = ym.getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + ym.getYear() + ": ";
                    if (level.startsWith("BUDGET")) {
                        return head + ("BUDGET".equals(level) ? "the SMS budget was used up" : "the budget alert level was reached") + " (cost "
                                + rs.getBigDecimal(5).toPlainString() + " of a budget of " + rs.getBigDecimal(6).toPlainString() + ")";
                    }
                    return head + ("QUOTA".equals(level) ? "the quota was reached" : "the alert level was reached") + " (" + rs.getInt(3) + " of " + rs.getInt(4)
                            + " segments)";
                }).list();
        var sender = service.sender(Notification.Channel.SMS);
        return new Usage(year, config.effective(PROVIDER_KEY, clock.today()).map(ConfigLookup.Value::value).orElse(null),
                sender.map(ChannelSender::provider).orElse("Not set up"), sender.map(ChannelSender::simulated).orElse(false), current,
                quota(clock.today()).orElse(null), alertPercent(), stopAtQuota(), months, rows, yearMessages, yearSegments,
                yearCost.setScale(2, RoundingMode.HALF_UP), projected, alerts, budget(clock.today()).orElse(null),
                months.stream().map(MonthTotal::budget).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add)
                        .setScale(2, RoundingMode.HALF_UP));
    }

    /** The approved SMS budget per month in pesos in force on {@code on} (increment 100). */
    Optional<BigDecimal> budget(LocalDate on) {
        return config.effective(BUDGET_KEY, on).flatMap(v -> {
            try {
                return Optional.of(new BigDecimal(v.value().trim()).setScale(2, RoundingMode.HALF_UP));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        });
    }

    /** SMS cost (segments times the price recorded when each was sent) in the month of {@code now} (Philippine time). */
    BigDecimal monthCost(Instant now) {
        var month = YearMonth.from(now.atZone(BusinessClock.BUSINESS_ZONE));
        var current = costPerSegment().orElse(BigDecimal.ZERO);
        return jdbc.sql("""
                SELECT COALESCE(SUM(COALESCE(segments, 1) * COALESCE(unit_cost, :cost)), 0) FROM ntf.notification
                WHERE channel = 'SMS' AND status = 'SENT' AND sent_at >= :f AND sent_at < :t""")
                .param("cost", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL, 4, current.setScale(4, RoundingMode.HALF_UP)))
                .param("f", utc(month.atDay(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant()))
                .param("t", utc(month.plusMonths(1).atDay(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant())).query(BigDecimal.class).single()
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * The simulator's delivery receipt (DLR) for an SMS it accepted: delivered, except to a number ending in 99 (handset
     * unreachable), so the delivery log and the usage report show both. SIMULATOR – NOT VALIDATED.
     */
    void simulatedReceipt(Notification n, Instant now) {
        var address = n.getAddress() == null ? "" : n.getAddress().trim();
        var undelivered = address.endsWith("99");
        n.delivery(undelivered ? "UNDELIVERED" : "DELIVERED", undelivered ? "Handset unreachable (simulator)" : "DELIVRD (simulator)", now.plusSeconds(5));
        if (undelivered) {
            audit.record(AuditEntry.of("notifications", "delivery", "SMS_NOT_DELIVERED").object("Notification", n.getPublicId())
                    .outcome(AuditEntry.Outcome.FAILED).reason("UNDELIVERED: Handset unreachable (simulator)").build());
        }
    }

    Optional<BigDecimal> costPerSegment() {
        return config.effective(COST_KEY, clock.today()).flatMap(v -> {
            try {
                return Optional.of(new BigDecimal(v.value().trim()));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        });
    }

    private Optional<Long> quota(LocalDate on) {
        return config.effective(QUOTA_KEY, on).flatMap(v -> {
            try {
                return Optional.of(Long.parseLong(v.value().trim()));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        });
    }

    private int alertPercent() {
        return config.effective(ALERT_KEY, clock.today()).flatMap(v -> {
            try {
                return Optional.of(Integer.parseInt(v.value().trim()));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).orElse(DEFAULT_ALERT_PERCENT);
    }

    private boolean stopAtQuota() {
        return config.effective(STOP_KEY, clock.today()).map(v -> "true".equalsIgnoreCase(v.value().trim())).orElse(false);
    }

    /** SMS segments sent in the month of {@code now} (Philippine time). */
    long monthSegments(Instant now) {
        var month = YearMonth.from(now.atZone(BusinessClock.BUSINESS_ZONE));
        return jdbc.sql("""
                SELECT COALESCE(SUM(COALESCE(segments, 1)), 0) FROM ntf.notification
                WHERE channel = 'SMS' AND status = 'SENT' AND sent_at >= :f AND sent_at < :t""")
                .param("f", utc(month.atDay(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant()))
                .param("t", utc(month.plusMonths(1).atDay(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant())).query(Long.class).single();
    }

    /** True when the approved setting stops SMS at the quota and this month's quota is used up. */
    boolean quotaExhausted(Instant now) {
        if (!stopAtQuota()) {
            return false;
        }
        var quota = quota(clock.today()).orElse(null);
        return quota != null && monthSegments(now) >= quota;
    }

    /** After an SMS is sent: tells the delivery administrators, once a month each, at the alert level and at the quota. */
    void checkQuota(Instant now) {
        var quota = quota(clock.today()).orElse(null);
        if (quota == null || quota <= 0) {
            return;
        }
        long used = monthSegments(now);
        var month = YearMonth.from(now.atZone(BusinessClock.BUSINESS_ZONE)).atDay(1);
        if (used >= quota) {
            raise(month, "QUOTA", used, quota, now);
        }
        if (used * 100 >= (long) quota * alertPercent()) {
            raise(month, "THRESHOLD", used, quota, now);
        }
    }

    /** After an SMS is sent: tells the delivery administrators, once a month each, at the alert percent of the peso budget and when it is used up. */
    void checkBudget(Instant now) {
        var budget = budget(clock.today()).orElse(null);
        if (budget == null || budget.signum() <= 0) {
            return;
        }
        var cost = monthCost(now);
        var month = YearMonth.from(now.atZone(BusinessClock.BUSINESS_ZONE)).atDay(1);
        long used = monthSegments(now);
        if (cost.compareTo(budget) >= 0) {
            raiseBudget(month, "BUDGET", used, cost, budget, now);
        }
        if (cost.multiply(BigDecimal.valueOf(100)).compareTo(budget.multiply(BigDecimal.valueOf(alertPercent()))) >= 0) {
            raiseBudget(month, "BUDGET_PCT", used, cost, budget, now);
        }
    }

    private void raiseBudget(LocalDate month, String level, long used, BigDecimal cost, BigDecimal budget, Instant now) {
        int inserted = jdbc.sql("""
                INSERT INTO ntf.sms_quota_alert (month_start, alert_level, sms_count, quota, raised_at, cost, budget)
                SELECT :m, :l, :c, 0, :at, :cost, :budget WHERE NOT EXISTS (SELECT 1 FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level = :l)""")
                .param("m", month).param("l", level).param("c", (int) Math.min(used, Integer.MAX_VALUE)).param("at", utc(now))
                .param("cost", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL, 2, cost))
                .param("budget", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL, 2, budget)).update();
        if (inserted == 0) {
            return;
        }
        var monthName = month.getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + month.getYear();
        var subject = "BUDGET".equals(level) ? "SMS budget used up for " + monthName : "SMS cost at " + alertPercent() + "% of the budget for " + monthName;
        var body = "SMS sent in " + monthName + " cost " + cost.toPlainString() + " pesos of the monthly SMS budget of " + budget.toPlainString()
                + " pesos (" + used + " segments). Review the SMS usage and cost report.";
        audit.record(AuditEntry.of("notifications", "sms", "SMS_" + level).object("SmsBudget", month.toString()).severity(AuditEntry.Severity.MEDIUM)
                .reason(body).alert().build());
        for (var u : users.holders(READ, AccessGuard.Scope.ANY)) {
            notices.notify(new NotificationApi.Notice(u.id(), NoticeKinds.SMS_USAGE, subject, body, "/notification-delivery?tab=usage"));
        }
    }

    private void raise(LocalDate month, String level, long used, long quota, Instant now) {
        int inserted = jdbc.sql("""
                INSERT INTO ntf.sms_quota_alert (month_start, alert_level, sms_count, quota, raised_at)
                SELECT :m, :l, :c, :q, :at WHERE NOT EXISTS (SELECT 1 FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level = :l)""")
                .param("m", month).param("l", level).param("c", (int) Math.min(used, Integer.MAX_VALUE)).param("q", (int) Math.min(quota, Integer.MAX_VALUE))
                .param("at", utc(now)).update();
        if (inserted == 0) {
            return;
        }
        var monthName = month.getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + month.getYear();
        var subject = "QUOTA".equals(level) ? "SMS quota reached for " + monthName : "SMS usage at " + alertPercent() + "% of the quota for " + monthName;
        var body = used + " of the " + quota + " SMS segments budgeted for " + monthName + " have been sent."
                + ("QUOTA".equals(level) && stopAtQuota() ? " Further SMS this month are not sent; in-system and e-mail notices still go." : "")
                + " Review the SMS usage and cost report.";
        audit.record(AuditEntry.of("notifications", "sms", "SMS_QUOTA_" + level).object("SmsQuota", month.toString()).severity(AuditEntry.Severity.MEDIUM)
                .reason(body).alert().build());
        for (var u : users.holders(READ, AccessGuard.Scope.ANY)) {
            notices.notify(new NotificationApi.Notice(u.id(), NoticeKinds.SMS_USAGE, subject, body, "/notification-delivery?tab=usage"));
        }
    }

    private static long me() {
        var id = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

    private static String required(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give a reason");
        }
        return reason.trim();
    }

    private static Instant instant(java.sql.ResultSet rs, int col) throws java.sql.SQLException {
        var t = rs.getObject(col, LocalDateTime.class);
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    static Map<String, Object> none() {
        return Map.of();
    }
}
