package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The cash management documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class CashPostedSources implements PostedSources {

    private final JdbcClient jdbc;

    CashPostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Cash management";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Official receipt ', receipt_no), journal_id FROM cash.receipt
                UNION ALL SELECT CONCAT('Cancellation of receipt ', receipt_no), cancel_journal_id FROM cash.receipt WHERE status = 'CANCELLED'
                UNION ALL SELECT CONCAT('Deposit ', deposit_no), journal_id FROM cash.deposit
                UNION ALL SELECT CONCAT('Fund transfer ', COALESCE(reference, CAST(public_id AS NVARCHAR(36)))), journal_id FROM cash.fund_transfer WHERE status = 'POSTED'
                UNION ALL SELECT CONCAT('Cash payment of ', dv_no), journal_id FROM cash.cash_payment
                UNION ALL SELECT CONCAT('Investment placement ', COALESCE(reference, CAST(public_id AS NVARCHAR(36)))), placement_journal FROM cash.investment WHERE status IN ('ACTIVE', 'MATURED')
                UNION ALL SELECT CONCAT('Investment maturity ', COALESCE(reference, CAST(public_id AS NVARCHAR(36)))), maturity_journal FROM cash.investment WHERE status = 'MATURED'
                UNION ALL SELECT CONCAT('Notice of dishonored check ', notice_no), journal_id FROM cash.dishonored_check
                UNION ALL SELECT CONCAT('Cash ', LOWER(kind), ' of ', CONVERT(NVARCHAR(10), count_date, 23)), journal_id FROM cash.cash_variance""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
