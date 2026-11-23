package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardTrend;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure.Value;

/** Payables figures for the role dashboards (MP-21-01). */
@Configuration(proxyBeanMethods = false)
class PayablesFigures {

    @Bean
    DashboardFigure vouchersAwaitingApproval(JdbcClient jdbc) {
        return DashboardFigure.of("AP_PENDING", "Payables", "Vouchers waiting for approval", VoucherService.READ, "/payables", 10,
                d -> Value.count(jdbc.sql("SELECT COUNT(*) FROM ap.disbursement_voucher WHERE status = 'PENDING_APPROVAL'").query(Long.class).single(), true));
    }

    @Bean
    DashboardFigure vouchersUnpaid(JdbcClient jdbc) {
        return DashboardFigure.of("AP_UNPAID", "Payables", "Approved vouchers not yet paid", VoucherService.READ, "/payables", 20, d -> {
            var r = jdbc.sql("SELECT COUNT(*), COALESCE(SUM(net_amount), 0) FROM ap.disbursement_voucher WHERE status = 'APPROVED'")
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).single();
            return Value.amount(((BigDecimal) r[1]).setScale(2, java.math.RoundingMode.HALF_UP), Value.countOf((Long) r[0], "voucher", "vouchers"));
        });
    }

    @Bean
    DashboardTrend vouchersPaidByMonth(JdbcClient jdbc) {
        return DashboardTrend.of("AP_PAID_TREND", "Payables", "Vouchers paid", VoucherService.READ, "/payables", DashboardFigure.Kind.AMOUNT, 30,
                (f, t) -> DashboardTrend.byMonth(jdbc.sql("SELECT YEAR(paid_at), MONTH(paid_at), SUM(net_amount) FROM ap.disbursement_voucher"
                        + " WHERE status = 'PAID' AND paid_at >= :f AND paid_at < :t GROUP BY YEAR(paid_at), MONTH(paid_at)")
                        .param("f", f).param("t", t.plusDays(1)).query((rs, n) -> new Object[] {rs.getInt(1), rs.getInt(2), rs.getBigDecimal(3)}).list()));
    }
}
