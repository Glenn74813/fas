package ph.gov.pcso.fas.billing.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The billing documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class BillingPostedSources implements PostedSources {

    private final JdbcClient jdbc;

    BillingPostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Billing";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Bill ', bill_no), journal_id FROM bill.billing_statement WHERE bill_no IS NOT NULL
                UNION ALL SELECT CONCAT('Cancellation of bill ', bill_no), cancel_journal_id FROM bill.billing_statement WHERE status = 'CANCELLED' AND bill_no IS NOT NULL
                UNION ALL SELECT CONCAT('Customer payment ', COALESCE(reference_no, CAST(public_id AS NVARCHAR(36)))), journal_id FROM bill.payment
                UNION ALL SELECT CONCAT('Void of payment ', COALESCE(reference_no, CAST(public_id AS NVARCHAR(36)))), void_journal_id FROM bill.payment WHERE status = 'VOIDED'
                UNION ALL SELECT CONCAT('Adjustment note ', note_no), journal_id FROM bill.adjustment_note WHERE status = 'APPROVED'""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
