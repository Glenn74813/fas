package ph.gov.pcso.fas.financialreporting.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class FrUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    FrUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("LEAVE_BALANCES");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "LEAVE_BALANCES" -> jdbc.sql("""
                    SELECT TOP (:n) e.employee_no, CONCAT(e.name, ', as of ', CONVERT(NVARCHAR(10), b.as_of, 23)), b.monthly_salary
                    FROM rpt.leave_balance b JOIN ar.employee e ON e.id = b.employee_id WHERE b.import_job = :j ORDER BY b.id""")
                    .param("n", limit).param("j", jobId).query((rs, i) -> link(rs, "Leave credits", "/pfrs")).list();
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
