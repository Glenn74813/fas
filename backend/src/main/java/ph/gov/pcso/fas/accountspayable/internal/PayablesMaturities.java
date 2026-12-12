package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.MaturityProfile;

/**
 * Approved disbursement vouchers not yet paid, for the maturity analysis of financial liabilities (PFRS 7 ¶39(a)): an
 * approved voucher is payable on demand, so it falls in the earliest band.
 */
@Component
class PayablesMaturities implements MaturityProfile {

    private final JdbcClient jdbc;

    PayablesMaturities(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Flow> flows(LocalDate asOf) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(net_amount), 0) FROM ap.disbursement_voucher WHERE status = 'APPROVED' AND dv_date <= :d""").param("d", asOf)
                .query(BigDecimal.class).optional().filter(v -> v.signum() > 0)
                .map(v -> List.of(new Flow(false, "Accounts payable (approved vouchers not yet paid)", asOf, v.setScale(2, RoundingMode.HALF_UP))))
                .orElse(List.of());
    }
}
