package ph.gov.pcso.fas.inventory.internal;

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

/** Deliveries accepted, requisitions issued, stock documents approved and physical counts approved. */
@Component
class InventoryMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    InventoryMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Inventory";
    }

    @Override
    public int order() {
        return 70;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Deliveries accepted (IAR)", """
                SELECT COUNT(*), NULL FROM inv.iar WHERE status = 'ACCEPTED' AND decided_at >= :start AND decided_at < :end AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        out.add(line("Requisitions issued (RIS)", """
                SELECT COUNT(*), NULL FROM inv.ris WHERE status = 'ISSUED' AND issued_at >= :start AND issued_at < :end AND (:fund IS NULL OR fund_code = :fund)
                """, "start", start, "end", end, "fund", fund));
        for (var type : jdbc.sql("SELECT DISTINCT doc_type FROM inv.stock_document ORDER BY doc_type").query(String.class).list()) {
            out.add(line("Stock documents approved · " + type.toLowerCase().replace('_', ' '), """
                    SELECT COUNT(*), NULL FROM inv.stock_document WHERE doc_type = :t AND status = 'APPROVED' AND decided_at >= :start AND decided_at < :end
                      AND (:fund IS NULL OR fund_code = :fund)
                    """, "t", type, "start", start, "end", end, "fund", fund));
        }
        out.add(line("Physical counts approved", """
                SELECT COUNT(*), NULL FROM inv.physical_count WHERE status = 'APPROVED' AND decided_at >= :start AND decided_at < :end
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
