package ph.gov.pcso.fas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The deployment's database roles (TOR 27.6.4), applied to the migrated database and exercised through logins created
 * for this test only (random synthetic passwords): the application cannot change the append-only logs or the schema,
 * reporting can only read business data, and auditors only the logs.
 */
@Tag("TOR-27.6.4")
class DatabaseRolesIT extends SqlServerIntegrationTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    DataSource dataSource;

    @Test
    void eachRoleHasOnlyWhatItNeeds() throws Exception {
        var script = Files.readString(Path.of("deploy/sql/database-roles.sql"));
        // twice: it is idempotent
        for (int run = 0; run < 2; run++) {
            for (var batch : script.split("(?m)^GO\\s*$")) {
                if (!batch.isBlank()) {
                    jdbc.sql(batch).update();
                }
            }
        }
        String database;
        try (var c = dataSource.getConnection()) {
            database = c.getCatalog();
            url = c.getMetaData().getURL();
        }
        var app = login("fas_app", database);
        var reader = login("fas_readonly", database);
        var auditor = login("fas_auditor", database);

        try (var c = connect(app, database)) {
            assertThat(count(c, "SELECT COUNT(*) FROM iam.role")).isPositive();
            assertThat(count(c, "SELECT COUNT(*) FROM aud.audit_event")).isNotNegative();
            assertThat(count(c, "SELECT COUNT(*) FROM dbo.SPRING_SESSION")).isNotNegative();
            exec(c, "UPDATE cfg.config_key SET description = description WHERE 1 = 0");
            assertThatThrownBy(() -> exec(c, "DELETE FROM aud.audit_event WHERE 1 = 0")).hasMessageContaining("DELETE permission was denied");
            assertThatThrownBy(() -> exec(c, "UPDATE ops.transaction_log SET status = status WHERE 1 = 0")).hasMessageContaining("UPDATE permission was denied");
            assertThatThrownBy(() -> exec(c, "CREATE TABLE cfg.intruder (id INT)")).hasMessageContaining("CREATE TABLE permission denied");
            assertThatThrownBy(() -> exec(c, "DROP TABLE iam.role")).isInstanceOf(SQLException.class);
        }
        try (var c = connect(reader, database)) {
            assertThat(count(c, "SELECT COUNT(*) FROM acct.fiscal_year")).isNotNegative();
            assertThatThrownBy(() -> exec(c, "UPDATE cfg.config_key SET description = description WHERE 1 = 0")).hasMessageContaining("permission was denied");
            assertThatThrownBy(() -> count(c, "SELECT COUNT(*) FROM dbo.SPRING_SESSION")).hasMessageContaining("permission was denied");
            assertThatThrownBy(() -> count(c, "SELECT COUNT(*) FROM aud.audit_event")).hasMessageContaining("permission was denied");
        }
        try (var c = connect(auditor, database)) {
            assertThat(count(c, "SELECT COUNT(*) FROM aud.audit_event")).isNotNegative();
            assertThat(count(c, "SELECT COUNT(*) FROM ops.error_log")).isNotNegative();
            assertThatThrownBy(() -> count(c, "SELECT COUNT(*) FROM acct.journal")).hasMessageContaining("permission was denied");
            assertThatThrownBy(() -> exec(c, "DELETE FROM ops.error_log WHERE 1 = 0")).hasMessageContaining("permission was denied");
        }
    }

    record Login(String name, String password) {
    }

    /** A login and user in the role, with a random password that exists only for this run. */
    private Login login(String role, String database) {
        var name = "it_" + role + "_" + Long.toHexString(System.nanoTime());
        var password = "Aa1!" + UUID.randomUUID();
        jdbc.sql("CREATE LOGIN " + name + " WITH PASSWORD = '" + password + "', CHECK_POLICY = OFF, DEFAULT_DATABASE = [" + database + "]").update();
        jdbc.sql("CREATE USER " + name + " FOR LOGIN " + name).update();
        jdbc.sql("ALTER ROLE " + role + " ADD MEMBER " + name).update();
        return new Login(name, password);
    }

    private String url;

    private Connection connect(Login l, String database) throws SQLException {
        var props = new Properties();
        props.put("user", l.name());
        props.put("password", l.password());
        return DriverManager.getConnection(url + ";databaseName=" + database, props);
    }

    private static long count(Connection c, String sql) throws SQLException {
        try (var s = c.createStatement(); var rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void exec(Connection c, String sql) throws SQLException {
        try (var s = c.createStatement()) {
            s.execute(sql);
        }
    }
}
