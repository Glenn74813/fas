package ph.gov.pcso.fas.bankreconciliation.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Bank reconciliations on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class ReconRetention {

    @Bean
    RetainedRecords bankReconRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "BANK_RECONCILIATIONS", "Bank reconciliation statements", "brec.reconciliation").module("Bank reconciliation")
                .number("CONCAT((SELECT b.code FROM cash.bank_account b WHERE b.id = t.bank_account_id), ' ', CONVERT(NVARCHAR(10), t.as_of, 23))")
                .date("t.as_of").amount("t.book_balance").settled("t.status IN ('APPROVED', 'REJECTED')", "approved or rejected");
    }
}
