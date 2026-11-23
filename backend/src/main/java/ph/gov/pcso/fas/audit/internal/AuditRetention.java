package ph.gov.pcso.fas.audit.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.Retained;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;

/** The audit trail in the retention schedule (MP 19-06). */
@Configuration(proxyBeanMethods = false)
class AuditRetention {

    @Bean
    RetainedRecords auditRecords(JdbcClient jdbc) {
        return Retained.of("AUDIT", "Audit trail entries", () -> jdbc.sql(
                "SELECT YEAR(DATEADD(HOUR, 8, occurred_at)), COUNT_BIG(*) FROM aud.audit_event GROUP BY YEAR(DATEADD(HOUR, 8, occurred_at)) ORDER BY 1")
                .query((rs, n) -> new RetainedRecords.YearCount(rs.getInt(1), rs.getLong(2))).list());
    }
}
