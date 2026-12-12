package ph.gov.pcso.fas.integration;

/**
 * An outbound channel answered inside the FAS itself instead of over the network: a SIMULATOR of a partner (e.g. a
 * bank) for tests and the demo. Such beans exist only with {@code fas.integrations.allow-simulators}, never in
 * production. The outbox relay delivers to it like to any channel, with the same attempts, retries and audit.
 */
public interface LocalChannel {

    /** The channel name messages are sent to (compared without regard to case). */
    String channel();

    /** The partner's answer: accepted, or rejected with the reason (rejections are not retried). */
    record Answer(boolean accepted, String detail) {
    }

    /**
     * Receives one message (the outbox envelope as JSON, as a webhook receiver would get it). Throwing counts as the
     * partner being unreachable: the message is retried.
     */
    Answer receive(String messageType, String idempotencyKey, String envelopeJson);
}
