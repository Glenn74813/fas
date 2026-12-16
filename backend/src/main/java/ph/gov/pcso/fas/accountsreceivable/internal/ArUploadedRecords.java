package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class ArUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    ArUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("AGENT_MASTER", "REMITTANCE");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "AGENT_MASTER" -> {
                // since increment 181 every change is kept with its effective date and status (applied or scheduled)
                var changes = jdbc.sql("""
                        SELECT TOP (:n) agency_code, CONCAT(JSON_VALUE(values_json, '$.agency_name'), ' (', LOWER(change_kind), ', ', LOWER(status),
                            ' from ', CONVERT(NVARCHAR(10), effective_date, 23), ')'), TRY_CONVERT(DECIMAL(19, 2), JSON_VALUE(values_json, '$.bond_amount'))
                        FROM ar.agent_master_change WHERE import_job = :j ORDER BY agency_code, id""")
                        .param("n", limit).param("j", jobId).query((rs, i) -> link(rs, "Agent", "/receivables")).list();
                yield !changes.isEmpty() ? changes : jdbc.sql("""
                        SELECT TOP (:n) agency_code, agency_name, bond_amount FROM ar.agent WHERE last_import_job = :j ORDER BY agency_code""")
                        .param("n", limit).param("j", jobId).query((rs, i) -> link(rs, "Agent", "/receivables")).list();
            }
            case "REMITTANCE" -> jdbc.sql("""
                    SELECT TOP (:n) bank_ref, CONCAT(reported_agency_code, ', ', CONVERT(NVARCHAR(10), remittance_date, 23), ', ', payment_mode, ' (', status, ')'), amount
                    FROM ar.remittance WHERE import_job = :j ORDER BY id""").param("n", limit).param("j", jobId)
                    .query((rs, i) -> link(rs, "Remittance", "/receivables")).list();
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
