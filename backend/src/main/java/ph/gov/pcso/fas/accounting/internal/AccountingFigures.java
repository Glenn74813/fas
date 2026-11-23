package ph.gov.pcso.fas.accounting.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardTrend;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure.Value;

/** Accounting figures for the role dashboards (MP-21-01). */
@Configuration(proxyBeanMethods = false)
class AccountingFigures {

    @Bean
    DashboardFigure journalsAwaitingApproval(JdbcClient jdbc) {
        return DashboardFigure.of("ACCT_PENDING", "Accounting", "Journals waiting for approval", JournalService.READ, "/journals", 10,
                d -> Value.count(jdbc.sql("SELECT COUNT(*) FROM acct.journal WHERE status = 'PENDING_APPROVAL'").query(Long.class).single(), true));
    }

    @Bean
    DashboardFigure journalDrafts(JdbcClient jdbc) {
        return DashboardFigure.of("ACCT_DRAFTS", "Accounting", "Journal drafts not yet submitted", JournalService.READ, "/journals", 20,
                d -> Value.count(jdbc.sql("SELECT COUNT(*) FROM acct.journal WHERE status = 'DRAFT'").query(Long.class).single(), false));
    }

    @Bean
    DashboardFigure journalsPostedThisMonth(JdbcClient jdbc) {
        return DashboardFigure.of("ACCT_POSTED_MONTH", "Accounting", "Journals posted this month", JournalService.READ, "/journals", 30,
                d -> Value.count(jdbc.sql("SELECT COUNT(*) FROM acct.journal WHERE status IN ('POSTED', 'REVERSED') AND posting_date BETWEEN :f AND :t")
                        .param("f", d.withDayOfMonth(1)).param("t", d).query(Long.class).single(), false));
    }

    @Bean
    DashboardTrend journalsPostedByMonth(JdbcClient jdbc) {
        return DashboardTrend.of("ACCT_POSTED_TREND", "Accounting", "Journals posted", JournalService.READ, "/journals", DashboardFigure.Kind.COUNT, 10,
                (f, t) -> DashboardTrend.byMonth(jdbc.sql("SELECT YEAR(posting_date), MONTH(posting_date), CAST(COUNT(*) AS decimal(19,4)) FROM acct.journal"
                        + " WHERE status IN ('POSTED', 'REVERSED') AND posting_date BETWEEN :f AND :t GROUP BY YEAR(posting_date), MONTH(posting_date)")
                        .param("f", f).param("t", t).query((rs, n) -> new Object[] {rs.getInt(1), rs.getInt(2), rs.getBigDecimal(3)}).list()));
    }
}
