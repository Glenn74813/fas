package ph.gov.pcso.fas.notifications;

/**
 * Sends a notice to a FAS user through in-system alert, e-mail and SMS (TOR 8.1, 22.2.3, 23.6). The in-app alert is
 * always created; e-mail and SMS are queued in the caller's transaction and delivered by a background job with
 * retries, so a notice is sent if and only if the business change commits.
 *
 * <p>Keep notices free of sensitive data: they say that something needs attention and link into FAS, where the
 * user's permissions apply.
 */
public interface NotificationApi {

    record Notice(long recipientUserId, String category, String subject, String body, String link) {
    }

    void notify(Notice notice);

    /** As {@link #notify(Notice)}, charging any SMS to {@code orgUnitId}, the office the notice concerns (SMS usage by department, TOR 8.2). */
    default void notify(Notice notice, Long orgUnitId) {
        notify(notice);
    }
}
