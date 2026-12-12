package ph.gov.pcso.fas.accounting.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in the general ledger, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class AccountingUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    AccountingUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "General ledger", "Accounts with a balance", """
                SELECT COUNT(*), SUM(ABS(x.bal)) FROM (SELECT SUM(debit_total - credit_total) AS bal FROM acct.gl_balance WHERE org_unit_id = :u
                GROUP BY account_id, fund_code HAVING SUM(debit_total - credit_total) <> 0) x""", orgUnitId,
                "Name the successor and prepare the balance-transfer journal; once it is approved and posted the balances are nil");
        UnitClosureCheck.add(out, jdbc, "General ledger", "Journals not yet posted", """
                SELECT COUNT(DISTINCT j.id), NULL FROM acct.journal j JOIN acct.journal_line l ON l.journal_id = j.id
                WHERE l.org_unit_id = :u AND j.status IN ('DRAFT', 'PENDING_APPROVAL')""", orgUnitId,
                "Have them approved and posted, or cancelled");
        return out;
    }
}
