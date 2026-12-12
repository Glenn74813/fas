package ph.gov.pcso.fas.checkmanagement.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Checks on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class CheckRetention {

    @Bean
    RetainedRecords issuedCheckRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "CHECKS", "Checks issued", "chk.[check]").module("Check management")
                .number("t.check_no").date("t.check_date").amount("t.amount").party("t.payee_name")
                .settled("t.cleared_on IS NOT NULL OR t.status IN ('CANCELLED', 'STALE')", "cleared, cancelled or stale")
                .child("history", "chk.check_status_history", "check_id")
                // increment 93: how it was drawn, its print runs, reprints and positive pay reports
                .child("origin", "chk.check_origin", "check_id", "check_id").child("printRuns", "chk.print_run_item", "check_id", "seq")
                .child("reprints", "chk.reprint_request", "check_id").child("positivePay", "chk.positive_pay_item", "check_id");
    }
}
