package ph.gov.pcso.fas.revenueallocation.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class RevUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    RevUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("SALES", "PRIZES", "PRIZE_CLAIMS");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "SALES" -> jdbc.sql("""
                    SELECT TOP (:n) CONCAT(game_code, ' ', CONVERT(NVARCHAR(10), COALESCE(draw_date, business_date), 23)), CONCAT(sales_type, ' sales'), gross_sales
                    FROM rev.sales_line WHERE import_job = :j ORDER BY id""").param("n", limit).param("j", jobId)
                    .query((rs, i) -> link(rs, "Sales", "/revenue")).list();
            case "PRIZES" -> jdbc.sql("""
                    SELECT TOP (:n) prize_ref, CONCAT(game_code, ' draw ', CONVERT(NVARCHAR(10), draw_date, 23)), amount FROM rev.prize WHERE import_job = :j ORDER BY id""")
                    .param("n", limit).param("j", jobId).query((rs, i) -> link(rs, "Prize", "/revenue")).list();
            case "PRIZE_CLAIMS" -> jdbc.sql("""
                    SELECT TOP (:n) prize_ref, CONCAT('Claimed ', CONVERT(NVARCHAR(10), claimed_on, 23)), amount FROM rev.prize WHERE claim_job = :j ORDER BY id""")
                    .param("n", limit).param("j", jobId).query((rs, i) -> link(rs, "Prize claim", "/revenue")).list();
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
