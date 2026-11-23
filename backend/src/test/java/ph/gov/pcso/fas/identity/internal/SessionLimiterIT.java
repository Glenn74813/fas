package ph.gov.pcso.fas.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * One session per user (RMC 5-2021 Annex B item 11.b): signing in again ends the user's earlier session, keeps the new
 * one and other users' sessions, and the ending is in the audit trail.
 */
class SessionLimiterIT extends SqlServerIntegrationTest {

    @Autowired
    SessionLimiter limiter;
    @Autowired
    FindByIndexNameSessionRepository<? extends Session> sessions;
    @Autowired
    JdbcClient jdbc;

    @Test
    void aNewSignInEndsTheUsersOtherSessionsOnly() {
        var user = UUID.randomUUID().toString();
        var other = UUID.randomUUID().toString();
        var earlier = open(user);
        var current = open(user);
        var someoneElse = open(other);

        assertThat(limiter.endOtherSessions(user, current)).isEqualTo(1);

        assertThat(sessions.findById(earlier)).isNull();
        assertThat(sessions.findById(current)).isNotNull();
        assertThat(sessions.findById(someoneElse)).isNotNull();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'OTHER_SESSIONS_ENDED' AND object_id = :p").param("p", user)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(limiter.endOtherSessions(user, current)).isZero();
    }

    private String open(String principal) {
        return open(sessions, principal);
    }

    private static <S extends Session> String open(FindByIndexNameSessionRepository<S> repo, String principal) {
        S s = repo.createSession();
        s.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, principal);
        repo.save(s);
        return s.getId();
    }
}
