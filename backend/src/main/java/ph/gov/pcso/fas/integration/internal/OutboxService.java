package ph.gov.pcso.fas.integration.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.integration.OutboxApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Writes messages into the outbox and lets integration administrators watch and release them. */
@Service
class OutboxService implements OutboxApi {

    static final String MODULE = "integration";
    static final String READ = "intg:outbox:read";
    static final String ADMIN = "intg:outbox:admin";

    record MessageView(UUID id, String channel, String messageType, String sourceModule, String sourceRef, String idempotencyKey,
            String status, int attempts, Instant nextAttemptAt, String lastError, Instant createdAt, Instant deliveredAt, Instant updatedAt) {
    }

    record AttemptView(int attemptNo, Instant startedAt, Instant finishedAt, String outcome, Integer httpStatus, String detail) {
    }

    record MessageDetail(MessageView message, String payload, String payloadSha256, List<AttemptView> attempts) {
    }

    private final OutboxMessageRepository messages;
    private final IntegrationAttemptRepository attempts;
    private final Channels channels;
    private final ObjectMapper json;
    private final BusinessClock clock;
    private final AccessGuard access;
    private final AuditTrail audit;

    OutboxService(OutboxMessageRepository messages, IntegrationAttemptRepository attempts, Channels channels, ObjectMapper json,
            BusinessClock clock, AccessGuard access, AuditTrail audit) {
        this.messages = messages;
        this.attempts = attempts;
        this.channels = channels;
        this.json = json;
        this.clock = clock;
        this.access = access;
        this.audit = audit;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(Message m) {
        if (m.idempotencyKey() == null || m.idempotencyKey().isBlank() || m.messageType() == null || m.messageType().isBlank()) {
            throw new IllegalArgumentException("An outbox message needs a type and an idempotency key");
        }
        var existing = messages.findByIdempotencyKey(m.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().getPublicId();
        }
        var now = clock.now();
        var channel = Channels.normalise(m.channel());
        var message = new OutboxMessage(channel, m.messageType(), m.sourceModule(), m.sourceRef(), m.idempotencyKey(),
                channels.problem(channel).orElse(null), now);
        var id = message.getPublicId();
        // the envelope the receiver gets; its ID and idempotency key are repeated in the headers
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("id", id.toString());
        envelope.put("type", m.messageType());
        envelope.put("occurredAt", now.toString());
        envelope.put("idempotencyKey", m.idempotencyKey());
        envelope.put("source", Map.of("system", "PCSO-FAS", "module", m.sourceModule(), "ref", m.sourceRef()));
        envelope.put("data", m.data() == null ? Map.of() : m.data());
        String payload;
        try {
            payload = json.writeValueAsString(envelope);
        } catch (Exception e) {
            throw new IllegalArgumentException("The message body is not plain JSON", e);
        }
        message.payload(payload, sha256(payload));
        var saved = messages.save(message);
        audit.record(AuditEntry.of(MODULE, "outbox", "OUTBOX_QUEUED").object("OutboxMessage", id)
                .transactionRef(ref(m.sourceModule(), m.sourceRef()))
                .after(Map.of("channel", channel, "type", m.messageType(), "status", saved.getStatus().name())).build());
        return id;
    }

    /** The audit trail's transaction reference (at most 100 characters). */
    static String ref(String module, String sourceRef) {
        var r = module + ":" + sourceRef;
        return r.length() <= 100 ? r : r.substring(0, 100);
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional(readOnly = true)
    public List<MessageView> list(String status, String channel) {
        access.require(READ);
        OutboxMessage.Status s;
        try {
            s = status == null || status.isBlank() ? null : OutboxMessage.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("OUTBOX_STATUS", "Unknown status " + status);
        }
        var c = channel == null || channel.isBlank() ? null : Channels.normalise(channel);
        return messages.search(s, c, PageRequest.of(0, 500)).stream().map(OutboxService::view).toList();
    }

    @Transactional(readOnly = true)
    public MessageDetail detail(UUID id) {
        access.require(READ);
        var m = messages.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Outbox message"));
        return new MessageDetail(view(m), m.getPayload(), m.getPayloadSha256(), attempts.findByMessageIdOrderByAttemptNoAsc(m.getId()).stream()
                .map(a -> new AttemptView(a.getAttemptNo(), a.getStartedAt(), a.getFinishedAt(), a.getOutcome().name(), a.getHttpStatus(), a.getDetail()))
                .toList());
    }

    /** Puts a held or dead-lettered message back in the queue, once its channel can be used. */
    @Transactional
    public MessageView release(UUID id, String reason) {
        access.require(ADMIN);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for releasing the message");
        }
        var m = messages.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Outbox message"));
        if (m.getStatus() != OutboxMessage.Status.HELD && m.getStatus() != OutboxMessage.Status.DEAD) {
            throw new Errors.RuleViolation("OUTBOX_NOT_RELEASABLE", "Only held or failed messages can be released; this one is " + m.getStatus());
        }
        var problem = channels.problem(m.getChannel());
        if (problem.isPresent()) {
            throw new Errors.RuleViolation("CHANNEL_NOT_CONFIGURED", problem.get());
        }
        var before = m.getStatus().name();
        m.released(clock.now());
        audit.record(AuditEntry.of(MODULE, "outbox", "OUTBOX_RELEASED").object("OutboxMessage", id).reason(reason.trim())
                .before(Map.of("status", before)).after(Map.of("status", m.getStatus().name())).build());
        return view(m);
    }

    public List<Channels.ChannelView> channels() {
        access.require(READ);
        return List.copyOf(channels.views(clock.now()).values());
    }

    static MessageView view(OutboxMessage m) {
        return new MessageView(m.getPublicId(), m.getChannel(), m.getMessageType(), m.getSourceModule(), m.getSourceRef(), m.getIdempotencyKey(),
                m.getStatus().name(), m.getAttempts(), m.getNextAttemptAt(), m.getLastError(), m.getCreatedAt(), m.getDeliveredAt(), m.getUpdatedAt());
    }
}
