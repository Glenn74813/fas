package ph.gov.pcso.fas.notifications.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Each user's notification settings (TOR 8.1): which kinds of notice also go by e-mail and by SMS (mandatory e-mails
 * cannot be turned off), quiet hours that hold SMS until they end, the daily summary of waiting approvals, and the
 * verification of the mobile number with a one-time code sent to it. Verifying is the user's consent to receive SMS
 * (RA 10173); a changed number stops SMS until it is verified again.
 */
@Service
class NotificationSettings {

    static final String REQUIRE_VERIFIED_KEY = "notifications.sms.require-verified";
    static final Duration CODE_VALID = Duration.ofMinutes(10);
    static final Duration CODE_INTERVAL = Duration.ofMinutes(1);
    static final int CODE_ATTEMPTS = 5;

    private final JdbcClient jdbc;
    private final UserDirectory users;
    private final ConfigLookup config;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectProvider<NotificationService> service;
    private final SecureRandom random = new SecureRandom();

    NotificationSettings(JdbcClient jdbc, UserDirectory users, ConfigLookup config, BusinessClock clock, AuditTrail audit,
            ObjectProvider<NotificationService> service) {
        this.jdbc = jdbc;
        this.users = users;
        this.config = config;
        this.clock = clock;
        this.audit = audit;
        this.service = service;
    }

    record Stored(LocalTime quietStart, LocalTime quietEnd, boolean digest, String verifiedMobile) {
        static final Stored DEFAULT = new Stored(null, null, true, null);
    }

    Stored stored(long user) {
        return jdbc.sql("SELECT quiet_start, quiet_end, digest, verified_mobile FROM ntf.user_setting WHERE user_id = :u").param("u", user)
                .query((rs, n) -> new Stored(rs.getObject(1, LocalTime.class), rs.getObject(2, LocalTime.class), rs.getBoolean(3), rs.getString(4)))
                .optional().orElse(Stored.DEFAULT);
    }

    /** Whether {@code user} receives {@code category} on {@code channel} (e-mail or SMS); true unless they turned it off. */
    boolean wants(long user, String category, Notification.Channel channel) {
        if (channel == Notification.Channel.IN_APP || channel == Notification.Channel.EMAIL && NoticeKinds.emailMandatory(category)) {
            return true;
        }
        if (NoticeKinds.SMS_VERIFY.equals(category)) {
            return true;
        }
        return jdbc.sql("SELECT enabled FROM ntf.preference WHERE user_id = :u AND category = :c AND channel = :ch").param("u", user)
                .param("c", NoticeKinds.preferenceKey(category)).param("ch", channel.name()).query(Boolean.class).optional().orElse(true);
    }

    /** SMS may go to {@code mobile}: it is the number the user verified, unless the approved setting waives verification. */
    boolean mobileUsable(long user, String mobile) {
        boolean required = config.effective(REQUIRE_VERIFIED_KEY, clock.today()).map(v -> !"false".equalsIgnoreCase(v.value().trim())).orElse(true);
        return !required || normalise(mobile).equals(stored(user).verifiedMobile());
    }

    /** When quiet hours hold an SMS queued at {@code now}: the end of the quiet hours, or empty outside them. */
    Optional<Instant> quietUntil(long user, Instant now) {
        var s = stored(user);
        return quietUntil(s.quietStart(), s.quietEnd(), now);
    }

    static Optional<Instant> quietUntil(LocalTime start, LocalTime end, Instant now) {
        if (start == null || end == null) {
            return Optional.empty();
        }
        var local = now.atZone(BusinessClock.BUSINESS_ZONE);
        var t = local.toLocalTime();
        boolean inside = start.isBefore(end) ? !t.isBefore(start) && t.isBefore(end) : !t.isBefore(start) || t.isBefore(end);
        if (!inside) {
            return Optional.empty();
        }
        var endDay = t.isBefore(end) ? local.toLocalDate() : local.toLocalDate().plusDays(1);
        return Optional.of(endDay.atTime(end).atZone(BusinessClock.BUSINESS_ZONE).toInstant());
    }

