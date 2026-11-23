package ph.gov.pcso.fas.support;

import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Base for tests that need the real database. Runs against Microsoft SQL Server (MP §3.3: no substitute database,
 * including in tests). The image is SQL Server 2025, the most recent version (TOR 27.1.3); its Developer edition
 * has the Enterprise feature set.
 *
 * <p>One container is shared by every integration test class in the JVM (started once, removed by Testcontainers
 * when the JVM exits), so the Spring context is cached across classes too. Tests therefore create their own uniquely
 * named data instead of assuming an empty database.
 *
 * <p>Without Docker these tests are reported as skipped, never silently replaced by another database.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
public abstract class SqlServerIntegrationTest {

    public static final String IMAGE = "mcr.microsoft.com/mssql/server:2025-CU9-GDR1-ubuntu-24.04";

    /** Started once per JVM, with fresh-container retries (see {@link WatchedSqlServer}). */
    @ServiceConnection
    static final MSSQLServerContainer<?> SQL_SERVER = DockerClientFactory.instance().isDockerAvailable()
            ? WatchedSqlServer.startWithRetries(5) : new WatchedSqlServer();
}
