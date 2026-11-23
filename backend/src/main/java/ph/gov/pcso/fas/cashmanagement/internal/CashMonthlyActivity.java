package ph.gov.pcso.fas.cashmanagement.internal;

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

/** Orders of payment, receipts, deposits, fund transfers, petty cash and vouchers paid in cash. */
@Component
class CashMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    CashMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Cash management";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        out.add(line("Orders of payment issued", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM cash.order_of_payment WHERE op_date BETWEEN :from AND :to AND status <> 'CANCELLED'
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Official receipts issued", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM cash.receipt WHERE receipt_date BETWEEN :from AND :to AND status <> 'CANCELLED'
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Official receipts cancelled", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM cash.receipt WHERE receipt_date BETWEEN :from AND :to AND status = 'CANCELLED'
                  AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Deposits", """
                SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM cash.deposit WHERE deposit_date BETWEEN :from AND :to AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Fund transfers posted", """
                SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM cash.fund_transfer WHERE transfer_date BETWEEN :from AND :to AND status = 'POSTED'
                """, "from", from, "to", to));
        out.add(line("Petty cash vouchers", """
                SELECT COUNT(*), COALESCE(SUM(v.amount), 0) FROM cash.petty_cash_voucher v JOIN cash.petty_cash_fund f ON f.id = v.fund_id
                WHERE v.pcv_date BETWEEN :from AND :to AND v.status <> 'CANCELLED' AND (:fund IS NULL OR f.fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Vouchers paid in cash", """
                SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM cash.cash_payment WHERE payment_date BETWEEN :from AND :to AND (:fund IS NULL OR fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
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
