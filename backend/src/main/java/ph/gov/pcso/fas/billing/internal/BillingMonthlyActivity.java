package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.reporting.MonthlyActivity;

/** Bills issued, customer payments recorded and e-invoices / e-receipts issued. */
@Component
class BillingMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    BillingMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Billing";
    }

    @Override
    public int order() {
        return 90;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Bills issued", """
                SELECT COUNT(*), COALESCE(SUM(total), 0) FROM bill.billing_statement WHERE finalized_at >= :start AND finalized_at < :end
                  AND status NOT IN ('DRAFT', 'CANCELLED') AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Customer payments recorded", """
                SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM bill.payment WHERE payment_date BETWEEN :from AND :to AND status = 'RECORDED'
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("E-invoices and e-receipts issued", """
                SELECT COUNT(*), COALESCE(SUM(total), 0) FROM bill.e_document WHERE issue_date BETWEEN :from AND :to AND status = 'ISSUED'
                """, "from", from, "to", to));
        return out;
    }

    /** COUNT and SUM of one query, as a line. */
    private Line line(String item, String sql, Object... params) {
        var spec = jdbc.sql(sql);
        for (int i = 0; i < params.length; i += 2) {
            spec = spec.param((String) params[i], params[i + 1]);
        }
        return spec.query((rs, n) -> new Line(item, rs.getLong(1), rs.getBigDecimal(2))).single();
    }
}
