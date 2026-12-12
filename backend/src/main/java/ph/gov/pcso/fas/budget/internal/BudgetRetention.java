package ph.gov.pcso.fas.budget.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Budget records on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class BudgetRetention {

    @Bean
    RetainedRecords budgetLineRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "BUDGET", "Approved budget lines (by year, fund, office and account)", "bud.budget_line").module("Budget")
                .number("CONCAT(t.year_no, ' ', t.fund_code, ' ', (SELECT a.code FROM acct.v_account a WHERE a.id = t.account_id))")
                .date("DATEFROMPARTS(t.year_no, 12, 31)").amount("t.original_amount + t.amendments").clockRule("the end of the budget year")
                .settled("t.year_no < YEAR(SYSDATETIME())", "the budget year ended");
    }

    @Bean
    RetainedRecords budgetAmendmentRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "BUDGET_AMENDMENTS", "Budget amendments and realignments", "bud.budget_amendment").module("Budget")
                .number("COALESCE(t.reference, CONCAT('Amendment ', t.id))").date("CAST(DATEADD(HOUR, 8, t.requested_at) AS DATE)").party("t.reason")
                .amount("(SELECT SUM(ABS(l.delta)) FROM bud.budget_amendment_line l WHERE l.amendment_id = t.id)")
                .settled("t.status IN ('APPLIED', 'REJECTED', 'WITHDRAWN')", "applied, rejected or withdrawn").child("lines", "bud.budget_amendment_line", "amendment_id");
    }
}
