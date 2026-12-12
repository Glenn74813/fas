package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in cash management, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class CashUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    CashUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "Cash", "Open bank accounts", """
                SELECT COUNT(*), NULL FROM cash.bank_account WHERE org_unit_id = :u AND status = 'ACTIVE'""", orgUnitId,
                "Close them or move them to the successor");
        UnitClosureCheck.add(out, jdbc, "Cash", "Petty cash funds not yet closed", """
                SELECT COUNT(*), NULL FROM cash.petty_cash_fund WHERE org_unit_id = :u AND status = 'ACTIVE'""", orgUnitId,
                "Replenish and close them");
        UnitClosureCheck.add(out, jdbc, "Cash", "Orders of payment not yet paid or cancelled", """
                SELECT COUNT(*), NULL FROM cash.order_of_payment WHERE org_unit_id = :u AND status = 'OPEN'""", orgUnitId,
                "Collect or cancel them");
        return out;
    }
}
