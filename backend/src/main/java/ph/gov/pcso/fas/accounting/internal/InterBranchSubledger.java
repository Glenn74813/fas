package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/**
 * Inter-branch accounts (TOR 1.5, 1.6): the head office's "due from branches" against what the branches' books owe the
 * head office ("due to head office"), and the other way round, per fund as of the date. A difference is an entry made
 * on one side only or still in transit (see Inter-branch, reciprocal reconciliation, for the entries).
 */
@Component
class InterBranchSubledger implements SubsidiaryLedger {

    private final JdbcClient jdbc;
    private final InterBranchService interBranch;

    InterBranchSubledger(JdbcClient jdbc, InterBranchService interBranch) {
        this.jdbc = jdbc;
        this.interBranch = interBranch;
    }

    @Override
    public String code() {
        return "INTER_BRANCH";
    }

    @Override
    public String name() {
        return "Inter-branch accounts: due from branches against due to head office";
    }

    @Override
    public String permission() {
        return LedgerReports.READ;
    }

    @Override
    public String basis() {
        return "Per record: the reciprocal account's balance on the other side's books, as of the date";
    }

    @Override
    public List<Balance> balances(LocalDate asOf) {
        var s = interBranch.reciprocalAccounts(asOf);
        if (s.isEmpty()) {
            return List.of();
        }
        var from = s.get().dueFromBranches();
        var to = s.get().dueToHeadOffice();
        var byFund = new TreeMap<String, BigDecimal[]>(); // fund -> [due from (debit+), due to (debit+)]
        jdbc.sql("""
                SELECT l.fund_code, a.code, SUM(l.debit - l.credit)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d AND a.code IN (:accounts)
                GROUP BY l.fund_code, a.code""").param("d", asOf).param("accounts", List.of(from, to)).query(rs -> {
                    var v = byFund.computeIfAbsent(rs.getString(1), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                    v[from.equals(rs.getString(2)) ? 0 : 1] = rs.getBigDecimal(3);
                });
        var out = new ArrayList<Balance>();
        byFund.forEach((fund, v) -> {
            // the branches owe (credit on due to head office) what the head office says is due from them (debit)
            out.add(new Balance(fund, from, v[1].negate()));
            out.add(new Balance(fund, to, v[0].negate()));
        });
        return out;
    }
}
