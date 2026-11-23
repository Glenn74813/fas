package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure.Value;

/** Inventory figures for the role dashboards (MP-21-01). */
@Configuration(proxyBeanMethods = false)
class InventoryFigures {

    @Bean
    DashboardFigure stockAtReorderPoint(ItemRepository items, MasterDataService master) {
        return DashboardFigure.of("INV_REORDER", "Supply and property", "Items at their reorder point", MasterDataService.READ, "/inventory", 10,
                d -> Value.count(items.findAllByOrderByItemCodeAsc().stream().filter(Item::isActive).filter(Item::isStocked).map(master::view)
                        .filter(v -> !"OK".equals(v.stockLevel())).count(), true));
    }

    @Bean
    DashboardFigure stockValue(JdbcClient jdbc) {
        return DashboardFigure.of("INV_VALUE", "Supply and property", "Value of stock on hand", MasterDataService.READ, "/inventory?tab=analysis", 20,
                d -> Value.amount(jdbc.sql("SELECT COALESCE(SUM(total_cost), 0) FROM inv.stock_balance").query(BigDecimal.class).single()
                        .setScale(2, java.math.RoundingMode.HALF_UP), null));
    }
}
