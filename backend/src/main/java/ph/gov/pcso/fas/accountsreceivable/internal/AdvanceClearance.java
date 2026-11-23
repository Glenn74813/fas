package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.ClearanceCheck;

/** Cash advances not yet liquidated, for the clearance of an outgoing officer. */
@Component
class AdvanceClearance implements ClearanceCheck {

    private final JdbcClient jdbc;

    AdvanceClearance(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Item> open(long employeeId, Long fasUserId) {
        return jdbc.sql("""
                SELECT ca_no, purpose, amount - liquidated_amount - refunded_amount FROM ar.cash_advance
                WHERE employee_id = :e AND status IN ('UNPAID', 'OUTSTANDING') ORDER BY id""").param("e", employeeId)
                .query((rs, n) -> new Item("Cash advances", "Unliquidated cash advance: " + rs.getString(2), rs.getString(1), rs.getBigDecimal(3))).list();
    }
}
