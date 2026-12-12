package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/**
 * Lease liabilities (PFRS 16) per the lease register, against the LEASE / LEASE_LIABILITY account (TOR 1.5): each
 * approved measurement that commenced on or before the date, at the liability after its last month posted by then.
 */
@Component
class LeaseLiabilitySubledger implements SubsidiaryLedger {

    private final JdbcClient jdbc;
    private final AccountDetermination rules;

    LeaseLiabilitySubledger(JdbcClient jdbc, AccountDetermination rules) {
        this.jdbc = jdbc;
        this.rules = rules;
    }

    @Override
    public String code() {
        return "LEASE_LIABILITIES";
    }

    @Override
    public String name() {
        return "Lease liabilities: leases recognised, after the months posted";
    }

    @Override
    public String permission() {
        return Fa.READ;
    }

    @Override
    public String basis() {
        return "Leases that commenced on or before the date, at the liability after the last month posted on or before it";
    }

    @Override
    public List<Balance> balances(LocalDate asOf) {
        var out = new TreeMap<String, BigDecimal>();
        jdbc.sql("""
                SELECT l.fund_code, SUM(COALESCE(p.liability_after, m.liability))
                FROM fa.lease_measurement m JOIN fa.lease l ON l.id = m.lease_id
                OUTER APPLY (SELECT TOP 1 x.liability_after FROM fa.lease_posting x WHERE x.measurement_id = m.id AND x.month_end <= :d
                             ORDER BY x.month_end DESC) p
                WHERE m.status = 'APPROVED' AND m.commencement <= :d
                GROUP BY l.fund_code""").param("d", asOf).query((rs, n) -> new Object[] {rs.getString(1), rs.getBigDecimal(2)}).list()
                .forEach(r -> out.merge(r[0] + "|" + rules.account(LeaseAccounting.EVENT, "LEASE_LIABILITY", (String) r[0], null, asOf),
                        ((BigDecimal) r[1]).negate(), BigDecimal::add));
        return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
    }
}
