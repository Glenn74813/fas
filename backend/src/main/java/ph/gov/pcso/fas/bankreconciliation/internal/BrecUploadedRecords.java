package ph.gov.pcso.fas.bankreconciliation.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class BrecUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    BrecUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("BANK_STATEMENT", "GATEWAY_SETTLEMENT", "INVESTMENT_STATEMENT");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "BANK_STATEMENT" -> jdbc.sql("""
                    SELECT TOP (:n) COALESCE(bank_ref, reference, CONVERT(NVARCHAR(10), txn_date, 23)), CONCAT(CONVERT(NVARCHAR(10), txn_date, 23), ' ', description),
                           COALESCE(NULLIF(credit, 0), -debit) FROM brec.statement_line WHERE import_job = :j ORDER BY id""").param("n", limit).param("j", jobId)
                    .query((rs, i) -> link(rs, "Statement line", "/bank-reconciliation")).list();
            case "GATEWAY_SETTLEMENT" -> jdbc.sql("""
                    SELECT TOP (:n) provider_ref, CONCAT(gateway, ' ', CONVERT(NVARCHAR(10), settlement_date, 23), ' (', match_status, ')'), gross
                    FROM brec.gateway_settlement WHERE import_job = :j ORDER BY id""").param("n", limit).param("j", jobId)
                    .query((rs, i) -> link(rs, "Settlement", "/bank-reconciliation")).list();
            case "INVESTMENT_STATEMENT" -> jdbc.sql("""
                    SELECT TOP (:n) bank_ref, CONCAT(holding_reference, ' ', CONVERT(NVARCHAR(10), statement_date, 23), ' (', compare_status, ')'), principal
                    FROM brec.investment_statement_line WHERE import_job = :j ORDER BY id""").param("n", limit).param("j", jobId)
                    .query((rs, i) -> link(rs, "Investment statement line", "/bank-reconciliation")).list();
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
