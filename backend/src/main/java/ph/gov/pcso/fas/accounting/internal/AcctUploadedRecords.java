package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.UploadedRecords;

/** What this module's uploads wrote, for the upload history (TOR 9.2): read by the upload's job ID, as the reconciliation does. */
@Component
class AcctUploadedRecords implements UploadedRecords {

    private final JdbcClient jdbc;

    AcctUploadedRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> typeCodes() {
        return Set.of("JOURNALS", "ACCOUNTS", "ACCOUNT_CHANGES", "EXCHANGE_RATES", "ALLOC_STATISTICS");
    }

    @Override
    public List<Link> records(String typeCode, String jobId, int limit) {
        return switch (typeCode) {
            case "JOURNALS" -> jdbc.sql("""
                    SELECT TOP (:n) COALESCE(j.journal_no, '(not numbered)'), j.description, j.total_debit, j.public_id FROM acct.journal j
                    WHERE j.idempotency_key LIKE :k ORDER BY j.id""").param("n", limit).param("k", "import:" + jobId + ":%")
                    .query((rs, i) -> new Link("Journal", rs.getString(1), rs.getString(2), rs.getBigDecimal(3), "/journals?id=" + rs.getString(4))).list();
            case "ACCOUNTS", "ACCOUNT_CHANGES" -> jdbc.sql("""
                    SELECT TOP (:n) a.code, v.name, CAST(NULL AS DECIMAL(19,4)) FROM acct.account_version v JOIN acct.account a ON a.id = v.account_id
                    WHERE v.change_reason LIKE :r ORDER BY v.id""").param("n", limit).param("r", "%(import " + jobId + ")")
                    .query((rs, i) -> link(rs, "Account", "/accounts")).list();
            case "EXCHANGE_RATES" -> jdbc.sql("""
                    SELECT TOP (:n) RTRIM(currency_code) + ' ' + CONVERT(NVARCHAR(10), rate_date, 23), CONCAT(source, ' (', status, ')'), rate
                    FROM acct.exchange_rate WHERE import_job_id = :j ORDER BY id""").param("n", limit).param("j", uuid(jobId))
                    .query((rs, i) -> link(rs, "Exchange rate", "/foreign-currency")).list();
            case "ALLOC_STATISTICS" -> jdbc.sql("""
                    SELECT TOP (:n) s.code + ' ' + CONVERT(NVARCHAR(7), v.period_month, 23), CONCAT(s.name, ', ', u.code), v.value
                    FROM acct.allocation_stat_value v JOIN acct.allocation_stat_batch b ON b.id = v.batch_id
                    JOIN acct.allocation_statistic s ON s.id = v.statistic_id LEFT JOIN org.org_unit u ON u.id = v.org_unit_id
                    WHERE b.import_job_id = :j ORDER BY v.id""").param("n", limit).param("j", uuid(jobId))
                    .query((rs, i) -> link(rs, "Allocation statistic", "/cost-allocation")).list();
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
