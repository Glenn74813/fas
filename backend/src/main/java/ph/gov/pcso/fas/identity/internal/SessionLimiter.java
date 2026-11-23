package ph.gov.pcso.fas.identity.internal;

import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;

/**
 * One session per user (RMC 5-2021 Annex B item 11.b: a user ID is not active on more than one terminal at a time): a
 * sign-in ends the user's other sessions, so the terminal used last is the only one still signed in.
 */
@Component
public class SessionLimiter {

    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final AuditTrail audit;

    SessionLimiter(FindByIndexNameSessionRepository<? extends Session> sessions, AuditTrail audit) {
        this.sessions = sessions;
        this.audit = audit;
    }

    /** Ends every session of {@code principal} (the Entra object ID) other than {@code keep}; returns how many. */
    @Transactional
    public int endOtherSessions(String principal, String keep) {
        var others = sessions.findByPrincipalName(principal).keySet().stream().filter(id -> !id.equals(keep)).toList();
        others.forEach(sessions::deleteById);
        if (!others.isEmpty()) {
            audit.record(AuditEntry.of("identity", "sessions", "OTHER_SESSIONS_ENDED").object("Principal", principal)
                    .after(java.util.Map.of("ended", others.size())).build());
        }
        return others.size();
    }
}
