package ph.gov.pcso.fas.billing.internal;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.reporting.CashForecastSource;

/** Expected receipts: the unpaid part of issued bills, by due date. */
@Component
class BillingForecast implements CashForecastSource {

    private final JdbcClient jdbc;

    BillingForecast(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Flow> openFlows(String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        return jdbc.sql("""
                SELECT b.due_date, b.fund_code, 'IN', 'Bill', b.bill_no, c.name, b.total - b.paid
                FROM bill.billing_statement b JOIN bill.customer c ON c.id = b.customer_id
                WHERE b.status IN ('FINALIZED', 'SENT', 'PARTIALLY_PAID') AND b.total > b.paid AND (:fund IS NULL OR b.fund_code = :fund)
                """).param("fund", fund).query((rs, n) -> new Flow(rs.getObject(1, LocalDate.class), rs.getString(2), Direction.valueOf(rs.getString(3)),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7))).list();
    }
}
