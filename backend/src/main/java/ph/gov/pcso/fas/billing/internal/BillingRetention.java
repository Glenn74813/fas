package ph.gov.pcso.fas.billing.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.Retained;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;

/** Billing records for the retention schedule (MP 19-06). */
@Configuration(proxyBeanMethods = false)
class BillingRetention {

    @Bean
    RetainedRecords billRecords(JdbcClient jdbc) {
        return Retained.of("BILLS", "Bills, e-invoices and e-receipts", () -> jdbc.sql(
                "SELECT YEAR(due_date), COUNT(*) FROM bill.billing_statement WHERE status <> 'DRAFT' GROUP BY YEAR(due_date) ORDER BY 1")
                .query((rs, n) -> new RetainedRecords.YearCount(rs.getInt(1), rs.getLong(2))).list());
    }
}
