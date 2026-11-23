package ph.gov.pcso.fas.cashmanagement.internal;

import java.time.LocalDate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.notifications.AlertSource;

/** Due dates of collecting officers (PD 1445 s.69; GAM Vol. I ch. 5), as alerts users subscribe to. */
@Configuration
class CashAlerts {

    /** Collections are deposited intact by the next banking day: receipts of earlier days not yet on a deposit. */
    @Bean
    AlertSource undepositedCollectionsAlert(JdbcClient jdbc) {
        return AlertSource.of("CASH_UNDEPOSITED", "Collections not deposited by the next banking day",
                "official receipts issued before today that are not yet on a deposit (PD 1445 s.69)", "cash:deposit:create", null,
                (LocalDate today, Integer days) -> jdbc.sql("""
                        SELECT r.receipt_date, r.fund_code, COUNT(*), SUM(r.total_amount) FROM cash.receipt r
                        WHERE r.status = 'ISSUED' AND r.deposit_id IS NULL AND r.receipt_date < :today
                        GROUP BY r.receipt_date, r.fund_code ORDER BY r.receipt_date""").param("today", today)
                        .query((rs, n) -> new AlertSource.Item(rs.getInt(3) + " receipt(s) of " + DocumentFormat.date(rs.getDate(1).toLocalDate()) + " ("
                                + rs.getString(2) + ", " + DocumentFormat.amount(rs.getBigDecimal(4)) + ") not yet deposited", "/cash")).list());
    }

    /** Investments maturing soon, so the proceeds are followed up and recorded. */
    @Bean
    AlertSource investmentsMaturingAlert(JdbcClient jdbc) {
        return AlertSource.of("CASH_INVESTMENT_MATURING", "Investments maturing", "time deposits, treasury bills and bonds maturing within the chosen number of days",
                "cash:report:read", 15, (LocalDate today, Integer days) -> jdbc.sql("""
                        SELECT reference, issuer, matures_on, cost FROM cash.investment WHERE status = 'ACTIVE' AND matures_on <= :until ORDER BY matures_on""")
                        .param("until", today.plusDays(days == null ? 15 : days)).query((rs, n) -> new AlertSource.Item("Investment " + rs.getString(1) + " ("
                                + rs.getString(2) + ", " + DocumentFormat.amount(rs.getBigDecimal(4)) + ") matures on " + DocumentFormat.date(rs.getDate(3).toLocalDate()),
                                "/cash")).list());
    }
}
