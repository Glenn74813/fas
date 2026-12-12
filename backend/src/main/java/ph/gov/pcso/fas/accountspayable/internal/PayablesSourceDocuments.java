package ph.gov.pcso.fas.accountspayable.internal;

import java.math.RoundingMode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.SourceDocuments;

/** The disbursement voucher behind a journal, for the drilldown from the ledgers (TOR 7.2). */
@Configuration(proxyBeanMethods = false)
class PayablesSourceDocuments {

    @Bean
    SourceDocuments disbursementVoucherSource(JdbcClient jdbc) {
        return SourceDocuments.of("DISBURSEMENT_VOUCHER", ref -> jdbc.sql("""
                SELECT dv_no, dv_date, payee_name, gross_amount, status, particulars, fund_code, public_id
                FROM ap.disbursement_voucher WHERE dv_no = :ref""").param("ref", ref)
                .query((rs, n) -> new SourceDocuments.Header("Disbursement voucher", rs.getString(1), rs.getObject(2, java.time.LocalDate.class),
                        rs.getString(3), rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP), rs.getString(5), rs.getString(6), rs.getString(7),
                        "/payables?id=" + rs.getString(8).toLowerCase(java.util.Locale.ROOT))).optional());
    }
}
