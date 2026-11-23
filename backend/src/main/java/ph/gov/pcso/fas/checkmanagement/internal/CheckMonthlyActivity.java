package ph.gov.pcso.fas.checkmanagement.internal;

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

/** Checks prepared, released, cancelled and tagged stale, and those awaiting signature at the end of the period. */
@Component
class CheckMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    CheckMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Checks";
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        var where = " AND (:fund IS NULL OR c.bank_account_id IN (SELECT b.id FROM cash.bank_account b WHERE b.fund_code = :fund))";
        out.add(line("Checks prepared", "SELECT COUNT(*), COALESCE(SUM(c.amount), 0) FROM chk.[check] c WHERE c.check_date BETWEEN :from AND :to"
                + " AND c.status <> 'CANCELLED'" + where, "from", from, "to", to, "fund", fund));
        out.add(line("Checks released", "SELECT COUNT(*), COALESCE(SUM(c.amount), 0) FROM chk.[check] c WHERE c.released_at >= :start AND c.released_at < :end"
                + where, "start", start, "end", end, "fund", fund));
        out.add(line("Checks cancelled", "SELECT COUNT(*), COALESCE(SUM(c.amount), 0) FROM chk.[check] c WHERE c.check_date BETWEEN :from AND :to"
                + " AND c.status = 'CANCELLED'" + where, "from", from, "to", to, "fund", fund));
        out.add(line("Checks tagged stale", "SELECT COUNT(*), COALESCE(SUM(c.amount), 0) FROM chk.[check] c WHERE c.status = 'STALE'"
                + " AND EXISTS (SELECT 1 FROM chk.check_status_history h WHERE h.check_id = c.id AND h.to_status = 'STALE' AND h.changed_at >= :start"
                + " AND h.changed_at < :end)" + where, "start", start, "end", end, "fund", fund));
        out.add(line("Checks awaiting signature at the end of the period", "SELECT COUNT(*), COALESCE(SUM(c.amount), 0) FROM chk.[check] c"
                + " WHERE c.status IN ('PREPARED', 'PARTLY_SIGNED') AND c.prepared_at < :end" + where, "end", end, "fund", fund));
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
