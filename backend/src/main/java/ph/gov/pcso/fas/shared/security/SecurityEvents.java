package ph.gov.pcso.fas.shared.security;

/**
 * Security monitoring (MP-16.1-05; TOR 27.5.6, 27.6.6, 27.6.16). Modules report what they see; the operations module
 * audits each signal and alerts the security administrators when a pattern crosses its threshold (repeated failed
 * sign-ins from one address, repeated denials of one user, throttling, any unauthorized unmask attempt).
 */
public interface SecurityEvents {

    enum Kind {
        /** A sign-in that the identity provider or the FAS refused. */
        SIGN_IN_FAILED,
        /** A signed-in user lacked the permission for an action. */
        ACCESS_DENIED,
        /** A client exceeded the request rate. */
        RATE_LIMITED,
        /** A user without the right tried to reveal a masked value. */
        UNMASK_DENIED,
        /** A disabled or unknown user presented a valid session. */
        INACTIVE_USER
    }

    /** {@code subject} is what the signal is about (permission, masked field, ...); never a secret or personal data. */
    void signal(Kind kind, String subject);

    SecurityEvents NONE = (k, s) -> {
    };
}