    /** The office a user's notices are charged to when the notice does not say: the unit of their first scoped role. */
    Long homeUnit(long user) {
        return jdbc.sql("""
                SELECT TOP 1 org_unit_id FROM iam.role_grant WHERE user_id = :u AND status = 'ACTIVE' AND org_unit_id IS NOT NULL
                ORDER BY valid_from, id""").param("u", user).query(Long.class).optional().orElse(null);
    }

    boolean digest(long user) {
        return stored(user).digest();
    }

    // --- the user's own settings screen ---

    record ChannelChoice(boolean enabled, boolean mandatory, boolean available) {
    }

    record KindChoice(String category, String label, String description, boolean approval, ChannelChoice email, ChannelChoice sms) {
    }

    /**
     * @param email           the address notices go to (from the sign-in directory), masked
     * @param mobile          the number on the user's record (kept by the security administrator), masked
     * @param smsChannel      an SMS gateway is configured
     * @param emailChannel    an e-mail service is configured
     */
    record MySettings(String email, String mobile, boolean mobileVerified, boolean verificationPending, boolean emailChannel, boolean smsChannel,
            boolean smsChannelSimulated, LocalTime quietStart, LocalTime quietEnd, boolean digest, List<KindChoice> kinds) {
    }

    @Transactional(readOnly = true)
    public MySettings mine() {
        long me = me();
        var user = users.find(me).orElseThrow(() -> new Errors.NotFound("User"));
        var s = stored(me);
        var svc = service.getObject();
        var smsKinds = svc.smsCategories();
        var emailSender = svc.sender(Notification.Channel.EMAIL);
        var smsSender = svc.sender(Notification.Channel.SMS);
        var prefs = new LinkedHashMap<String, Boolean>();
        jdbc.sql("SELECT category, channel, enabled FROM ntf.preference WHERE user_id = :u").param("u", me)
                .query((rs, n) -> prefs.put(rs.getString(1) + ":" + rs.getString(2), rs.getBoolean(3))).list();
        boolean verified = user.mobileNumber() != null && normalise(user.mobileNumber()).equals(s.verifiedMobile());
        var kinds = new ArrayList<KindChoice>();
        for (var k : NoticeKinds.ALL) {
            if (NoticeKinds.SMS_USAGE.equals(k.category()) && !svc.canSee(me)) {
                continue;
            }
            var email = new ChannelChoice(k.emailMandatory() || prefs.getOrDefault(k.category() + ":EMAIL", true), k.emailMandatory(),
                    emailSender.isPresent() && user.email() != null && !user.email().isBlank());
            var smsAvailable = k.smsPossible() && smsSender.isPresent() && smsKinds.contains(k.category()) && user.mobileNumber() != null;
            var sms = new ChannelChoice(smsAvailable && prefs.getOrDefault(k.category() + ":SMS", true), false, smsAvailable);
            kinds.add(new KindChoice(k.category(), k.label(), k.description(), k.approval(), email, sms));
        }
        boolean pending = jdbc.sql("SELECT COUNT(*) FROM ntf.user_setting WHERE user_id = :u AND code_hash IS NOT NULL AND code_expires_at > :now")
                .param("u", me).param("now", utc(clock.now())).query(Integer.class).single() > 0;
        return new MySettings(maskEmail(user.email()), maskMobile(user.mobileNumber()), verified, pending, emailSender.isPresent(), smsSender.isPresent(),
                smsSender.map(ChannelSender::simulated).orElse(false), s.quietStart(), s.quietEnd(), s.digest(), kinds);
    }

    record Choice(String category, String channel, boolean enabled) {
    }

    record Update(LocalTime quietStart, LocalTime quietEnd, Boolean digest, List<Choice> choices) {
    }

