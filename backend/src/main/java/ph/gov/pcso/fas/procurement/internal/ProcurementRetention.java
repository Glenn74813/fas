package ph.gov.pcso.fas.procurement.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Procurement records on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class ProcurementRetention {

    @Bean
    RetainedRecords purchaseRequestRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "PURCHASE_REQUESTS", "Purchase requests", "procurement.purchase_request").module("Procurement")
                .number("t.pr_no").date("t.pr_date").amount("(SELECT SUM(l.amount) FROM procurement.pr_line l WHERE l.pr_id = t.id)").party("t.purpose")
                .settled("t.status IN ('COMPLETED', 'REJECTED', 'CANCELLED')", "completed, rejected or cancelled").filter("t.pr_no IS NOT NULL")
                .child("lines", "procurement.pr_line", "pr_id");
    }

    @Bean
    RetainedRecords purchaseOrderRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "PURCHASE_ORDERS", "Purchase orders", "procurement.purchase_order").module("Procurement")
                .number("t.po_no").date("t.po_date").amount("t.total_amount").party("(SELECT s.name FROM sup.v_supplier s WHERE s.id = t.supplier_id)")
                .settled("t.status IN ('SERVED', 'REJECTED', 'CANCELLED')", "served, rejected or cancelled").filter("t.po_no IS NOT NULL AND t.status <> 'DRAFT'")
                .child("lines", "procurement.po_line", "po_id");
    }
}
