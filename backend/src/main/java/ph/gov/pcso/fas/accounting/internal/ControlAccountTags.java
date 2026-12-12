package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/**
 * The subsidiary ledgers kept on control accounts: what is posted with a subledger reference (supplier, agent,
 * employee). A difference from the account's balance is a posting to the control account that names no subledger.
 */
@Component
class ControlAccountTags implements SubsidiaryLedger {

    private final JdbcClient jdbc;

    ControlAccountTags(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "CONTROL_ACCOUNT_SUBLEDGERS";
    }

    @Override
    public String name() {
        return "Control accounts: postings with a subledger reference";
    }

    @Override
    public String permission() {
        return LedgerReports.READ;
    }

    @Override
    public List<Balance> balances(java.time.LocalDate asOf) {
        return jdbc.sql("""
                SELECT l.fund_code, a.code, SUM(CASE WHEN l.subledger_ref IS NOT NULL THEN l.debit - l.credit ELSE 0 END)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d
                  AND EXISTS (SELECT 1 FROM acct.account_version v WHERE v.account_id = a.id AND v.control_account = 1 AND v.valid_to IS NULL)
                GROUP BY l.fund_code, a.code ORDER BY a.code, l.fund_code""").param("d", asOf)
                .query((rs, n) -> new Balance(rs.getString(1), rs.getString(2), rs.getBigDecimal(3) == null ? BigDecimal.ZERO : rs.getBigDecimal(3))).list();
    }
}
