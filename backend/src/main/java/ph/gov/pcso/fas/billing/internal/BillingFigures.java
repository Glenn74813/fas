package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure.Value;

/** Billing figures for the role dashboards (MP-21-01). */
@Configuration(proxyBeanMethods = false)
class BillingFigures {

    @Bean
    DashboardFigure billsUnpaid(JdbcClient jdbc) {
        return DashboardFigure.of("BILL_UNPAID", "Receivables and billing", "Bills not yet paid", Bill.READ, "/billing", 20, d -> {
            var r = jdbc.sql("SELECT COUNT(*), COALESCE(SUM(total - paid), 0) FROM bill.billing_statement WHERE status IN ('FINALIZED', 'SENT', 'PARTIALLY_PAID')")
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).single();
            return Value.amount(((BigDecimal) r[1]).setScale(2, java.math.RoundingMode.HALF_UP), Value.countOf((Long) r[0], "bill", "bills"));
        });
    }

    @Bean
    DashboardFigure billsOverdue(JdbcClient jdbc) {
        return DashboardFigure.of("BILL_OVERDUE", "Receivables and billing", "Bills past due", Bill.READ, "/billing", 30,
                d -> Value.count(jdbc.sql("SELECT COUNT(*) FROM bill.billing_statement WHERE status IN ('FINALIZED', 'SENT', 'PARTIALLY_PAID') AND due_date < :d")
                        .param("d", d).query(Long.class).single(), true));
    }
}
