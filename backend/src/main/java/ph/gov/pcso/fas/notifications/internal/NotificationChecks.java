package ph.gov.pcso.fas.notifications.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;

/** Notification consistency checks for recovery (MP 19-04). */
@Configuration(proxyBeanMethods = false)
class NotificationChecks {

    @Bean
    IntegrityCheck noticesNotStuck(JdbcClient jdbc) {
        return IntegrityCheck.of("NTF_STUCK", "Notifications", "No e-mail or SMS has been held in sending for more than 10 minutes",
                "A node stopped while sending. The dispatcher releases such claims by itself on its next run; if they stay, check the job is enabled.",
                () -> jdbc.sql("SELECT CONCAT(channel, ' #', id) FROM ntf.notification WHERE status = 'SENDING' AND claimed_at < DATEADD(MINUTE, -10, SYSUTCDATETIME())")
                        .query(String.class).list());
    }
}
