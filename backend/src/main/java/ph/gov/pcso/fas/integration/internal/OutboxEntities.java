package ph.gov.pcso.fas.integration.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** One outbound message (intg.outbox_message). */
@Entity
@Table(schema = "intg", name = "outbox_message")
class OutboxMessage extends BaseEntity {

    enum Status { PENDING, SENDING, DELIVERED, HELD, DEAD }

    @Column(name = "channel", nullable = false, updatable = false, length = 30)
    private String channel;
    @Column(name = "message_type", nullable = false, updatable = false, length = 60)
    private String messageType;
    @Column(name = "source_module", nullable = false, updatable = false, length = 40)
    private String sourceModule;
    @Column(name = "source_ref", nullable = false, updatable = false, length = 200)
    private String sourceRef;
    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 200)
    private String idempotencyKey;
    @Column(name = "payload", nullable = false, updatable = false)
    private String payload;
    @Column(name = "payload_sha256", nullable = false, updatable = false, length = 64)
    private String payloadSha256;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "attempts", nullable = false)
    private int attempts;
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;
    @Column(name = "claimed_at")
    private Instant claimedAt;
    @Column(name = "last_error", length = 2000)
    private String lastError;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "delivered_at")
    private Instant deliveredAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OutboxMessage() {
    }

    OutboxMessage(String channel, String messageType, String sourceModule, String sourceRef, String idempotencyKey,
            String heldBecause, Instant now) {
        this.channel = channel;
        this.messageType = messageType;
        this.sourceModule = sourceModule;
        this.sourceRef = sourceRef;
        this.idempotencyKey = idempotencyKey;
        this.status = heldBecause == null ? Status.PENDING : Status.HELD;
        this.lastError = heldBecause;
        this.nextAttemptAt = heldBecause == null ? now : null;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Set once, before the message is first saved (the payload carries the message's own public ID). */
    void payload(String payload, String sha256) {
        if (this.payload != null) {
            throw new IllegalStateException("The payload of a message never changes");
        }
        this.payload = payload;
        this.payloadSha256 = sha256;
    }

    void delivered(Instant now) {
        attempts++;
        status = Status.DELIVERED;
        deliveredAt = now;
        lastError = null;
        nextAttemptAt = null;
        claimedAt = null;
        updatedAt = now;
    }

    /** A failed attempt: try again at {@code next}, or dead-letter the message when {@code next} is null. */
    void failed(String error, Instant next, Instant now) {
        attempts++;
        lastError = error;
        status = next == null ? Status.DEAD : Status.PENDING;
        nextAttemptAt = next;
        claimedAt = null;
        updatedAt = now;
    }

    /** Not attempted (e.g. the channel's circuit is open): back in the queue without counting an attempt. */
    void deferred(Instant next, String why, Instant now) {
        status = Status.PENDING;
        nextAttemptAt = next;
        lastError = why;
        claimedAt = null;
        updatedAt = now;
    }

    void held(String why, Instant now) {
        status = Status.HELD;
        lastError = why;
        nextAttemptAt = null;
        claimedAt = null;
        updatedAt = now;
    }

    void released(Instant now) {
        status = Status.PENDING;
        nextAttemptAt = now;
        updatedAt = now;
    }

    String getChannel() {
        return channel;
    }

    String getMessageType() {
        return messageType;
    }

    String getSourceModule() {
        return sourceModule;
    }

    String getSourceRef() {
        return sourceRef;
    }

    String getIdempotencyKey() {
        return idempotencyKey;
    }

    String getPayload() {
        return payload;
    }

    String getPayloadSha256() {
        return payloadSha256;
    }

    Status getStatus() {
        return status;
    }

    int getAttempts() {
        return attempts;
    }

    Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    String getLastError() {
        return lastError;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getDeliveredAt() {
        return deliveredAt;
    }

    Instant getUpdatedAt() {
        return updatedAt;
    }
}

/** One delivery attempt (intg.integration_attempt), kept for every try. */
@Entity
@Table(schema = "intg", name = "integration_attempt")
class IntegrationAttempt {

    enum Outcome { DELIVERED, RETRY, REJECTED, SKIPPED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "message_id", nullable = false, updatable = false)
    private long messageId;
    @Column(name = "attempt_no", nullable = false, updatable = false)
    private int attemptNo;
    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;
    @Column(name = "finished_at", nullable = false, updatable = false)
    private Instant finishedAt;
    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, updatable = false, length = 10)
    private Outcome outcome;
    @Column(name = "http_status", updatable = false)
    private Integer httpStatus;
    @Column(name = "detail", updatable = false, length = 2000)
    private String detail;

    protected IntegrationAttempt() {
    }

    IntegrationAttempt(long messageId, int attemptNo, Instant startedAt, Instant finishedAt, Outcome outcome, Integer httpStatus, String detail) {
        this.messageId = messageId;
        this.attemptNo = attemptNo;
        this.startedAt = startedAt;
        this.finishedAt = finishedAt;
        this.outcome = outcome;
        this.httpStatus = httpStatus;
        this.detail = detail;
    }

    int getAttemptNo() {
        return attemptNo;
    }

    Instant getStartedAt() {
        return startedAt;
    }

    Instant getFinishedAt() {
        return finishedAt;
    }

    Outcome getOutcome() {
        return outcome;
    }

    Integer getHttpStatus() {
        return httpStatus;
    }

    String getDetail() {
        return detail;
    }
}

interface OutboxMessageRepository extends JpaRepository<OutboxMessage, Long> {

    Optional<OutboxMessage> findByPublicId(UUID publicId);

    Optional<OutboxMessage> findByIdempotencyKey(String key);

    @Query("select m from OutboxMessage m where (:status is null or m.status = :status) and (:channel is null or m.channel = :channel) order by m.updatedAt desc, m.id desc")
    List<OutboxMessage> search(@Param("status") OutboxMessage.Status status, @Param("channel") String channel, Pageable page);

    List<OutboxMessage> findBySourceModuleAndSourceRefOrderByIdAsc(String sourceModule, String sourceRef);
}

interface IntegrationAttemptRepository extends JpaRepository<IntegrationAttempt, Long> {

    List<IntegrationAttempt> findByMessageIdOrderByAttemptNoAsc(long messageId);
}
