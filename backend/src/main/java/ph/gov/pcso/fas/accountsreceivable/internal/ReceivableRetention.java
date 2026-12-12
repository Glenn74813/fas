package ph.gov.pcso.fas.accountsreceivable.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Receivables records on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class ReceivableRetention {

    @Bean
    RetainedRecords agentReceivableRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "RECEIVABLES", "Receivables from agents", "ar.receivable").module("Accounts receivable")
                .number("CONCAT(t.source_ref, ' ', t.category)").date("t.business_date").amount("t.amount")
                .party("(SELECT a.agency_name FROM ar.agent a WHERE a.id = t.agent_id)")
                .settled("t.status IN ('PAID', 'WRITTEN_OFF')", "paid or written off");
    }

    @Bean
    RetainedRecords remittanceRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "REMITTANCES", "Remittances", "ar.remittance").module("Accounts receivable")
                .number("t.bank_ref").date("t.remittance_date").amount("t.amount").party("t.reported_agency_name")
                .settled("t.status = 'APPLIED'", "applied").child("applications", "ar.remittance_application", "remittance_id");
    }

    @Bean
    RetainedRecords cashAdvanceRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "CASH_ADVANCES", "Employee cash advances", "ar.cash_advance").module("Accounts receivable")
                .number("t.ca_no").date("t.ca_date").amount("t.amount").party("(SELECT e.name FROM ar.employee e WHERE e.id = t.employee_id)")
                .settled("t.status IN ('LIQUIDATED', 'CANCELLED')", "liquidated or cancelled");
    }

    @Bean
    RetainedRecords liquidationRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "LIQUIDATIONS", "Liquidation reports", "ar.liquidation").module("Accounts receivable")
                .number("(SELECT CONCAT(c.ca_no, ' liquidation') FROM ar.cash_advance c WHERE c.id = t.cash_advance_id)").date("t.liquidation_date")
                .amount("(SELECT SUM(l.amount) FROM ar.liquidation_line l WHERE l.liquidation_id = t.id)")
                .settled("t.status IN ('POSTED', 'REJECTED', 'WITHDRAWN')", "posted, rejected or withdrawn").child("lines", "ar.liquidation_line", "liquidation_id");
    }

    @Bean
    RetainedRecords writeOffRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "WRITE_OFFS", "Receivable write-offs", "ar.write_off").module("Accounts receivable")
                .number("CONCAT('Write-off ', t.id)").date("CAST(DATEADD(HOUR, 8, t.requested_at) AS DATE)").amount("t.amount")
                .party("(SELECT a.agency_name FROM ar.agent a WHERE a.id = t.agent_id)")
                .settled("t.status IN ('POSTED', 'REJECTED', 'WITHDRAWN')", "posted, rejected or withdrawn");
    }
}
