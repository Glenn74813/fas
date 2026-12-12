package ph.gov.pcso.fas.procurement.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class ProcUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    ProcUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("APP_ITEMS");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "APP_ITEMS" -> jdbc.sql("""
                    SELECT TOP (:n) CONCAT(year_no, ' ', item_code), description, estimated_cost FROM procurement.app_item WHERE import_job_id = :j ORDER BY id""")
                    .param("n", limit).param("j", uuid(jobId)).query((rs, i) -> link(rs, "Procurement plan item", "/procurement")).list();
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
