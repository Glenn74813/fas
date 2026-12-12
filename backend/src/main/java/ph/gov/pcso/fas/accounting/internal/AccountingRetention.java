package ph.gov.pcso.fas.accounting.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Accounting records on the retention schedule (TOR 1.13; NAP GRDS): journal entries, and the general ledger and books of
 * accounts by fiscal year, settled when every period of the year is closed.
 */
@Configuration(proxyBeanMethods = false)
class AccountingRetention {

    @Bean
    RetainedRecords journalRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "JOURNALS", "Journal entries (posted and reversed)", "acct.journal").module("Accounting")
                .number("t.journal_no").date("t.posting_date").amount("t.total_debit").party("t.description")
                .settled("t.status IN ('POSTED', 'REVERSED', 'CANCELLED', 'REJECTED')", "posted, reversed, cancelled or rejected")
                .filter("t.journal_no IS NOT NULL").child("lines", "acct.journal_line", "journal_id");
    }

    @Bean
    RetainedRecords generalLedgerRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "GENERAL_LEDGER", "General ledger and books of accounts (by fiscal year)", "acct.fiscal_year").module("Accounting")
                .number("CAST(t.year_no AS NVARCHAR(10))").date("t.end_date").clockRule("the end of the fiscal year")
                .settled("NOT EXISTS (SELECT 1 FROM acct.accounting_period p WHERE p.fiscal_year_id = t.id AND p.status <> 'HARD_CLOSED')", "every period of the year hard-closed")
                .child("periods", "acct.accounting_period", "fiscal_year_id");
    }
}
