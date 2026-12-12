package ph.gov.pcso.fas.fixedassets.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Property records on the retention schedule (TOR 1.13; NAP GRDS: property records are kept until the property is
 * disposed of and the disposal post-audited, so their clock starts at the disposal).
 */
@Configuration(proxyBeanMethods = false)
class PropertyRetention {

    @Bean
    RetainedRecords assetRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "ASSETS", "Property, plant and equipment cards", "fa.asset").module("Fixed assets")
                .number("t.property_no").date("t.acquisition_date").amount("t.acquisition_cost").party("t.description")
                .clock("CASE WHEN t.status IN ('DISPOSED', 'REJECTED') THEN (SELECT MAX(e.event_date) FROM fa.asset_event e WHERE e.asset_id = t.id) END", "the date the property was disposed of")
                .settled("t.status IN ('DISPOSED', 'REJECTED')", "disposed of").filter("t.property_no IS NOT NULL");
    }

    @Bean
    RetainedRecords assetEventRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "ASSET_EVENTS", "Property events (issue, transfer, depreciation, disposal)", "fa.asset_event").module("Fixed assets")
                .longKey("t.id").number("CONCAT((SELECT a.property_no FROM fa.asset a WHERE a.id = t.asset_id), ' ', t.event_type, COALESCE(' ' + t.doc_no, ''))")
                .date("t.event_date").amount("t.amount")
                .clock("(SELECT MAX(e.event_date) FROM fa.asset_event e JOIN fa.asset a ON a.id = e.asset_id WHERE e.asset_id = t.asset_id AND a.status IN ('DISPOSED', 'REJECTED'))", "the date the property was disposed of")
                .settled("EXISTS (SELECT 1 FROM fa.asset a WHERE a.id = t.asset_id AND a.status IN ('DISPOSED', 'REJECTED'))", "the property disposed of");
    }

    @Bean
    RetainedRecords propertyDisposalRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "PROPERTY_DISPOSALS", "Property disposals (IIRUP)", "fa.disposal").module("Fixed assets")
                .number("t.doc_no").date("t.disposal_date").amount("(SELECT SUM(l.cost) FROM fa.disposal_line l WHERE l.disposal_id = t.id)")
                .settled("t.status IN ('APPROVED', 'REJECTED', 'CANCELLED')", "approved, rejected or cancelled").filter("t.doc_no IS NOT NULL")
                .child("lines", "fa.disposal_line", "disposal_id");
    }

    @Bean
    RetainedRecords propertyTransferRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "PROPERTY_TRANSFERS", "Property transfers (PTR/ITR)", "fa.property_transfer").module("Fixed assets")
                .number("t.doc_no").date("t.transfer_date")
                .settled("t.status IN ('APPROVED', 'REJECTED', 'CANCELLED')", "approved, rejected or cancelled").filter("t.doc_no IS NOT NULL")
                .child("lines", "fa.property_transfer_line", "transfer_id");
    }
}
