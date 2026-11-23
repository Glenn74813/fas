package ph.gov.pcso.fas.accountspayable.internal;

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

/** Disbursement vouchers approved, paid and cancelled, and supplier invoices matched. */
@Component
class PayablesMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    PayablesMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Accounts payable";
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Disbursement vouchers approved", """
                SELECT COUNT(*), COALESCE(SUM(net_amount), 0) FROM ap.disbursement_voucher WHERE approved_at >= :start AND approved_at < :end
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Disbursement vouchers paid", """
                SELECT COUNT(*), COALESCE(SUM(net_amount), 0) FROM ap.disbursement_voucher WHERE status = 'PAID' AND paid_at >= :start AND paid_at < :end
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Disbursement vouchers approved and not yet paid at the end of the period", """
                SELECT COUNT(*), COALESCE(SUM(net_amount), 0) FROM ap.disbursement_voucher WHERE approved_at < :end
                  AND (status = 'APPROVED' OR (status = 'PAID' AND paid_at >= :end)) AND (:fund IS NULL OR fund_code = :fund)
                """, "end", end, "fund", fund));
        out.add(line("Supplier invoices matched", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM ap.supplier_invoice WHERE match_status = 'MATCHED' AND matched_at >= :start
                  AND matched_at < :end AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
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
