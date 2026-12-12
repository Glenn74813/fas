package ph.gov.pcso.fas.billing.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Billing records on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class BillingRetention {

    @Bean
    RetainedRecords billRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "BILLS", "Bills, e-invoices and e-receipts", "bill.billing_statement").module("Billing")
                .number("t.bill_no").date("t.bill_date").amount("t.total").party("(SELECT c.name FROM bill.customer c WHERE c.id = t.customer_id)")
                .settled("t.status IN ('PAID', 'CANCELLED')", "paid or cancelled").filter("t.bill_no IS NOT NULL AND t.status <> 'DRAFT'")
                .child("lines", "bill.billing_line", "bill_id");
    }

    @Bean
    RetainedRecords customerPaymentRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "CUSTOMER_PAYMENTS", "Customer payments", "bill.payment").module("Billing")
                .number("COALESCE(t.reference_no, CAST(t.id AS NVARCHAR(30)))").date("t.payment_date").amount("t.amount")
                .party("(SELECT c.name FROM bill.customer c WHERE c.id = t.customer_id)")
                .settled("t.status = 'VOIDED' OR (t.status = 'RECORDED' AND t.unapplied = 0)", "fully applied, or voided")
                .child("applications", "bill.payment_application", "payment_id");
    }
}
