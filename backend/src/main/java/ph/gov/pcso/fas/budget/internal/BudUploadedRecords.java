package ph.gov.pcso.fas.budget.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class BudUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    BudUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("BUDGET_LINES");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "BUDGET_LINES" -> jdbc.sql("""
                    SELECT TOP (:n) CONCAT(l.year_no, ' ', l.fund_code, ' ', u.code, ' ', a.code), e.entry_type, e.amount
                    FROM bud.budget_ledger_entry e JOIN bud.budget_line l ON l.id = e.budget_line_id
                    LEFT JOIN org.org_unit u ON u.id = l.org_unit_id LEFT JOIN acct.account a ON a.id = l.account_id
                    WHERE e.source_type = 'IMPORT_JOB' AND e.source_ref = :j ORDER BY e.id""").param("n", limit).param("j", jobId)
                    .query((rs, i) -> link(rs, "Budget line", "/budget")).list();
            default -> List.of();
        };
    }

    private static Link link(java.sql.ResultSet rs, String kind, String path) throws java.sql.SQLException {
        return new Link(kind, rs.getString(1), rs.getString(2), rs.getBigDecimal(3), path);
    }

    @SuppressWarnings("unused")
    private static UUID uuid(String s) {
        return UUID.fromString(s);
    }
}