    @Transactional
    public MySettings update(Update in) {
        long me = me();
        if ((in.quietStart() == null) != (in.quietEnd() == null) || in.quietStart() != null && in.quietStart().equals(in.quietEnd())) {
            throw new Errors.RuleViolation("QUIET_HOURS_INVALID", "Give both the start and the end of the quiet hours (different times), or neither");
        }
        ensureRow(me);
        jdbc.sql("""
                UPDATE ntf.user_setting SET quiet_start = :qs, quiet_end = :qe, digest = :d, updated_at = :now, row_version = row_version + 1
                WHERE user_id = :u""").param("qs", in.quietStart()).param("qe", in.quietEnd())
                .param("d", in.digest() == null || in.digest()).param("now", utc(clock.now())).param("u", me).update();
        var changes = new LinkedHashMap<String, Object>();
        for (var c : in.choices() == null ? List.<Choice>of() : in.choices()) {
            var kind = NoticeKinds.find(c.category()).orElseThrow(() -> new Errors.RuleViolation("KIND_UNKNOWN", "Unknown kind of notice"));
            if (!"EMAIL".equals(c.channel()) && !"SMS".equals(c.channel())) {
                throw new Errors.RuleViolation("CHANNEL_UNKNOWN", "Choose e-mail or SMS");
            }
            if ("EMAIL".equals(c.channel()) && kind.emailMandatory() && !c.enabled()) {
                throw new Errors.RuleViolation("NOTICE_MANDATORY", "\"" + kind.label() + "\" is always sent by e-mail: approvers must know what waits for them");
            }
            jdbc.sql("""
                    MERGE ntf.preference AS t USING (SELECT :u AS user_id, :c AS category, :ch AS channel) AS s
                    ON t.user_id = s.user_id AND t.category = s.category AND t.channel = s.channel
                    WHEN MATCHED THEN UPDATE SET enabled = :e, updated_at = :now
                    WHEN NOT MATCHED THEN INSERT (user_id, category, channel, enabled, updated_at) VALUES (:u, :c, :ch, :e, :now);""")
                    .param("u", me).param("c", kind.category()).param("ch", c.channel()).param("e", c.enabled()).param("now", utc(clock.now())).update();
            changes.put(kind.category() + " " + c.channel(), c.enabled());
        }
        changes.put("quietHours", in.quietStart() == null ? "none" : in.quietStart() + "-" + in.quietEnd());
        changes.put("digest", in.digest() == null || in.digest());
        audit.record(AuditEntry.of("notifications", "settings", "NOTIFICATION_SETTINGS_CHANGED").object("FasUser", String.valueOf(me)).after(changes).build());
        return mine();
    }

    /** Sends a one-time code by SMS to the number on the user's record; at most one a minute. */
    @Transactional
    public MySettings sendCode() {
        long me = me();
        var user = users.find(me).orElseThrow(() -> new Errors.NotFound("User"));
        if (user.mobileNumber() == null || user.mobileNumber().isBlank()) {
            throw new Errors.RuleViolation("NO_MOBILE", "Your record has no mobile number; ask your security administrator to add it");
        }
        var svc = service.getObject();
        if (svc.sender(Notification.Channel.SMS).isEmpty()) {
            throw new Errors.RuleViolation("SMS_NOT_CONFIGURED", "No SMS gateway is set up yet");
        }
        ensureRow(me);
        var now = clock.now();
        var last = jdbc.sql("SELECT code_sent_at FROM ntf.user_setting WHERE user_id = :u").param("u", me).query(LocalDateTime.class).optional().orElse(null);
        if (last != null && last.toInstant(ZoneOffset.UTC).plus(CODE_INTERVAL).isAfter(now)) {
            throw new Errors.Conflict("CODE_SENT_RECENTLY", "A code was sent less than a minute ago; wait for it or try again shortly");
        }
        var code = String.format("%06d", random.nextInt(1_000_000));
        var mobile = normalise(user.mobileNumber());
        jdbc.sql("""
                UPDATE ntf.user_setting SET code_hash = :h, code_mobile = :m, code_sent_at = :now, code_expires_at = :exp, code_attempts = 0,
                       updated_at = :now, row_version = row_version + 1 WHERE user_id = :u""").param("h", hash(me, mobile, code)).param("m", mobile)
                .param("now", utc(now)).param("exp", utc(now.plus(CODE_VALID))).param("u", me).update();
        svc.queue(me, Notification.Channel.SMS, NoticeKinds.SMS_VERIFY, "Verification code",
                "Your PCSO FAS verification code is " + code + ". It expires in 10 minutes. Do not share it.", null, user.mobileNumber(), null, false);
        audit.record(AuditEntry.of("notifications", "settings", "MOBILE_CODE_SENT").object("FasUser", String.valueOf(me)).build());
        return mine();
    }

