package ph.gov.pcso.fas.accountspayable.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.Retained;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;

/** Payables records for the retention schedule (MP 19-06). */
@Configuration(proxyBeanMethods = false)
class PayablesRetention {

    @Bean
    RetainedRecords voucherRecords(JdbcClient jdbc) {
        return Retained.of("VOUCHERS", "Disbursement vouchers", () -> jdbc.sql(
                "SELECT YEAR(dv_date), COUNT(*) FROM ap.disbursement_voucher WHERE dv_no IS NOT NULL GROUP BY YEAR(dv_date) ORDER BY 1")
                .query((rs, n) -> new RetainedRecords.YearCount(rs.getInt(1), rs.getLong(2))).list());
    }
}
