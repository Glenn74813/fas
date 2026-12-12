package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The check management documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class CheckPostedSources implements PostedSources {

    private final JdbcClient jdbc;

    CheckPostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Check management";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Check ', check_no), journal_id FROM chk.[check]
                UNION ALL SELECT CONCAT('Cancellation of check ', check_no), cancel_journal_id FROM chk.[check] WHERE status = 'CANCELLED'
                UNION ALL SELECT CONCAT('Stale check ', check_no), stale_journal_id FROM chk.[check] WHERE status = 'STALE'""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
