package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/** Petty cash funds at their imprest: the ledger holds the imprest until vouchers are replenished. */
@Component
class PettyCashSubledger implements SubsidiaryLedger {

    private final JdbcClient jdbc;

    PettyCashSubledger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PETTY_CASH_FUNDS";
    }

    @Override
    public String name() {
        return "Petty cash funds at their imprest";
    }

    @Override
    public String permission() {
        return CollectionService.REPORT;
    }

    @Override
    public List<Balance> balances(java.time.LocalDate asOf) {
        return jdbc.sql("""
                SELECT fund_code, gl_account_code, SUM(imprest_amount) FROM cash.petty_cash_fund
                WHERE status = 'ACTIVE' AND created_at < :next GROUP BY fund_code, gl_account_code""")
                .param("next", asOf.plusDays(1).atStartOfDay())
                .query((rs, n) -> new Balance(rs.getString(1), rs.getString(2), rs.getBigDecimal(3))).list();
    }

    @Override
    public String basis() {
        return "Funds active today and created on or before the date, at their imprest";
    }
}