    @Transactional(noRollbackFor = Errors.RuleViolation.class)
    public MySettings confirmCode(String code) {
        long me = me();
        var user = users.find(me).orElseThrow(() -> new Errors.NotFound("User"));
        var row = jdbc.sql("SELECT code_hash, code_mobile, code_expires_at, code_attempts FROM ntf.user_setting WHERE user_id = :u").param("u", me)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3, LocalDateTime.class), rs.getInt(4)}).optional()
                .orElse(null);
        if (row == null || row[0] == null || row[2] == null || ((LocalDateTime) row[2]).toInstant(ZoneOffset.UTC).isBefore(clock.now())) {
            throw new Errors.RuleViolation("CODE_EXPIRED", "No code is waiting, or it expired; send a new one");
        }
        if ((int) row[3] >= CODE_ATTEMPTS) {
            throw new Errors.RuleViolation("CODE_ATTEMPTS", "Too many wrong codes; send a new one");
        }
        var mobile = (String) row[1];
        if (user.mobileNumber() == null || !normalise(user.mobileNumber()).equals(mobile)) {
            throw new Errors.RuleViolation("MOBILE_CHANGED", "Your mobile number changed after the code was sent; send a new one");
        }
        if (code == null || !MessageDigest.isEqual(hash(me, mobile, code.trim()).getBytes(StandardCharsets.UTF_8), ((String) row[0]).getBytes(StandardCharsets.UTF_8))) {
            jdbc.sql("UPDATE ntf.user_setting SET code_attempts = code_attempts + 1 WHERE user_id = :u").param("u", me).update();
            audit.record(AuditEntry.of("notifications", "settings", "MOBILE_CODE_WRONG").object("FasUser", String.valueOf(me))
                    .outcome(AuditEntry.Outcome.DENIED).build());
            throw new Errors.RuleViolation("CODE_WRONG", "That is not the code sent to your mobile number");
        }
        jdbc.sql("""
                UPDATE ntf.user_setting SET verified_mobile = :m, verified_at = :now, code_hash = NULL, code_mobile = NULL, code_expires_at = NULL,
                       code_attempts = 0, updated_at = :now, row_version = row_version + 1 WHERE user_id = :u""").param("m", mobile)
                .param("now", utc(clock.now())).param("u", me).update();
        audit.record(AuditEntry.of("notifications", "settings", "MOBILE_VERIFIED").object("FasUser", String.valueOf(me))
                .reason("The user verified the mobile number with a code sent to it and agreed to receive SMS notices").build());
        return mine();
    }

    /** Stops SMS to the verified number (withdraws consent). */
    @Transactional
    public MySettings forgetMobile() {
        long me = me();
        ensureRow(me);
        jdbc.sql("UPDATE ntf.user_setting SET verified_mobile = NULL, verified_at = NULL, updated_at = :now, row_version = row_version + 1 WHERE user_id = :u")
                .param("now", utc(clock.now())).param("u", me).update();
        audit.record(AuditEntry.of("notifications", "settings", "MOBILE_CONSENT_WITHDRAWN").object("FasUser", String.valueOf(me)).build());
        return mine();
    }

    private void ensureRow(long user) {
        jdbc.sql("""
                IF NOT EXISTS (SELECT 1 FROM ntf.user_setting WHERE user_id = :u)
                INSERT INTO ntf.user_setting (user_id, digest, code_attempts, updated_at, row_version) VALUES (:u, 1, 0, :now, 0)""")
                .param("u", user).param("now", utc(clock.now())).update();
    }

    static String normalise(String mobile) {
        return mobile == null ? "" : mobile.replaceAll("[\\s-]", "");
    }

    private static String hash(long user, String mobile, String code) {
        try {
            var d = MessageDigest.getInstance("SHA-256").digest((user + ":" + mobile + ":" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String maskEmail(String email) {
        if (email == null || !email.contains("@")) {
            return email;
        }
        var at = email.indexOf('@');
        return email.charAt(0) + "***" + email.substring(at);
    }

    static String maskMobile(String mobile) {
        return mobile == null || mobile.isBlank() ? null : "*".repeat(Math.max(0, mobile.length() - 3)) + mobile.substring(Math.max(0, mobile.length() - 3));
    }

    static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    static LocalDate today(BusinessClock clock) {
        return clock.today();
    }

    private static long me() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

    static Map<String, String> none() {
        return Map.of();
    }
}
