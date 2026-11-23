package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure.Value;

/** Receivables figures for the role dashboards (MP-21-01). */
@Configuration(proxyBeanMethods = false)
class ReceivablesFigures {

    @Bean
    DashboardFigure receivablesOpen(JdbcClient jdbc) {
        return DashboardFigure.of("AR_OPEN", "Receivables and billing", "Agents' receivables open", AgentService.READ, "/receivables", 10, d -> {
            var r = jdbc.sql("SELECT COUNT(*), COALESCE(SUM(open_amount), 0) FROM ar.receivable WHERE status = 'OPEN'")
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).single();
            return Value.amount(((BigDecimal) r[1]).setScale(2, java.math.RoundingMode.HALF_UP), Value.countOf((Long) r[0], "receivable", "receivables"));
        });
    }
}
