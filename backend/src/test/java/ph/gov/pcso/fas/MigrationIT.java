package ph.gov.pcso.fas;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** The Flyway history applies cleanly to an empty SQL Server and seeds only TOR-sourced reference data. */
@Tag("MP-3.1-05")
@Tag("MP-3.3-01")
class MigrationIT extends SqlServerIntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    void allMigrationsApplied() {
        var failed = jdbc.sql("SELECT COUNT(*) FROM dbo.flyway_schema_history WHERE success = 0").query(Integer.class).single();
        var applied = jdbc.sql("SELECT COUNT(*) FROM dbo.flyway_schema_history WHERE success = 1").query(Integer.class).single();
        assertThat(failed).isZero();
        assertThat(applied).isGreaterThanOrEqualTo(5);
    }

    @Test
    void runsOnSqlServer() {
        var edition = jdbc.sql("SELECT CAST(SERVERPROPERTY('ProductVersion') AS NVARCHAR(50))").query(String.class).single();
        assertThat(edition).startsWith("17."); // SQL Server 2025
    }

    @Test
    void seedsTheThreeTorFundsAndNoInventedOnes() {
        var funds = jdbc.sql("SELECT code FROM org.fund ORDER BY code").query(String.class).list();
        assertThat(funds).containsExactly("CHARITY", "OPERATING", "PRIZE");
    }

    @Test
    void auditChainStartsAtGenesis() {
        var seq = jdbc.sql("SELECT last_seq FROM aud.audit_chain_head WHERE id = 1").query(Long.class).single();
        assertThat(seq).isGreaterThanOrEqualTo(0);
    }
}
