package ph.gov.pcso.fas.accountspayable.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Payables records on the retention schedule (TOR 1.13; NAP GRDS: disbursement vouchers and their supporting papers,
 * ten years after post-audit and final settlement).
 */
@Configuration(proxyBeanMethods = false)
class PayablesRetention {

    @Bean
    RetainedRecords voucherRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "VOUCHERS", "Disbursement vouchers", "ap.disbursement_voucher").module("Accounts payable")
                .number("t.dv_no").date("t.dv_date").amount("t.net_amount").party("t.payee_name")
                .settled("t.status IN ('PAID', 'CANCELLED', 'REJECTED')", "paid, cancelled or rejected").filter("t.dv_no IS NOT NULL")
                .child("lines", "ap.dv_line", "dv_id").child("taxes", "ap.dv_tax", "dv_id");
    }

    @Bean
    RetainedRecords paymentRequestRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "PAYMENT_REQUESTS", "Requests for payment", "ap.payment_request").module("Accounts payable")
                .number("t.rfp_no").date("t.request_date").amount("t.total_amount").party("(SELECT s.name FROM sup.v_supplier s WHERE s.id = t.supplier_id)")
                .settled("t.status IN ('VOUCHERED', 'REJECTED', 'CANCELLED')", "vouchered, rejected or cancelled").filter("t.rfp_no IS NOT NULL")
                .child("lines", "ap.payment_request_line", "request_id");
    }

    @Bean
    RetainedRecords supplierInvoiceRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "SUPPLIER_INVOICES", "Supplier invoices (bills received)", "ap.supplier_invoice").module("Accounts payable")
                .number("t.invoice_no").date("t.invoice_date").amount("t.total_amount").party("(SELECT s.name FROM sup.v_supplier s WHERE s.id = t.supplier_id)")
                .settled("t.status IN ('PAID', 'REJECTED', 'CANCELLED')", "paid, rejected or cancelled").filter("t.status <> 'DRAFT'")
                .child("lines", "ap.supplier_invoice_line", "invoice_id");
    }
}
