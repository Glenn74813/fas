package ph.gov.pcso.fas.accounting.internal;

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

/** Journal entries posted in the period by type, those awaiting approval at its end, and the periods closed. */
@Component
class AccountingMonthlyActivity implements MonthlyActivity {

    private final JdbcClient jdbc;

    AccountingMonthlyActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Journal entries and ledgers";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Line> activity(LocalDate from, LocalDate to, String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        var start = MonthlyActivity.utc(from);
        var end = MonthlyActivity.utc(to.plusDays(1));
        var out = new ArrayList<Line>();
        for (var type : List.of("MANUAL", "IMPORTED", "SYSTEM", "REVERSAL")) {
            out.add(line("Journals posted · " + type.toLowerCase(), """
                    SELECT COUNT(*), COALESCE(SUM(j.total_debit), 0) FROM acct.journal j
                    WHERE j.status IN ('POSTED', 'REVERSED') AND j.journal_type = :t AND j.posting_date BETWEEN :from AND :to
                      AND (:fund IS NULL OR EXISTS (SELECT 1 FROM acct.journal_line l WHERE l.journal_id = j.id AND l.fund_code = :fund))
                    """, "t", type, "from", from, "to", to, "fund", fund));
        }
        out.add(line("Journals awaiting approval at the end of the period", """
                SELECT COUNT(*), COALESCE(SUM(j.total_debit), 0) FROM acct.journal j
                WHERE j.status = 'PENDING_APPROVAL' AND j.prepared_at < :end
                  AND (:fund IS NULL OR EXISTS (SELECT 1 FROM acct.journal_line l WHERE l.journal_id = j.id AND l.fund_code = :fund))
                """, "end", end, "fund", fund));
        out.add(line("Ledger accounts with postings", """
                SELECT COUNT(DISTINCT l.account_id), NULL FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to AND (:fund IS NULL OR l.fund_code = :fund)
                """, "from", from, "to", to, "fund", fund));
        out.add(line("Accounting periods of the period hard-closed", """
                SELECT COUNT(*), NULL FROM acct.accounting_period p WHERE p.end_date BETWEEN :from AND :to AND p.status = 'HARD_CLOSED'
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
