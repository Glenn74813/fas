package ph.gov.pcso.fas.integration;

import java.util.Map;
import java.util.UUID;

/**
 * Sends a message to another system through the transactional outbox (C AD-02; H "Adapter pattern"). Call it inside
 * the transaction that makes the business change: the message is stored with it, or not at all, and the relay
 * delivers it afterwards with retry, backoff and a dead-letter state. The same idempotency key always returns the
 * same message, so a repeated call never sends twice.
 */
public interface OutboxApi {

    /**
     * @param channel        a configured outbound channel (e.g. a webhook endpoint); unknown channels are held, not lost
     * @param messageType    what the message says, e.g. {@code WORKFLOW_COMPLETED}
     * @param sourceModule   the module that produced it
     * @param sourceRef      the record it is about
     * @param idempotencyKey unique per message; the receiver gets it too, to discard duplicates
     * @param data           the message body; only plain JSON values
     */
    record Message(String channel, String messageType, String sourceModule, String sourceRef, String idempotencyKey,
            Map<String, Object> data) {
    }

    UUID enqueue(Message message);
}
