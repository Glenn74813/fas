package ph.gov.pcso.fas.accountspayable.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The accounts payable documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class PayablesPostedSources implements PostedSources {

    private final JdbcClient jdbc;

    PayablesPostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Accounts payable";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Disbursement voucher ', dv_no), journal_id FROM ap.disbursement_voucher
                WHERE status IN ('APPROVED', 'PAID', 'CANCEL_PENDING') OR (status = 'CANCELLED' AND approved_by IS NOT NULL)
                UNION ALL SELECT CONCAT('Cancellation of voucher ', dv_no), cancel_journal_id FROM ap.disbursement_voucher WHERE status = 'CANCELLED' AND approved_by IS NOT NULL
                UNION ALL SELECT CONCAT('Supplier invoice ', invoice_no), journal_id FROM ap.supplier_invoice WHERE status IN ('APPROVED', 'VOUCHERED', 'PAID')
                UNION ALL SELECT CONCAT('Expense schedule #', schedule_id, ' period ', period_no), journal_id FROM ap.expense_schedule_line WHERE posted_at IS NOT NULL""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
