package ph.gov.pcso.fas.inventory.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.notifications.AlertSource;

/** Inventory conditions users can be alerted about on a schedule (TOR 22.2.4, 23.17). */
@Configuration(proxyBeanMethods = false)
class InventoryAlerts {

    @Bean
    AlertSource inventoryReorderAlert(ItemRepository items, MasterDataService master) {
        return new AlertSource() {
            public String code() {
                return "INV_REORDER";
            }

            public String name() {
                return "Stock at its reorder point";
            }

            public String description() {
                return "active items whose stock on hand is at or below their reorder or critical level";
            }

            public String permission() {
                return MasterDataService.READ;
            }

            public Integer defaultDays() {
                return null;
            }

            public List<Item> items(LocalDate today, Integer withinDays) {
                return items.findAllByOrderByItemCodeAsc().stream().filter(i -> i.isActive()).map(master::view)
                        .filter(v -> !"OK".equals(v.stockLevel()))
                        .map(v -> new Item(v.itemCode() + " " + v.name() + ": " + DocumentFormat.quantity(v.onHand()) + " " + v.unit() + " on hand"
                                + ("CRITICAL".equals(v.stockLevel()) ? " (critical level)" : " (reorder point " + DocumentFormat.quantity(v.reorderPoint()) + ")"),
                                "/inventory")).toList();
            }
        };
    }

    @Bean
    AlertSource inventoryExpiryAlert(JdbcClient jdbc) {
        return new AlertSource() {
            public String code() {
                return "INV_EXPIRY";
            }

            public String name() {
                return "Stock lots expiring";
            }

            public String description() {
                return "stock lots still on hand that expire within the chosen number of days, or have expired";
            }

            public String permission() {
                return MasterDataService.READ;
            }

            public Integer defaultDays() {
                return 90;
            }

            public List<Item> items(LocalDate today, Integer withinDays) {
                return jdbc.sql("""
                        SELECT i.item_code, i.name, w.code, l.batch_no, l.expiry_date, l.qty_remaining, i.unit
                        FROM inv.stock_lot l JOIN inv.item i ON i.id = l.item_id JOIN inv.warehouse w ON w.id = l.warehouse_id
                        WHERE l.qty_remaining > 0 AND l.expiry_date IS NOT NULL AND l.expiry_date <= :until
                        ORDER BY l.expiry_date, i.item_code""").param("until", today.plusDays(withinDays == null ? 90 : withinDays))
                        .query((rs, n) -> {
                            var expiry = rs.getObject(5, LocalDate.class);
                            return new Item(rs.getString(1) + " " + rs.getString(2) + " in " + rs.getString(3)
                                    + (rs.getString(4) == null ? "" : ", batch " + rs.getString(4)) + ": "
                                    + DocumentFormat.quantity(rs.getBigDecimal(6)) + " " + rs.getString(7)
                                    + (expiry.isBefore(today) ? " expired on " : " expire on ") + expiry, "/inventory?tab=analysis");
                        }).list();
            }
        };
    }
}
