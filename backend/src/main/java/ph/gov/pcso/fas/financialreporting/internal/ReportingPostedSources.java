package ph.gov.pcso.fas.financialreporting.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The financial reporting documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class ReportingPostedSources implements PostedSources {

    private final JdbcClient jdbc;

    ReportingPostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Financial reporting";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Grant from ', grantor), journal_id FROM rpt.grant_award WHERE status = 'APPROVED'
                UNION ALL SELECT CONCAT('Grant recognition #', grant_id, ' on ', CONVERT(NVARCHAR(10), recognised_on, 23)), journal_id FROM rpt.grant_recognition WHERE status = 'APPROVED'
                UNION ALL SELECT CONCAT('Accrued leave ', fund_code, ' as of ', CONVERT(NVARCHAR(10), as_of, 23)), journal_id FROM rpt.leave_accrual WHERE status = 'APPROVED'
                UNION ALL SELECT CONCAT('Income tax ', year_no, ' ', fund_code), journal_id FROM rpt.income_tax
                WHERE status = 'APPROVED' AND (current_tax > 0 OR deferred_adjustment <> 0)""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
