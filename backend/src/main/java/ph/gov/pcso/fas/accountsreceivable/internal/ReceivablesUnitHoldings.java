package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in receivables, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class ReceivablesUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    ReceivablesUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "Receivables", "Cash advances not yet liquidated", """
                SELECT COUNT(*), SUM(amount - liquidated_amount - refunded_amount) FROM ar.cash_advance WHERE org_unit_id = :u
                AND status IN ('UNPAID', 'OUTSTANDING')""", orgUnitId, "Have them liquidated or refunded");
        UnitClosureCheck.add(out, jdbc, "Receivables", "Active agents of the branch", """
                SELECT COUNT(*), NULL FROM ar.agent WHERE branch_unit_id = :u AND status = 'ACTIVE'""", orgUnitId,
                "Move them to the successor branch or deactivate them");
        UnitClosureCheck.add(out, jdbc, "Receivables", "Active employees of the office", """
                SELECT COUNT(*), NULL FROM ar.employee WHERE org_unit_id = :u AND status = 'ACTIVE'""", orgUnitId,
                "Move them to their new office");
        return out;
    }
}
