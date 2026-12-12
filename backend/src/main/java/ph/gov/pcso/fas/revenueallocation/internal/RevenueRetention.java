package ph.gov.pcso.fas.revenueallocation.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Revenue records on the retention schedule (TOR 1.13; NAP GRDS).
 */
@Configuration(proxyBeanMethods = false)
class RevenueRetention {

    @Bean
    RetainedRecords salesRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "SALES_REPORTS", "Sales reports by agent and draw", "rev.sales_line").module("Revenue allocation")
                .number("CONCAT(t.game_code, ' ', CONVERT(NVARCHAR(10), t.business_date, 23), ' ', t.id)").date("t.business_date").amount("t.gross_sales")
                .settled("t.journal_id IS NOT NULL", "posted");
    }

    @Bean
    RetainedRecords reallocationRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "REALLOCATIONS", "Revenue reallocations", "rev.reallocation").module("Revenue allocation")
                .number("CONCAT(t.game_code, ' ', CONVERT(NVARCHAR(10), t.business_date, 23))").date("t.posting_date").amount("t.gross_sales")
                .settled("t.status IN ('POSTED', 'REJECTED')", "posted or rejected").child("lines", "rev.reallocation_line", "reallocation_id", "sales_line_id");
    }
}
