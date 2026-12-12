package ph.gov.pcso.fas.billing.internal;

import java.math.RoundingMode;
import java.time.LocalDate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.SourceDocuments;

/** The bill behind a journal, for the drilldown from the ledgers (TOR 7.2). */
@Configuration(proxyBeanMethods = false)
class BillingSourceDocuments {

    @Bean
    SourceDocuments billSource(JdbcClient jdbc) {
        return SourceDocuments.of("BILL", ref -> jdbc.sql("""
                SELECT b.bill_no, b.bill_date, c.name, b.total, b.status, b.particulars, b.fund_code, b.public_id
                FROM bill.billing_statement b JOIN bill.customer c ON c.id = b.customer_id WHERE b.bill_no = :ref""")
                .param("ref", ref)
                .query((rs, n) -> new SourceDocuments.Header("Bill", rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3),
                        rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP), rs.getString(5), rs.getString(6), rs.getString(7),
                        "/billing?tab=bills&id=" + rs.getString(8).toLowerCase(java.util.Locale.ROOT))).optional());
    }
}
