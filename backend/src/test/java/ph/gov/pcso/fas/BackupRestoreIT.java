package ph.gov.pcso.fas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The deployment's backup and restoration scripts (MP 19-01, 19-02) run on SQL Server: encrypted, checksummed full,
 * differential and log backups, each verified; the restoration test restores the full backup as a scratch copy, finds
 * it consistent (DBCC CHECKDB) with the same rows in every table, reports a table written since, and drops the copy. The backup certificate and its master-key password are created for this test only (random, never stored).
 */
@Tag("MP-19-01")
@Tag("MP-19-02")
class BackupRestoreIT extends SqlServerIntegrationTest {

    @Autowired
    DataSource dataSource;

    /** Runs a script with its sqlcmd variables filled in; returns the rows of every result set, as column → value. */
    private static List<Map<String, Object>> run(Connection c, String script, Map<String, String> vars) throws SQLException {
        var sql = script;
        for (var e : vars.entrySet()) {
            sql = sql.replace("$(" + e.getKey() + ")", e.getValue());
        }
        var rows = new ArrayList<Map<String, Object>>();
        try (var st = c.createStatement()) {
            var isResult = st.execute(sql);
            while (true) {
                if (isResult) {
                    try (var rs = st.getResultSet()) {
                        var md = rs.getMetaData();
                        while (rs.next()) {
                            var row = new java.util.LinkedHashMap<String, Object>();
                            for (int i = 1; i <= md.getColumnCount(); i++) {
                                row.put(md.getColumnLabel(i), rs.getObject(i));
                            }
                            rows.add(row);
                        }
                    }
                } else if (st.getUpdateCount() == -1) {
                    break;
                }
                isResult = st.getMoreResults();
            }
        }
        return rows;
    }

    @Test
    void anEncryptedBackupVerifiesAndRestoresToAConsistentCopy() throws Exception {
        var backup = Files.readString(Path.of("deploy/sql/backup/backup.sql"));
        var restore = Files.readString(Path.of("deploy/sql/backup/restore-test.sql"));
        try (var c = dataSource.getConnection()) {
            try {
                exercise(c, backup, restore);
            } finally {
                // the connection goes back to the pool: undo the scripts' session settings (SET NOCOUNT ON would hide row counts)
                try (var st = c.createStatement()) {
                    st.execute("SET NOCOUNT OFF; USE master;");
                }
            }
        }
    }

    private void exercise(Connection c, String backup, String restore) throws Exception {
        {
            c.setAutoCommit(true);
            String original;
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT DB_NAME()")) {
                rs.next();
                original = rs.getString(1);
            }
            // The test server keeps FAS in master, which takes full backups only; the scripts are exercised on a scratch database
            // in the FULL recovery model with FAS-style schemas and synthetic rows.
            var db = "fas_backup_source";
            try (var st = c.createStatement()) {
                st.execute("IF DB_ID('" + db + "') IS NOT NULL BEGIN ALTER DATABASE [" + db + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE [" + db + "]; END");
                st.execute("CREATE DATABASE [" + db + "]; ALTER DATABASE [" + db + "] SET RECOVERY FULL;");
                st.execute("EXEC [" + db + "].sys.sp_executesql N'CREATE SCHEMA acct'");
                st.execute("EXEC [" + db + "].sys.sp_executesql N'CREATE TABLE acct.journal_line (id INT IDENTITY PRIMARY KEY, amount DECIMAL(19,4) NOT NULL)'");
                st.execute("EXEC [" + db + "].sys.sp_executesql N'INSERT INTO acct.journal_line (amount) SELECT TOP 5000 1.25 FROM sys.all_objects a CROSS JOIN sys.all_objects b'");
            }
            var password = HexFormat.of().formatHex(SecureRandom.getInstanceStrong().generateSeed(24)) + "aA1!";
            try (var st = c.createStatement()) {
                st.execute("USE master; IF NOT EXISTS (SELECT 1 FROM sys.symmetric_keys WHERE name = '##MS_DatabaseMasterKey##') "
                        + "CREATE MASTER KEY ENCRYPTION BY PASSWORD = '" + password + "'; "
                        + "IF CERT_ID('fas_backup_test') IS NULL CREATE CERTIFICATE fas_backup_test WITH SUBJECT = 'FAS backup test (synthetic)'; USE "
                        + "[" + original + "];");
            }
            var dir = "/var/opt/mssql/data";
            var full = run(c, backup, Map.of("DB", db, "KIND", "FULL", "DIR", dir, "CERT", "fas_backup_test"));
            var file = (String) full.get(full.size() - 1).get("backup_file");
            assertThat(file).startsWith(dir + "/" + db + "-full-").endsWith(".bak");
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT TOP 1 CASE WHEN b.key_algorithm IS NOT NULL THEN 1 ELSE 0 END, b.has_backup_checksums FROM msdb.dbo.backupset b "
                    + "JOIN msdb.dbo.backupmediafamily m ON m.media_set_id = b.media_set_id WHERE m.physical_device_name = '" + file + "'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean(1)).isTrue();
                assertThat(rs.getBoolean(2)).isTrue();
            }
            var diff = run(c, backup, Map.of("DB", db, "KIND", "DIFF", "DIR", dir, "CERT", "fas_backup_test"));
            assertThat((String) diff.get(diff.size() - 1).get("backup_file")).contains("-diff-");
            var log = run(c, backup, Map.of("DB", db, "KIND", "LOG", "DIR", dir, "CERT", "fas_backup_test"));
            assertThat((String) log.get(log.size() - 1).get("backup_file")).contains("-log-").endsWith(".trn");
            assertThatThrownBy(() -> run(c, backup, Map.of("DB", db, "KIND", "WEEKLY", "DIR", dir, "CERT", ""))).isInstanceOf(SQLException.class);

            // nothing changed since the backup: the restored copy matches table by table
            assertThat(run(c, restore, Map.of("DB", db, "FILE", file, "COPY", "fas_restore_test"))).isEmpty();
            // rows written after the backup are reported
            try (var st = c.createStatement()) {
                st.execute("EXEC [" + db + "].sys.sp_executesql N'INSERT INTO acct.journal_line (amount) VALUES (9.99)'");
            }
            assertThat(run(c, restore, Map.of("DB", db, "FILE", file, "COPY", "fas_restore_test"))).singleElement().satisfies(r -> {
                assertThat(r.get("table_name")).isEqualTo("acct.journal_line");
                assertThat(((Number) r.get("live_rows")).longValue()).isEqualTo(5001L);
                assertThat(((Number) r.get("restored_rows")).longValue()).isEqualTo(5000L);
            });
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT DB_ID('fas_restore_test')")) {
                rs.next();
                assertThat(rs.getObject(1)).isNull(); // the copy was dropped
            }
            assertThatThrownBy(() -> run(c, restore, Map.of("DB", db, "FILE", file, "COPY", db))).isInstanceOf(SQLException.class);
            try (var st = c.createStatement()) {
                st.execute("ALTER DATABASE [" + db + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE [" + db + "];");
            }
        }
    }
}
