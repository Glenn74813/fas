package ph.gov.pcso.fas.operations.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;

/** Operations consistency checks for recovery (MP 19-04). */
@Configuration(proxyBeanMethods = false)
class OperationsChecks {

    @Bean
    IntegrityCheck retriesNotLeftOpen(JdbcClient jdbc) {
        return IntegrityCheck.of("OPS_IDEMPOTENCY", "Operations", "No retry-safe request was left unfinished for more than 10 minutes",
                "The request was cut off (a stopped node or a lost connection) and did not commit. The client may send it again with a new key.",
                () -> jdbc.sql("SELECT CONCAT(method, ' ', path) FROM ops.idempotency_key WHERE status = 'IN_PROGRESS' AND created_at < DATEADD(MINUTE, -10, SYSUTCDATETIME())")
                        .query(String.class).list());
    }
}
