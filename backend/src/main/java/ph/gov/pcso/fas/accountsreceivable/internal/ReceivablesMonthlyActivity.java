package ph.gov.pcso.fas.accountsreceivable.internal;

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

/** Receivables raised, remittances applied, write-offs posted, cash advances granted and liquidations posted. */
@Component
class ReceivablesMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    ReceivablesMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Receivables";
    }

    @Override
    public int order() {
        return 100;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Receivables raised", """
                SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM ar.receivable WHERE business_date BETWEEN :from AND :to AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Remittances applied", """
                SELECT COUNT(*), COALESCE(SUM(applied_amount), 0) FROM ar.remittance WHERE status = 'APPLIED' AND applied_at >= :start AND applied_at < :end
                """, "start", start, "end", end));
        out.add(line("Write-offs posted", """
                SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM ar.write_off WHERE status = 'POSTED' AND decided_at >= :start AND decided_at < :end
                """, "start", start, "end", end));
        out.add(line("Cash advances granted", """
                SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM ar.cash_advance WHERE ca_date BETWEEN :from AND :to AND status <> 'CANCELLED'
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Liquidations posted", """
                SELECT COUNT(*), NULL FROM ar.liquidation WHERE status = 'POSTED' AND decided_at >= :start AND decided_at < :end
                """, "start", start, "end", end));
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
