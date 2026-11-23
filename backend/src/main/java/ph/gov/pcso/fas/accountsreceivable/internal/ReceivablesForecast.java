package ph.gov.pcso.fas.accountsreceivable.internal;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.reporting.CashForecastSource;

/** Expected receipts: agents' open receivables (sales to remit), from their business date. */
@Component
class ReceivablesForecast implements CashForecastSource {

    private final JdbcClient jdbc;

    ReceivablesForecast(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Flow> openFlows(String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        return jdbc.sql("""
                SELECT r.business_date, r.fund_code, 'IN', 'Agent receivable', CONCAT(a.agency_code, ' ', r.game_code, ' ', r.source_type), a.agency_name,
                       r.open_amount
                FROM ar.receivable r JOIN ar.agent a ON a.id = r.agent_id
                WHERE r.status = 'OPEN' AND r.open_amount > 0 AND (:fund IS NULL OR r.fund_code = :fund)
                """).param("fund", fund).query((rs, n) -> new Flow(rs.getObject(1, LocalDate.class), rs.getString(2), Direction.valueOf(rs.getString(3)),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7))).list();
    }
}
