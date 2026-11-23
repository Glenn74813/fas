package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The property register for the reconciliation with the ledger: the cost of what is held and not yet expensed, its
 * accumulated depreciation and impairment, per class account. Disposed, rejected and pending property is left out.
 */
@Component
class PropertySubledger implements SubsidiaryLedger {

    private final JdbcClient jdbc;
    private final AccountDetermination rules;
    private final BusinessClock clock;

    PropertySubledger(JdbcClient jdbc, AccountDetermination rules, BusinessClock clock) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.clock = clock;
    }

    @Override
    public String code() {
        return "PROPERTY_REGISTER";
    }

    @Override
    public String name() {
        return "Property register: cost, depreciation and impairment of property held";
    }

    @Override
    public String permission() {
        return Fa.READ;
    }

    @Override
    public List<Balance> balances() {
        var out = new TreeMap<String, BigDecimal>();
        var today = clock.today();
        jdbc.sql("""
                SELECT a.fund_code, c.code, SUM(a.acquisition_cost), SUM(a.accumulated_depreciation), SUM(a.accumulated_impairment)
                FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id
                WHERE a.status NOT IN ('DISPOSED', 'REJECTED', 'PENDING', 'LIFE_ENDED') AND a.expensed = 0
                GROUP BY a.fund_code, c.code""").query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                        rs.getBigDecimal(5)}).list().forEach(r -> {
                    var fund = (String) r[0];
                    var cls = (String) r[1];
                    out.merge(fund + "|" + rules.account(Fa.EVENT, "ASSET", fund, cls, today), (BigDecimal) r[2], BigDecimal::add);
                    if (((BigDecimal) r[3]).signum() != 0) {
                        out.merge(fund + "|" + rules.account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", fund, cls, today), ((BigDecimal) r[3]).negate(), BigDecimal::add);
                    }
                    if (((BigDecimal) r[4]).signum() != 0) {
                        out.merge(fund + "|" + rules.account(Fa.EVENT, "ACCUMULATED_IMPAIRMENT", fund, cls, today), ((BigDecimal) r[4]).negate(), BigDecimal::add);
                    }
                });
        return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
    }
}
