package ph.gov.pcso.fas.fixedassets.internal;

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

/** Property registered, PAR/ICS issued, transfers and disposals approved, depreciation posted, counts approved. */
@Component
class PropertyMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    PropertyMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Property";
    }

    @Override
    public int order() {
        return 80;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Property registered", """
                SELECT COUNT(*), COALESCE(SUM(acquisition_cost), 0) FROM fa.asset WHERE created_at >= :start AND created_at < :end
                  AND status NOT IN ('PENDING', 'REJECTED') AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("PAR / ICS issued", """
                SELECT COUNT(*), NULL FROM fa.accountability WHERE issued_at >= :start AND issued_at < :end AND status NOT IN ('DRAFT', 'CANCELLED')
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Transfers and returns approved", """
                SELECT COUNT(*), NULL FROM fa.property_transfer WHERE status = 'APPROVED' AND decided_at >= :start AND decided_at < :end
                """, "start", start, "end", end));
        out.add(line("Disposals approved", """
                SELECT COUNT(*), NULL FROM fa.disposal WHERE status = 'APPROVED' AND decided_at >= :start AND decided_at < :end AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Depreciation posted", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM fa.depreciation_run WHERE status = 'POSTED' AND period_end BETWEEN :from AND :to
                """, "from", from, "to", to));
        out.add(line("Physical counts of property approved", """
                SELECT COUNT(*), NULL FROM fa.physical_count WHERE status = 'APPROVED' AND decided_at >= :start AND decided_at < :end
                  AND (:fund IS NULL OR fund_code = :fund)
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
