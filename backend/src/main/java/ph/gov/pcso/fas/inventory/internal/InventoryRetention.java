package ph.gov.pcso.fas.inventory.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Inventory and receiving records on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class InventoryRetention {

    @Bean
    RetainedRecords iarRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "RECEIVING", "Inspection and acceptance reports (receiving)", "inv.iar").module("Inventory")
                .number("t.iar_no").date("t.delivery_date").amount("(SELECT SUM(l.amount) FROM inv.iar_line l WHERE l.iar_id = t.id)")
                .party("(SELECT s.name FROM sup.v_supplier s WHERE s.id = t.supplier_id)")
                .settled("t.status IN ('ACCEPTED', 'REJECTED', 'CANCELLED')", "accepted, rejected or cancelled").filter("t.iar_no IS NOT NULL")
                .child("lines", "inv.iar_line", "iar_id");
    }

    @Bean
    RetainedRecords stockDocumentRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "STOCK_DOCUMENTS", "Stock documents (receipts, transfers, adjustments)", "inv.stock_document").module("Inventory")
                .number("t.doc_no").date("t.doc_date").amount("(SELECT SUM(l.amount) FROM inv.stock_document_line l WHERE l.document_id = t.id)").party("t.reason")
                .settled("t.status IN ('APPROVED', 'REJECTED', 'CANCELLED')", "approved, rejected or cancelled").filter("t.doc_no IS NOT NULL")
                .child("lines", "inv.stock_document_line", "document_id");
    }

    @Bean
    RetainedRecords risRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "REQUISITIONS", "Requisition and issue slips", "inv.ris").module("Inventory")
                .number("t.ris_no").date("t.ris_date").amount("(SELECT SUM(l.total_cost) FROM inv.ris_line l WHERE l.ris_id = t.id)").party("t.purpose")
                .settled("t.status IN ('ISSUED', 'REJECTED', 'CANCELLED')", "issued, rejected or cancelled").filter("t.ris_no IS NOT NULL")
                .child("lines", "inv.ris_line", "ris_id");
    }
}
