package ph.gov.pcso.fas.inventory.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;

/** Inventory consistency checks for recovery (MP 19-04). */
@Configuration(proxyBeanMethods = false)
class InventoryChecks {

    @Bean
    IntegrityCheck stockBalancesMatchTheStockCards(JdbcClient jdbc) {
        return IntegrityCheck.of("INV_BALANCE", "Inventory", "Each stock balance equals the running balance of its stock card",
                "Run Inventory › Analysis › Reconciliation for the details, and report to the system administrator.", () -> jdbc.sql("""
                        SELECT CONCAT(i.item_code, ' in ', w.code, ' (', b.fund_code, ')')
                        FROM inv.stock_balance b JOIN inv.item i ON i.id = b.item_id JOIN inv.warehouse w ON w.id = b.warehouse_id
                        OUTER APPLY (SELECT TOP 1 m.balance_qty, m.balance_cost FROM inv.stock_movement m
                            WHERE m.item_id = b.item_id AND m.warehouse_id = b.warehouse_id AND m.fund_code = b.fund_code
                              AND m.movement_date <= CAST(SYSUTCDATETIME() AS DATE) ORDER BY m.id DESC) last
                        WHERE COALESCE(last.balance_qty, 0) <> b.quantity OR COALESCE(last.balance_cost, 0) <> b.total_cost""")
                        .query(String.class).list());
    }
}
