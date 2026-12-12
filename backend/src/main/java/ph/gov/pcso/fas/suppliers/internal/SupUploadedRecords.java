package ph.gov.pcso.fas.suppliers.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class SupUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    SupUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("SUPPLIERS");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "SUPPLIERS" -> jdbc.sql("""
                    SELECT TOP (:n) s.code, s.name, CAST(NULL AS DECIMAL(19,4)) FROM sup.supplier s
                    WHERE s.id IN (SELECT h.supplier_id FROM sup.supplier_status_history h WHERE h.reason = :r) ORDER BY s.code""")
                    .param("n", limit).param("r", "Imported (upload " + jobId + ")").query((rs, i) -> link(rs, "Supplier", "/suppliers")).list();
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
