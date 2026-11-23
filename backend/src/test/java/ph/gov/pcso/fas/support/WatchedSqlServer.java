package ph.gov.pcso.fas.support;

import java.time.Duration;
import java.util.Properties;
import org.slf4j.LoggerFactory;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * SQL Server for tests and the local portal. SQL Server 2025 sometimes crashes or stalls at startup on this host's
 * Linux kernel (RK-T08), and Testcontainers' own retry reuses the dead container and can hang. This container stops
 * waiting as soon as it has exited, and {@link #startWithRetries} starts a fresh one each time.
 */
public final class WatchedSqlServer extends MSSQLServerContainer<WatchedSqlServer> {

    public WatchedSqlServer() {
        super(DockerImageName.parse(SqlServerIntegrationTest.IMAGE).asCompatibleSubstituteFor("mcr.microsoft.com/mssql/server"));
        acceptLicense();
        // Throw-away container with a self-signed certificate.
        withUrlParam("encrypt", "false");
        withUrlParam("trustServerCertificate", "true");
    }

    public static WatchedSqlServer startWithRetries(int attempts) {
        RuntimeException last = null;
        for (int i = 1; i <= attempts; i++) {
            var c = new WatchedSqlServer();
            try {
                c.start();
                return c;
            } catch (RuntimeException e) {
                last = e;
                LoggerFactory.getLogger(WatchedSqlServer.class).warn("SQL Server start attempt {} failed: {}", i, e.getMessage());
                c.stop();
            }
        }
        throw last;
    }

    @Override
    protected void waitUntilContainerStarted() {
        var deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        String lastError = null;
        while (System.nanoTime() < deadline) {
            if (!isRunning()) {
                throw new IllegalStateException("SQL Server container exited during startup");
            }
            var props = new Properties();
            props.setProperty("user", getUsername());
            props.setProperty("password", getPassword());
            props.setProperty("loginTimeout", "5");
            try (var conn = new com.microsoft.sqlserver.jdbc.SQLServerDriver().connect(getJdbcUrl(), props)) {
                if (conn != null && conn.isValid(5)) {
                    return;
                }
            } catch (java.sql.SQLException notYet) {
                lastError = notYet.getMessage();
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("SQL Server did not accept logins within 120 s: " + lastError);
    }
}
