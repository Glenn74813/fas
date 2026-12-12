package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.RoundingMode;
import java.time.LocalDate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.SourceDocuments;

/** The check behind a journal (written "bank account code:check number"), for the drilldown from the ledgers (TOR 7.2). */
@Configuration(proxyBeanMethods = false)
class CheckSourceDocuments {

    @Bean
    SourceDocuments checkSource(JdbcClient jdbc) {
        return SourceDocuments.of("CHECK", ref -> {
            var at = ref.indexOf(':');
            if (at < 1) {
                return java.util.Optional.empty();
            }
            return jdbc.sql("""
                    SELECT c.check_no, c.check_date, c.payee_name, c.amount, c.status, CONCAT(b.bank_name, ' ', b.account_number), b.fund_code
                    FROM chk.[check] c JOIN cash.bank_account b ON b.id = c.bank_account_id WHERE b.code = :bank AND c.check_no = :no""")
                    .param("bank", ref.substring(0, at)).param("no", ref.substring(at + 1))
                    .query((rs, n) -> new SourceDocuments.Header("Check", rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3),
                            rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP), rs.getString(5), "Drawn on " + rs.getString(6), rs.getString(7), "/checks"))
                    .optional();
        });
    }
}
