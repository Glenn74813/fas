package ph.gov.pcso.fas.notifications.internal;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

interface NotificationRepository extends JpaRepository<Notification, Long> {

    Optional<Notification> findByPublicId(UUID publicId);

    @Query("""
            select n from Notification n where n.recipientUserId = :user and n.channel = 'IN_APP'
            and (:unreadOnly = false or n.status = 'UNREAD') order by n.createdAt desc
            """)
    List<Notification> inbox(@Param("user") long user, @Param("unreadOnly") boolean unreadOnly,
            org.springframework.data.domain.Pageable page);

    @Query("select count(n) from Notification n where n.recipientUserId = :user and n.channel = 'IN_APP' and n.status = 'UNREAD'")
    long unreadCount(@Param("user") long user);

    @Modifying
    @Query("""
            update Notification n set n.status = 'READ', n.readAt = :now
            where n.recipientUserId = :user and n.channel = 'IN_APP' and n.status = 'UNREAD'
            """)
    int markAllRead(@Param("user") long user, @Param("now") java.time.Instant now);
}

/**
 * Creates notices (TOR 8.1): in-app always; e-mail when the user has an address, an e-mail channel is configured and
 * the user has not turned that kind of notice off (some cannot be); SMS when an SMS channel is configured, the kind is
 * listed in the approved setting {@value #SMS_CATEGORIES_KEY}, the user has a mobile number they verified and has not
 * turned the kind off. No SMS kind is enabled by default. The approved templates ({@link NotificationTemplates}) word
 * the e-mail and the SMS; an SMS is one segment, held during the user's quiet hours, and charged to the office the
 * notice concerns (TOR 8.2).
 */
@Service
class NotificationService implements NotificationApi {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    static final String SMS_CATEGORIES_KEY = "notifications.sms.categories";

    private final NotificationRepository notifications;
    private final UserDirectory users;
    private final ConfigLookup config;
    private final BusinessClock clock;
    private final Map<Notification.Channel, ChannelSender> senders = new EnumMap<>(Notification.Channel.class);
    private final NotificationSettings settings;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final ph.gov.pcso.fas.shared.security.AccessGuard access;
    private final String baseUrl;

    NotificationService(NotificationRepository notifications, UserDirectory users, ConfigLookup config,
            BusinessClock clock, org.springframework.beans.factory.ObjectProvider<ChannelSender> available, NotificationSettings settings,
            com.fasterxml.jackson.databind.ObjectMapper json, ph.gov.pcso.fas.shared.security.AccessGuard access,
            @org.springframework.beans.factory.annotation.Value("${fas.public-base-url:}") String baseUrl) {
        this.notifications = notifications;
        this.users = users;
        this.config = config;
        this.clock = clock;
        this.settings = settings;
        this.json = json;
        this.access = access;
        this.baseUrl = baseUrl;
        // Prefer a real adapter over a simulator for the same channel.
        for (var sender : available.orderedStream().toList()) { // zero senders is valid: in-app only
            senders.merge(sender.channel(), sender, (a, b) -> a.simulated() ? b : a);
        }
        for (var ch : List.of(Notification.Channel.EMAIL, Notification.Channel.SMS)) {
            if (!senders.containsKey(ch)) {
                log.warn("No {} channel configured: {} notices will be in-app only", ch, ch);
            } else if (senders.get(ch).simulated()) {
                log.warn("{} channel is a SIMULATOR – NOT VALIDATED; nothing leaves this server", ch);
            }
        }
    }

