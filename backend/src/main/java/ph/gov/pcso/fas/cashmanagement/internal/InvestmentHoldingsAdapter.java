package ph.gov.pcso.fas.cashmanagement.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.InvestmentHoldings;

@Component
class InvestmentHoldingsAdapter implements InvestmentHoldings {

    private final JdbcClient jdbc;

    InvestmentHoldingsAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holding> heldOn(long bankAccountId, LocalDate asOf) {
        return jdbc.sql("""
                SELECT public_id, kind, issuer, reference, fund_code, face_value, cost, annual_rate, placed_on, matures_on, status, matured_on
                FROM cash.investment
                WHERE bank_account_id = :b AND status IN ('ACTIVE', 'MATURED') AND placed_on <= :d AND (matured_on IS NULL OR matured_on > :d)
                ORDER BY matures_on, reference""").param("b", bankAccountId).param("d", asOf)
                .query((rs, n) -> new Holding(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getObject(9, LocalDate.class),
                        rs.getObject(10, LocalDate.class), rs.getString(11), rs.getObject(12, LocalDate.class))).list();
    }
}
