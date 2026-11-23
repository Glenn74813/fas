package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.ClearanceCheck;

/** A petty cash fund the officer keeps, and collections they issued receipts for that are not yet deposited, for their clearance. */
@Component
class CashClearance implements ClearanceCheck {

    private final JdbcClient jdbc;

    CashClearance(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Item> open(long employeeId, Long fasUserId) {
        if (fasUserId == null) {
            return List.of();
        }
        var out = new ArrayList<Item>(jdbc.sql("SELECT code, name, imprest_amount FROM cash.petty_cash_fund WHERE custodian_id = :u AND status = 'ACTIVE'")
                .param("u", fasUserId).query((rs, n) -> new Item("Petty cash", "Petty cash fund kept: " + rs.getString(2), rs.getString(1), rs.getBigDecimal(3)))
                .list());
        out.addAll(jdbc.sql("""
                SELECT receipt_no, receipt_date, total_amount FROM cash.receipt WHERE cashier_id = :u AND status = 'ISSUED' AND deposit_id IS NULL ORDER BY receipt_date""")
                .param("u", fasUserId).query((rs, n) -> new Item("Collections", "Collection not yet deposited, " + rs.getDate(2).toLocalDate(), rs.getString(1),
                        rs.getBigDecimal(3))).list());
        return out;
    }
}
