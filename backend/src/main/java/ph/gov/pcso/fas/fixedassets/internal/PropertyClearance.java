package ph.gov.pcso.fas.fixedassets.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.ClearanceCheck;

/** Property still issued to the officer on a PAR or ICS, and losses not yet relieved or settled, for their clearance. */
@Component
class PropertyClearance implements ClearanceCheck {

    private final JdbcClient jdbc;

    PropertyClearance(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Item> open(long employeeId, Long fasUserId) {
        var out = new ArrayList<Item>(jdbc.sql("""
                SELECT a.property_no, a.description, c.doc_type + ' ' + COALESCE(c.doc_no, ''), a.acquisition_cost FROM fa.accountability c
                JOIN fa.accountability_line l ON l.accountability_id = c.id JOIN fa.asset a ON a.id = l.asset_id
                WHERE c.employee_id = :e AND c.status IN ('ISSUED', 'ACKNOWLEDGED') AND a.status NOT IN ('DISPOSED', 'LIFE_ENDED')
                ORDER BY c.doc_type, a.property_no""").param("e", employeeId)
                .query((rs, n) -> new Item("Property", rs.getString(1) + " " + rs.getString(2), rs.getString(3), rs.getBigDecimal(4))).list());
        out.addAll(jdbc.sql("""
                SELECT a.property_no, l.kind, l.status, l.charge_amount FROM fa.loss_report l JOIN fa.asset a ON a.id = l.asset_id
                WHERE l.accountable_employee_id = :e AND l.status IN ('REPORTED', 'RELIEF_REQUESTED', 'CHARGED') ORDER BY l.id""").param("e", employeeId)
                .query((rs, n) -> new Item("Property losses", rs.getString(2).toLowerCase(java.util.Locale.ROOT) + " property, " + rs.getString(3)
                        .toLowerCase(java.util.Locale.ROOT).replace('_', ' '), rs.getString(1), rs.getBigDecimal(4))).list());
        return out;
    }
}
