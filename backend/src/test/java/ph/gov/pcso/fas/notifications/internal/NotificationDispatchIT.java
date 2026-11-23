package ph.gov.pcso.fas.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** Outbox-style delivery with retries, through the simulated e-mail channel (TOR 8.1). */
@Tag("MP-15-09")
class NotificationDispatchIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    NotificationApi notifications;
    @Autowired
    NotificationService service;
    @Autowired
    DispatchJob dispatch;
    @Autowired
    SimulatedEmailSender email;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long user;

    @BeforeEach
    void setUp() {
        user = new IdentityFixtures(ctx).user("Mail Recipient");
        email.sent.clear();
        email.failWith = null;
    }

    private void notifyUser(String subject) {
        tx.executeWithoutResult(s -> notifications.notify(new NotificationApi.Notice(user, "TASK_PENDING", subject, "body", "/tasks")));
    }

    @Test
    void inAppAndEmailAreCreatedAndEmailIsDeliveredOnce() {
        notifyUser("Approval needed: test");
        assertThat(Actors.as(user, () -> service.unreadCount())).isEqualTo(1);
        drain(); // other tests leave queued messages in the shared database
        drain();
        assertThat(email.sent).filteredOn(m -> m.subject().equals("Approval needed: test")).hasSize(1);
    }

    @Test
    void failuresAreRetriedLaterNotLost() {
        email.failWith = "relay unavailable";
        notifyUser("Retry me");
        drain();
        var row = jdbc.sql("SELECT status, attempts FROM ntf.notification WHERE subject = 'Retry me' AND channel = 'EMAIL'")
                .query((rs, n) -> rs.getString(1) + ":" + rs.getInt(2)).single();
        assertThat(row).isEqualTo("PENDING:1");
    }

    /** Dispatches until nothing is due (failed sends are rescheduled into the future, so this terminates). */
    private void drain() {
        while (dispatch.dispatch() > 0) {
            // keep going
        }
    }

    @Test
    void rolledBackBusinessChangesSendNothing() {
        try {
            tx.executeWithoutResult(s -> {
                notifications.notify(new NotificationApi.Notice(user, "TASK_PENDING", "Never sent", "b", null));
                throw new IllegalStateException("rollback");
            });
        } catch (IllegalStateException expected) {
            // business change failed
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE subject = 'Never sent'").query(Long.class).single()).isZero();
    }

    @Test
    void smsIsOffUntilPcsoApprovesCategories() {
        assertThat(service.smsCategories()).isEmpty();
    }
}
