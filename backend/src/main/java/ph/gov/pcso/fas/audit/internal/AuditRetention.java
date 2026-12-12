package ph.gov.pcso.fas.audit.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * The audit trail on the retention schedule (TOR 1.13; MP 19-06).
 */
@Configuration(proxyBeanMethods = false)
class AuditRetention {

    @Bean
    RetainedRecords auditTrailRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "AUDIT", "Audit trail entries", "aud.audit_event").module("Audit")
                .number("CAST(t.seq AS NVARCHAR(30))").date("CAST(DATEADD(HOUR, 8, t.occurred_at) AS DATE)").party("t.actor_name")
                .settled("1 = 1", "recorded");
    }
}
