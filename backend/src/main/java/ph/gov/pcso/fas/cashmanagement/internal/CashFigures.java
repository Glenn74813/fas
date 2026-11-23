package ph.gov.pcso.fas.cashmanagement.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardTrend;

/** Treasury series for the home page charts (MP-21-01). */
@Configuration(proxyBeanMethods = false)
class CashFigures {

    @Bean
    DashboardTrend collectionsByMonth(JdbcClient jdbc) {
        return DashboardTrend.of("CASH_COLLECTED_TREND", "Treasury", "Collections", CollectionService.REPORT, "/cash", DashboardFigure.Kind.AMOUNT, 20,
                (f, t) -> DashboardTrend.byMonth(jdbc.sql("SELECT YEAR(receipt_date), MONTH(receipt_date), SUM(total_amount) FROM cash.receipt"
                        + " WHERE status = 'ISSUED' AND receipt_date BETWEEN :f AND :t GROUP BY YEAR(receipt_date), MONTH(receipt_date)")
                        .param("f", f).param("t", t).query((rs, n) -> new Object[] {rs.getInt(1), rs.getInt(2), rs.getBigDecimal(3)}).list()));
    }
}
