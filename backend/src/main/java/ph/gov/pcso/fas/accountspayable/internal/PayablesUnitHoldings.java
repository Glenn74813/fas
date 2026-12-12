package ph.gov.pcso.fas.accountspayable.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.UnitClosureCheck;

/** What an office still holds in payables, so it is not closed while it does (TOR 1.3, 1.6). */
@Component
class PayablesUnitHoldings implements UnitClosureCheck {

    private final JdbcClient jdbc;

    PayablesUnitHoldings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> holdings(long orgUnitId) {
        var out = new ArrayList<Holding>();
        UnitClosureCheck.add(out, jdbc, "Payables", "Disbursement vouchers not yet paid or cancelled", """
                SELECT COUNT(*), SUM(net_amount) FROM ap.disbursement_voucher WHERE org_unit_id = :u
                AND status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'CANCEL_PENDING')""", orgUnitId, "Pay or cancel them");
        UnitClosureCheck.add(out, jdbc, "Payables", "Supplier invoices not yet paid or cancelled", """
                SELECT COUNT(*), NULL FROM ap.supplier_invoice WHERE org_unit_id = :u
                AND status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'VOUCHERED')""", orgUnitId, "Settle or cancel them");
        UnitClosureCheck.add(out, jdbc, "Payables", "Payment requests still open", """
                SELECT COUNT(*), NULL FROM ap.payment_request WHERE org_unit_id = :u AND status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED')""",
                orgUnitId, "Voucher, reject or cancel them");
        return out;
    }
}
