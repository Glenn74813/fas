package ph.gov.pcso.fas.organization.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class OrgUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    OrgUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("ORG_UNITS");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "ORG_UNITS" -> jdbc.sql("""
                    SELECT TOP (:n) u.code, v.name, CAST(NULL AS DECIMAL(19,4)) FROM org.org_unit_version v JOIN org.org_unit u ON u.id = v.org_unit_id
                    WHERE v.change_reason LIKE :r ORDER BY v.id""").param("n", limit).param("r", "%(import " + jobId + ")")
                    .query((rs, i) -> link(rs, "Org unit", "/organization")).list();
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
