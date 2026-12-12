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
    public String basis() {
        return "Property acquired on or before the date and not disposed of by then; depreciation of runs to month ends after it and impairments "
                + "approved after it are taken off";
    }

    @Override
    public List<Balance> balances(java.time.LocalDate asOf) {
        var out = new TreeMap<String, BigDecimal>();
        var today = asOf;
        jdbc.sql("""
                SELECT a.fund_code, c.code, SUM(a.acquisition_cost),
                    SUM(a.accumulated_depreciation - COALESCE(dep.later, 0)), SUM(a.accumulated_impairment - COALESCE(imp.later, 0))
                FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id
                OUTER APPLY (SELECT SUM(dl.amount) AS later FROM fa.depreciation_line dl JOIN fa.depreciation_run r ON r.id = dl.run_id
                             WHERE dl.asset_id = a.id AND r.status = 'POSTED' AND r.period_end > :d) dep
                OUTER APPLY (SELECT SUM(i.carrying_amount - i.recoverable_amount) AS later FROM fa.impairment i
                             WHERE i.asset_id = a.id AND i.status = 'APPROVED' AND i.impairment_date > :d) imp
                WHERE a.expensed = 0 AND a.held_for_sale = 0 AND a.acquisition_date <= :d
                  AND (a.status NOT IN ('DISPOSED', 'REJECTED', 'PENDING', 'LIFE_ENDED')
                       OR a.status = 'DISPOSED' AND NOT EXISTS (SELECT 1 FROM fa.disposal_line dl JOIN fa.disposal d ON d.id = dl.disposal_id
                                                               WHERE dl.asset_id = a.id AND d.status = 'APPROVED' AND d.disposal_date <= :d))
                GROUP BY a.fund_code, c.code""").param("d", asOf).query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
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
        // held for sale (PFRS 5, increment 67): the carrying amount at classification in the held-for-sale account, the
        // write-downs since in its accumulated impairment
        jdbc.sql("""
                SELECT a.fund_code, SUM(m.carrying_amount), SUM(m.carrying_amount - (a.acquisition_cost - a.accumulated_depreciation - a.accumulated_impairment))
                FROM fa.asset a CROSS APPLY (SELECT TOP 1 x.carrying_amount FROM fa.asset_measure x
                                             WHERE x.asset_id = a.id AND x.kind = 'HFS_CLASSIFY' AND x.status = 'APPROVED' ORDER BY x.id DESC) m
                WHERE a.held_for_sale = 1 AND a.status <> 'DISPOSED' AND a.acquisition_date <= :d GROUP BY a.fund_code""").param("d", asOf)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3)}).list().forEach(r -> {
                    out.merge(r[0] + "|" + rules.account(AssetMeasures.HFS, "ASSET", (String) r[0], null, today), (BigDecimal) r[1], BigDecimal::add);
                    if (((BigDecimal) r[2]).signum() != 0) {
                        out.merge(r[0] + "|" + rules.account(AssetMeasures.HFS, "ACCUMULATED_IMPAIRMENT", (String) r[0], null, today), ((BigDecimal) r[2]).negate(),
                                BigDecimal::add);
                    }
                });
        return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
    }
}
