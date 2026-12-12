package ph.gov.pcso.fas.coaaudit.internal;

import java.util.HashSet;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;
import ph.gov.pcso.fas.shared.integrity.UnsettledAuditFindings;

/**
 * COA findings for records retention (TOR 1.13): the documents on open or appealed notices of suspension, disallowance
 * or charge are not finally settled, so they are never disposed of; and the notices themselves are kept on the schedule.
 */
@Configuration(proxyBeanMethods = false)
class CoaRetention {

    @Bean
    UnsettledAuditFindings coaUnsettledFindings(JdbcClient jdbc) {
        return () -> new HashSet<>(jdbc.sql("SELECT DISTINCT transaction_ref FROM coa.audit_notice WHERE status IN ('OPEN', 'APPEALED')").query(String.class)
                .list().stream().map(s -> s.trim().toUpperCase(Locale.ROOT)).toList());
    }

    @Bean
    RetainedRecords coaNoticeRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "COA_NOTICES", "COA notices of suspension, disallowance and charge", "coa.audit_notice").module("COA audit findings")
                .number("t.notice_no").date("t.notice_date").amount("t.amount").party("t.transaction_ref")
                .clock("t.closed_on", "the date the notice was settled or lifted").settled("t.status IN ('SETTLED', 'LIFTED')", "settled or lifted");
    }
}
