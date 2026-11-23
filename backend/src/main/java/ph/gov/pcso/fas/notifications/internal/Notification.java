package ph.gov.pcso.fas.notifications.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/**
 * One notice on one channel. In-app notices go UNREAD → READ; e-mail and SMS go PENDING → SENDING → SENT, or back
 * to PENDING with a later {@code nextAttemptAt} after a failure, and FAILED once retries are exhausted.
 */
@Entity
@Table(name = "notification", schema = "ntf")
class Notification extends BaseEntity {

    enum Channel { IN_APP, EMAIL, SMS }

    enum Status { UNREAD, READ, PENDING, SENDING, SENT, FAILED }

    @Column(name = "recipient_user_id", nullable = false, updatable = false)
    private long recipientUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, updatable = false, length = 10)
    private Channel channel;

    @Column(name = "category", nullable = false, updatable = false, length = 40)
    private String category;

    @Column(name = "subject", nullable = false, updatable = false, length = 200)
    private String subject;

    @Column(name = "body", nullable = false, updatable = false, length = 2000)
    private String body;

    @Column(name = "link", length = 400, updatable = false)
    private String link;

    /** Address captured at queue time so later profile edits do not redirect an already-queued message. */
    @Column(name = "address", length = 256, updatable = false)
    private String address;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected Notification() {
    }

    Notification(long recipient, Channel channel, String category, String subject, String body, String link,
            String address, Instant now) {
        this.recipientUserId = recipient;
        this.channel = channel;
        this.category = category;
        this.subject = subject;
        this.body = body;
        this.link = link;
        this.address = address;
        this.createdAt = now;
        this.status = channel == Channel.IN_APP ? Status.UNREAD : Status.PENDING;
        this.nextAttemptAt = channel == Channel.IN_APP ? null : now;
    }

    void markRead(Instant now) {
        if (status == Status.UNREAD) {
            status = Status.READ;
            readAt = now;
        }
    }

    void sent(Instant now) {
        status = Status.SENT;
        sentAt = now;
        lastError = null;
    }

    /** Records a failed attempt; returns true if the notice gave up (FAILED). */
    boolean failed(String error, Instant now) {
        attempts++;
        lastError = error == null ? "unknown error" : error.length() > 500 ? error.substring(0, 500) : error;
        var delay = Backoff.delayAfter(attempts);
        if (delay == null) {
            status = Status.FAILED;
            nextAttemptAt = null;
            return true;
        }
        status = Status.PENDING;
        nextAttemptAt = now.plus(delay);
        return false;
    }

    long getRecipientUserId() {
        return recipientUserId;
    }

    Channel getChannel() {
        return channel;
    }

    String getCategory() {
        return category;
    }

    String getSubject() {
        return subject;
    }

    String getBody() {
        return body;
    }

    String getLink() {
        return link;
    }

    String getAddress() {
        return address;
    }

    Status getStatus() {
        return status;
    }

    int getAttempts() {
        return attempts;
    }

    String getLastError() {
        return lastError;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getReadAt() {
        return readAt;
    }
}
