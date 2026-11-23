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
 * Creates notices (in-app always; e-mail when the user has an address and an e-mail channel is configured; SMS when
 * the user has a mobile number, an SMS channel is configured, and the category is listed in the approved setting
 * {@value #SMS_CATEGORIES_KEY}). No SMS category is enabled by default.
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

    NotificationService(NotificationRepository notifications, UserDirectory users, ConfigLookup config,
            BusinessClock clock, org.springframework.beans.factory.ObjectProvider<ChannelSender> available) {
        this.notifications = notifications;
        this.users = users;
        this.config = config;
        this.clock = clock;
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
        var user = users.find(n.recipientUserId()).filter(UserDirectory.UserRef::active).orElse(null);
        if (user == null) {
            return; // disabled or unknown users receive nothing
        }
        var subject = clip(n.subject(), 200);
        var body = clip(n.body(), 2000);
        var now = clock.now();
        notifications.save(new Notification(user.id(), Notification.Channel.IN_APP, n.category(), subject, body, n.link(), null, now));
        if (senders.containsKey(Notification.Channel.EMAIL) && notBlank(user.email())) {
            notifications.save(new Notification(user.id(), Notification.Channel.EMAIL, n.category(), subject, body, n.link(),
                    user.email(), now));
        }
        if (senders.containsKey(Notification.Channel.SMS) && notBlank(user.mobileNumber()) && smsCategories().contains(n.category())) {
            notifications.save(new Notification(user.id(), Notification.Channel.SMS, n.category(), subject,
                    clip(subject + ". Open FAS to review.", 160), null, user.mobileNumber(), now));
        }
    }

    Set<String> smsCategories() {
        return config.effective(SMS_CATEGORIES_KEY, LocalDate.now(ph.gov.pcso.fas.shared.time.BusinessClock.BUSINESS_ZONE))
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
                .stream().map(x -> new NoticeView(x.getPublicId(), x.getCategory(), x.getSubject(), x.getBody(), x.getLink(),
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
