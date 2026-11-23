package ph.gov.pcso.fas;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The deployment's database change logging (RMC 5-2021 Annex B item 11.s; TOR 27.6.14): after database-audit.sql, a
 * record changed directly in the database is in SQL Server's audit file, with the login and the statement.
 */
@Tag("TOR-27.6.14")
class DatabaseAuditIT extends SqlServerIntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    void aRecordChangedInTheDatabaseIsInTheAuditFile() throws Exception {
        var script = Files.readString(Path.of("deploy/sql/database-audit.sql"));
        for (int run = 0; run < 2; run++) { // it can be run again safely
            for (var batch : script.split("(?m)^GO\\s*$")) {
                if (!batch.isBlank()) {
                    jdbc.sql(batch).update();
                }
            }
        }
        var marker = "audit-it-" + System.nanoTime();
        jdbc.sql("UPDATE cfg.config_key SET description = description WHERE config_key = :k AND :m IS NOT NULL").param("k", "bir.tin").param("m", marker)
                .update();
        var found = 0;
        for (int i = 0; i < 40 && found == 0; i++) {
            Thread.sleep(500);
            found = jdbc.sql("""
                    SELECT COUNT(*) FROM sys.fn_get_audit_file('/var/opt/mssql/data/fas_change_audit*.sqlaudit', DEFAULT, DEFAULT)
                    WHERE action_id = 'UP' AND statement LIKE '%cfg.config_key%'""").query(Integer.class).single();
        }
        assertThat(found).as("the UPDATE of cfg.config_key is in the audit file").isPositive();
    }

    @AfterEach
    void stopAuditing() {
        // the shared test database keeps running other tests: stop recording their changes
        jdbc.sql("IF EXISTS (SELECT 1 FROM sys.database_audit_specifications WHERE name = 'fas_change_audit_spec') "
                + "ALTER DATABASE AUDIT SPECIFICATION fas_change_audit_spec WITH (STATE = OFF)").update();
    }
}
