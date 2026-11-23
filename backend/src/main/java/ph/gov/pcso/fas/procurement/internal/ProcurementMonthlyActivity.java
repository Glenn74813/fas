package ph.gov.pcso.fas.procurement.internal;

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

/** Purchase requests and purchase orders approved in the period. */
@Component
class ProcurementMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    ProcurementMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Procurement";
    }

    @Override
    public int order() {
        return 60;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Purchase requests approved", """
                SELECT COUNT(*), NULL FROM procurement.purchase_request WHERE decided_at >= :start AND decided_at < :end
                  AND status IN ('APPROVED', 'COMPLETED') AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Purchase orders approved", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM procurement.purchase_order WHERE decided_at >= :start AND decided_at < :end
                  AND status IN ('APPROVED', 'PARTIALLY_SERVED', 'SERVED') AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Purchase orders awaiting delivery at the end of the period", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM procurement.purchase_order WHERE decided_at < :end
                  AND status IN ('APPROVED', 'PARTIALLY_SERVED') AND (:fund IS NULL OR fund_code = :fund)
                """, "end", end, "fund", fund));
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
