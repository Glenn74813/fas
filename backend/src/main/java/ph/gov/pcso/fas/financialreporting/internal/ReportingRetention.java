package ph.gov.pcso.fas.financialreporting.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Valuations and statements on the retention schedule (TOR 1.13; NAP GRDS): the leave liability (PAS 19), the
 * income tax computation (PAS 12) and the financial statement formats.
 */
@Configuration(proxyBeanMethods = false)
class ReportingRetention {

    @Bean
    RetainedRecords leaveValuationRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "LEAVE_VALUATIONS", "Accrued leave valuations (PAS 19)", "rpt.leave_accrual").module("Financial reporting")
                .number("CONCAT('Leave ', CONVERT(NVARCHAR(10), t.as_of, 23), ' ', t.fund_code)").date("t.as_of").amount("t.current_liability")
                .settled("t.status = 'APPROVED'", "approved");
    }

    @Bean
    RetainedRecords incomeTaxRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "INCOME_TAX", "Income tax computations (PAS 12)", "rpt.income_tax").module("Financial reporting")
                .number("CONCAT('Income tax ', t.year_no, ' ', t.fund_code)").date("DATEFROMPARTS(t.year_no, 12, 31)").amount("t.current_tax")
                .settled("t.status = 'APPROVED'", "approved").child("items", "rpt.income_tax_item", "income_tax_id");
    }

    @Bean
    RetainedRecords statementVersionRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "STATEMENTS", "Financial statement formats (approved versions)", "rpt.statement_version").module("Financial reporting")
                .number("CONCAT((SELECT s.name FROM rpt.statement s WHERE s.id = t.statement_id), ' from ', CONVERT(NVARCHAR(10), t.effective_from, 23))")
                .date("t.effective_from").settled("t.status IN ('APPROVED', 'REJECTED', 'WITHDRAWN')", "decided");
    }
}
