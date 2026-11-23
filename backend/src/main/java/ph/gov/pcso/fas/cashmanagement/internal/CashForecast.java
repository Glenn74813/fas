package ph.gov.pcso.fas.cashmanagement.internal;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.reporting.CashForecastSource;

/** Expected receipts: orders of payment issued and not yet paid, expected on their date. */
@Component
class CashForecast implements CashForecastSource {

    private final JdbcClient jdbc;

    CashForecast(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Flow> openFlows(String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        return jdbc.sql("""
                SELECT op_date, fund_code, 'IN', 'Order of payment', op_no, payor_name, total_amount
                FROM cash.order_of_payment WHERE status = 'OPEN' AND (:fund IS NULL OR fund_code = :fund)
                """).param("fund", fund).query((rs, n) -> new Flow(rs.getObject(1, LocalDate.class), rs.getString(2), Direction.valueOf(rs.getString(3)),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7))).list();
    }
}
