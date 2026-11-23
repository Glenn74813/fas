package ph.gov.pcso.fas.accountspayable.internal;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.reporting.CashForecastSource;

/** Expected payments: approved vouchers whose payment has not started (a prepared check has already reduced the bank balance). */
@Component
class PayablesForecast implements CashForecastSource {

    private final JdbcClient jdbc;

    PayablesForecast(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Flow> openFlows(String fundCode) {
        var fund = new SqlParameterValue(Types.NVARCHAR, fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase());
        return jdbc.sql("""
                SELECT dv_date, fund_code, 'OUT', 'Disbursement voucher', dv_no, payee_name, net_amount
                FROM ap.disbursement_voucher WHERE status = 'APPROVED' AND payment_method IS NULL AND (:fund IS NULL OR fund_code = :fund)
                """).param("fund", fund).query((rs, n) -> new Flow(rs.getObject(1, LocalDate.class), rs.getString(2), Direction.valueOf(rs.getString(3)),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7))).list();
    }
}
