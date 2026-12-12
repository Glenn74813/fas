package ph.gov.pcso.fas.notifications;

/**
 * E-mail to a person outside FAS, such as a customer receiving an e-invoice (RMC 98-2026: an e-invoice is transmitted
 * to the buyer electronically). It goes through the same mail service as notices to users ({@link NotificationApi});
 * the caller keeps its own record of what was sent and retries.
 */
public interface OutboundMail {

    /**
     * @param sent      the mail service accepted the message
     * @param simulated it was the simulator of tests and the local portal, not a real mail service
     * @param error     why it was not sent
     */
    record Outcome(boolean sent, boolean simulated, String error) {
    }

    /** Sends now and reports the outcome; it does not throw. */
    Outcome send(String to, String subject, String body);
}
