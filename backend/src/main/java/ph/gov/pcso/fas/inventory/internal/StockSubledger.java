package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** The value of stock on hand per category's inventory account, for the reconciliation with the ledger. */
@Component
class StockSubledger implements SubsidiaryLedger {

    private final JdbcClient jdbc;
    private final AccountDetermination rules;
    private final BusinessClock clock;

    StockSubledger(JdbcClient jdbc, AccountDetermination rules, BusinessClock clock) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.clock = clock;
    }

    @Override
    public String code() {
        return "INVENTORY_STOCK";
    }

    @Override
    public String name() {
        return "Inventory: stock on hand at cost";
    }

    @Override
    public String permission() {
        return MasterDataService.READ;
    }

    @Override
    public List<Balance> balances(java.time.LocalDate asOf) {
        var out = new TreeMap<String, BigDecimal>();
        // the running balance after each item's last movement on or before the date
        jdbc.sql("""
                SELECT m.fund_code, c.code, SUM(m.balance_cost)
                FROM inv.stock_movement m
                JOIN (SELECT item_id, warehouse_id, fund_code, MAX(id) AS last_id FROM inv.stock_movement WHERE movement_date <= :d
                      GROUP BY item_id, warehouse_id, fund_code) last ON last.last_id = m.id
                JOIN inv.item i ON i.id = m.item_id JOIN inv.item_category c ON c.id = i.category_id
                GROUP BY m.fund_code, c.code""").param("d", asOf)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3)}).list()
                .forEach(r -> out.merge(r[0] + "|" + rules.account("INVENTORY", "STOCK", (String) r[0], (String) r[1], asOf), (BigDecimal) r[2],
                        BigDecimal::add));
        return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
    }
}
