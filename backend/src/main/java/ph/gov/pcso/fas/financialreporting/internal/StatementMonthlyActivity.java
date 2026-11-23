package ph.gov.pcso.fas.financialreporting.internal;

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

/** Statement layouts approved in the period, and the layouts in force at its end. */
@Component
class StatementMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    StatementMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Financial statements";
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Statement layouts approved", """
                SELECT COUNT(*), NULL FROM rpt.statement_version v WHERE v.status = 'APPROVED' AND v.decided_at >= :start AND v.decided_at < :end
                """, "start", start, "end", end));
        out.add(line("Statements with a layout in force", """
                SELECT COUNT(DISTINCT v.statement_id), NULL FROM rpt.statement_version v WHERE v.status = 'APPROVED' AND v.effective_from <= :to
                """, "to", to));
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
