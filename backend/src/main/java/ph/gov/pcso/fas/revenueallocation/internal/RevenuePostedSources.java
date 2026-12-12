package ph.gov.pcso.fas.revenueallocation.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The revenue allocation documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class RevenuePostedSources implements PostedSources {

    private final JdbcClient jdbc;

    RevenuePostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Revenue allocation";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Sales of ', game_code, ' on ', CONVERT(NVARCHAR(10), business_date, 23), ' #', id), journal_id FROM rev.sales_line
                UNION ALL SELECT CONCAT('Revenue recognition of advance sales ', game_code, ' #', id), recognized_journal_id FROM rev.sales_line
                WHERE sales_type = 'ADVANCE' AND recognized_on IS NOT NULL""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
