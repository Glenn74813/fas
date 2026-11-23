package ph.gov.pcso.fas.integration.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;

/** Integration consistency checks for recovery (MP 19-04). */
@Configuration(proxyBeanMethods = false)
class IntegrationChecks {

    @Bean
    IntegrityCheck outboxNotStuck(JdbcClient jdbc) {
        return IntegrityCheck.of("INTG_STUCK", "Integrations", "No outbound message has been held in sending for more than 10 minutes",
                "A node stopped while sending. The relay releases such claims by itself; if they stay, release them on the Integrations page.",
                () -> jdbc.sql("SELECT CONCAT(channel, ' #', id) FROM intg.outbox_message WHERE status = 'SENDING' AND claimed_at < DATEADD(MINUTE, -10, SYSUTCDATETIME())")
                        .query(String.class).list());
    }

    @Bean
    IntegrityCheck outboxNotDead(JdbcClient jdbc) {
        return IntegrityCheck.of("INTG_DEAD", "Integrations", "No outbound message has failed for good",
                "Open the Integrations page, correct the cause and release the messages.",
                () -> jdbc.sql("SELECT CONCAT(channel, ' #', id) FROM intg.outbox_message WHERE status = 'DEAD'").query(String.class).list());
    }
}
