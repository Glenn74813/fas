package ph.gov.pcso.fas.fixedassets.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in property, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class PropertyUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    PropertyUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "Property", "Assets still on its books", """
                SELECT COUNT(*), SUM(acquisition_cost) FROM fa.asset WHERE org_unit_id = :u AND status NOT IN ('DISPOSED', 'REJECTED')""", orgUnitId,
                "Transfer them to the successor (property transfer) or dispose of them");
        UnitClosureCheck.add(out, jdbc, "Property", "Leases still running", """
                SELECT COUNT(*), NULL FROM fa.lease WHERE org_unit_id = :u AND status = 'ACTIVE'""", orgUnitId, "Terminate or transfer them");
        return out;
    }
}
