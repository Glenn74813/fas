package ph.gov.pcso.fas.procurement.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in procurement, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class ProcurementUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    ProcurementUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "Procurement", "Purchase requests still open", """
                SELECT COUNT(*), NULL FROM procurement.purchase_request WHERE org_unit_id = :u AND status IN ('DRAFT', 'PENDING', 'APPROVED')""",
                orgUnitId, "Complete, reject or cancel them");
        UnitClosureCheck.add(out, jdbc, "Procurement", "Purchase orders not yet served or cancelled", """
                SELECT COUNT(*), SUM(total_amount) FROM procurement.purchase_order WHERE org_unit_id = :u
                AND status IN ('DRAFT', 'PENDING', 'APPROVED', 'PARTIALLY_SERVED', 'CANCEL_PENDING')""", orgUnitId,
                "Have them served or cancelled");
        return out;
    }
}
