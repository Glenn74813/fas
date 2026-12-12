package ph.gov.pcso.fas.inventory.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in inventory, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class InventoryUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    InventoryUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "Inventory", "Active warehouses", """
                SELECT COUNT(*), NULL FROM inv.warehouse WHERE org_unit_id = :u AND active = 1""", orgUnitId,
                "Transfer the stock and deactivate them, or move them to the successor");
        UnitClosureCheck.add(out, jdbc, "Inventory", "Requisitions not yet issued or closed", """
                SELECT COUNT(*), NULL FROM inv.ris WHERE org_unit_id = :u AND status IN ('DRAFT', 'PENDING', 'APPROVED')""", orgUnitId,
                "Issue, reject or cancel them");
        return out;
    }
}