    record NoticeView(UUID id, String category, String subject, String body, String link, boolean read,
            java.time.Instant createdAt) {
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void notify(Notice n) {
        notify(n, null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void notify(Notice n, Long orgUnitId) {
        var user = users.find(n.recipientUserId()).filter(UserDirectory.UserRef::active).orElse(null);
        if (user == null) {
            return; // disabled or unknown users receive nothing
        }
        var now = clock.now();
        var template = templates().flatMap(list -> NotificationTemplates.forCategory(list, n.category()));
        var url = EmailLayout.url(baseUrl, n.link());
        var values = Map.of("subject", n.subject() == null ? "" : n.subject(), "body", n.body() == null ? "" : n.body(),
                "name", user.displayName() == null ? "" : user.displayName(), "link", url == null ? "" : url);
        var subject = clip(template.map(t -> NotificationTemplates.render(t.subject(), values, n.subject())).orElse(n.subject()), 200);
        var body = clip(template.map(t -> NotificationTemplates.render(t.body(), values, n.body())).orElse(n.body()), 2000);
        notifications.save(new Notification(user.id(), Notification.Channel.IN_APP, n.category(), clip(n.subject(), 200), clip(n.body(), 2000), n.link(), null, now));
        Long unit = orgUnitId != null ? orgUnitId : settings.homeUnit(user.id());
        if (senders.containsKey(Notification.Channel.EMAIL) && notBlank(user.email())
                && settings.wants(user.id(), n.category(), Notification.Channel.EMAIL)) {
            var mail = new Notification(user.id(), Notification.Channel.EMAIL, n.category(), subject, body, n.link(), user.email(), now);
            mail.chargeTo(unit, null);
            notifications.save(mail);
        }
        if (senders.containsKey(Notification.Channel.SMS) && notBlank(user.mobileNumber()) && smsCategories().contains(n.category())
                && settings.wants(user.id(), n.category(), Notification.Channel.SMS) && settings.mobileUsable(user.id(), user.mobileNumber())) {
            var text = SmsText.fit(template.map(t -> NotificationTemplates.render(t.sms(), values, null)).filter(t -> !t.isBlank())
                    .orElse(n.subject() + ". Open FAS to review."), SMS_PREFIX_RESERVE);
            queueSms(user.id(), n.category(), subject, text, user.mobileNumber(), unit, true, now);
        }
    }

    /** Characters left for the gateway's own prefix (e.g. "PCSO FAS: ") so a notice stays one SMS segment. */
    static final int SMS_PREFIX_RESERVE = 12;

    private void queueSms(long user, String category, String subject, String text, String mobile, Long unit, boolean quietHours, java.time.Instant now) {
        var sms = new Notification(user, Notification.Channel.SMS, category, subject, text, null, mobile, now);
        sms.chargeTo(unit, SmsText.segments(text));
        if (quietHours) {
            settings.quietUntil(user, now).ifPresent(sms::holdUntil);
        }
        notifications.save(sms);
    }

    /**
     * Queues one message on one channel without the user's preferences (the daily summary by e-mail, a verification code
     * by SMS). {@code inApp} also leaves it in the bell.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void queue(long user, Notification.Channel channel, String category, String subject, String body, String link, String address, Long unit,
            boolean inApp) {
        var now = clock.now();
        if (inApp) {
            notifications.save(new Notification(user, Notification.Channel.IN_APP, category, clip(subject, 200), clip(body, 2000), link, null, now));
        }
        if (channel == Notification.Channel.SMS) {
            queueSms(user, category, clip(subject, 200), SmsText.fit(body, SMS_PREFIX_RESERVE), address, unit != null ? unit : settings.homeUnit(user), false, now);
        } else if (channel == Notification.Channel.EMAIL) {
            var mail = new Notification(user, channel, category, clip(subject, 200), clip(body, 2000), link, address, now);
            mail.chargeTo(unit != null ? unit : settings.homeUnit(user), null);
            notifications.save(mail);
        }
    }

    /** The approved message templates in force today; empty when none is approved or the value cannot be read. */
    java.util.Optional<List<NotificationTemplates.Template>> templates() {
        return config.effective(NotificationTemplates.KEY, clock.today()).map(v -> {
            var problems = new java.util.ArrayList<String>();
            var list = NotificationTemplates.parse(v.value(), json, problems);
            if (!problems.isEmpty()) {
                log.warn("Notification templates in force cannot be used: {}", problems);
                return List.<NotificationTemplates.Template>of();
            }
            return list;
        });
    }

    /** Whether {@code user} may see the delivery log and SMS usage (for the SMS usage notice). */
    boolean canSee(long user) {
        return access.userCan(user, DeliveryAdmin.READ, ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY);
    }

    Set<String> smsCategories() {
        return config.effective(SMS_CATEGORIES_KEY, clock.today())
                .map(v -> Arrays.stream(v.value().split(",")).map(String::trim).filter(s -> !s.isEmpty())
                        .collect(Collectors.toSet()))
                .orElse(Set.of());
    }

    Optional<ChannelSender> sender(Notification.Channel channel) {
        return Optional.ofNullable(senders.get(channel));
    }

    @Transactional(readOnly = true)
    public List<NoticeView> inbox(boolean unreadOnly, int limit) {
        long me = me();
        return notifications.inbox(me, unreadOnly, org.springframework.data.domain.PageRequest.of(0, Math.min(Math.max(limit, 1), 200)))
                .stream().map(x -> new NoticeView(x.getPublicId(), NoticeKinds.label(x.getCategory()), x.getSubject(), x.getBody(), x.getLink(),
                        x.getStatus() == Notification.Status.READ, x.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public long unreadCount() {
        return notifications.unreadCount(me());
    }

    @Transactional
    public void markRead(UUID id) {
        var n = notifications.findByPublicId(id).filter(x -> x.getRecipientUserId() == me())
                .orElseThrow(() -> new Errors.NotFound("Notification"));
        n.markRead(clock.now());
    }

    @Transactional
    public int markAllRead() {
        return notifications.markAllRead(me(), clock.now());
    }

    private static long me() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String clip(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
