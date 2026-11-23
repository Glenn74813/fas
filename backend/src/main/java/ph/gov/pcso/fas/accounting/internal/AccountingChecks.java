package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;
import ph.gov.pcso.fas.shared.integrity.Retained;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;

/** Accounting consistency checks for recovery (MP 19-04). */
@Configuration(proxyBeanMethods = false)
class AccountingChecks {

    @Bean
    IntegrityCheck postedJournalsBalance(JdbcClient jdbc) {
        return check("ACCT_BALANCED", "Every posted journal balances, and its lines add up to its totals",
                "Report to the system administrator: a posted journal is never edited; the cause must be found and the journal reversed and re-entered.",
                () -> jdbc.sql("""
                        SELECT j.journal_no FROM acct.journal j JOIN acct.journal_line l ON l.journal_id = j.id
                        WHERE j.status IN ('POSTED', 'REVERSED')
                        GROUP BY j.id, j.journal_no, j.total_debit, j.total_credit
                        HAVING SUM(l.debit) <> SUM(l.credit) OR SUM(l.debit) <> j.total_debit OR SUM(l.credit) <> j.total_credit""")
                        .query(String.class).list());
    }

    @Bean
    IntegrityCheck ledgerBalancesMatchEntries(JdbcClient jdbc) {
        return check("ACCT_GL_BALANCE", "The ledger balances equal the posted entries, per account, fund, office and period",
                "Report to the system administrator; the balances are rebuilt from the entries, which are the record.",
                () -> jdbc.sql("""
                        WITH e AS (
                            SELECT l.account_id, l.fund_code, l.org_unit_id, j.period_id, SUM(l.debit) AS d, SUM(l.credit) AS c
                            FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                            WHERE j.status IN ('POSTED', 'REVERSED') GROUP BY l.account_id, l.fund_code, l.org_unit_id, j.period_id)
                        SELECT CONCAT('account #', COALESCE(e.account_id, b.account_id), ' ', COALESCE(e.fund_code, b.fund_code), ' period #',
                            COALESCE(e.period_id, b.period_id))
                        FROM e FULL JOIN acct.gl_balance b ON b.account_id = e.account_id AND b.fund_code = e.fund_code AND b.org_unit_id = e.org_unit_id
                            AND b.period_id = e.period_id
                        WHERE COALESCE(e.d, 0) <> COALESCE(b.debit_total, 0) OR COALESCE(e.c, 0) <> COALESCE(b.credit_total, 0)""")
                        .query(String.class).list());
    }

    private static IntegrityCheck check(String code, String description, String remedy, java.util.function.Supplier<List<String>> found) {
        return IntegrityCheck.of(code, "Accounting", description, remedy, found);
    }

    @Bean
    RetainedRecords journalRecords(JdbcClient jdbc) {
        return Retained.of("JOURNALS", "Journal entries (posted and reversed)", () -> jdbc.sql(
                "SELECT YEAR(posting_date), COUNT(*) FROM acct.journal WHERE status IN ('POSTED', 'REVERSED') GROUP BY YEAR(posting_date) ORDER BY 1")
                .query((rs, n) -> new RetainedRecords.YearCount(rs.getInt(1), rs.getLong(2))).list());
    }
}
