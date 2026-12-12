package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.RoundingMode;
import java.time.LocalDate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.SourceDocuments;

/** Official receipts and deposits behind journals, for the drilldown from the ledgers (TOR 7.2). */
@Configuration(proxyBeanMethods = false)
class CashSourceDocuments {

    @Bean
    SourceDocuments cashReceiptSource(JdbcClient jdbc) {
        return SourceDocuments.of("CASH_RECEIPT", ref -> jdbc.sql("""
                SELECT receipt_no, receipt_date, payor_name, total_amount, status, fund_code FROM cash.receipt WHERE receipt_no = :ref""")
                .param("ref", ref)
                .query((rs, n) -> new SourceDocuments.Header("Official receipt", rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3),
                        rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP), rs.getString(5), null, rs.getString(6), "/cash")).optional());
    }

    @Bean
    SourceDocuments depositSource(JdbcClient jdbc) {
        return SourceDocuments.of("DEPOSIT", ref -> jdbc.sql("""
                SELECT d.deposit_no, d.deposit_date, CONCAT(b.bank_name, ' ', b.account_number), d.total_amount, d.fund_code
                FROM cash.deposit d JOIN cash.bank_account b ON b.id = d.bank_account_id WHERE d.deposit_no = :ref""")
                .param("ref", ref)
                .query((rs, n) -> new SourceDocuments.Header("Deposit", rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3),
                        rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP), "DEPOSITED", null, rs.getString(5), "/cash")).optional());
    }
}
