package ph.gov.pcso.fas.billing.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in billing, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class BillingUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    BillingUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "Billing", "Bills not yet paid or cancelled", """
                SELECT COUNT(*), NULL FROM bill.billing_statement WHERE org_unit_id = :u
                AND status IN ('DRAFT', 'FINALIZED', 'SENT', 'PARTIALLY_PAID', 'CANCEL_PENDING')""", orgUnitId,
                "Collect or cancel them");
        UnitClosureCheck.add(out, jdbc, "Billing", "Recurring bills still running", """
                SELECT COUNT(*), NULL FROM bill.recurring_bill WHERE org_unit_id = :u AND status IN ('ACTIVE', 'PAUSED')""", orgUnitId,
                "End them or move them to the successor");
        return out;
    }
}
