package ph.gov.pcso.fas.operations.internal;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The error log (TOR 27.4.4, 27.5.5): every unexpected failure of a request or a background job, with who and where
 * from, the component, the stack trace and what the system did. Errors and critical errors alert the system
 * administrators (TOR 27.5.6), once per error code and source per quiet period.
 */
@Service
class ErrorLog implements ErrorRecorder {

    static final String MANAGE = "ops:error:manage";
    private static final Logger log = LoggerFactory.getLogger(ErrorLog.class);
    private static final int MAX_STACK = 32_000;

    private final JdbcClient jdbc;
    private final AfterCommit afterCommit;
    private final Alerts alerts;
    private final BusinessClock clock;
    private final String environment;

    ErrorLog(JdbcClient jdbc, AfterCommit afterCommit, Alerts alerts, BusinessClock clock, Environment env, ObjectProvider<BuildProperties> build) {
        this.jdbc = jdbc;
        this.afterCommit = afterCommit;
        this.alerts = alerts;
        this.clock = clock;
        this.environment = environment(env, build.getIfAvailable());
    }

    @Override
    public void record(Failure f) {
        try {
            var ctx = RequestContext.current();
            var id = UUID.randomUUID();
            var at = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
            var severity = f.severity() == null ? Severity.ERROR : f.severity();
            var message = cut(f.message() == null || f.message().isBlank() ? "(no message)" : f.message(), 2000);
            var stack = f.error() == null ? null : cut(stackTrace(f.error()), MAX_STACK);
            afterCommit.run("Error log write", () -> {
                jdbc.sql("""
                        INSERT INTO ops.error_log (public_id, occurred_at, severity, error_code, error_type, message, source, stack_trace,
                            affected_resource, environment, correlation_id, user_id, user_name, session_ref, client_ip, action_taken, status, row_version)
                        VALUES (:id, :at, :sev, :code, :type, :msg, :src, :stack, :res, :env, :corr, :uid, :uname, :sess, :ip, :action, 'OPEN', 0)
                        """).param("id", id).param("at", at).param("sev", severity.name()).param("code", cut(f.code(), 60))
                        .param("type", f.error() == null ? null : cut(f.error().getClass().getName(), 200)).param("msg", message)
                        .param("src", cut(f.source() == null ? "unknown" : f.source(), 300)).param("stack", stack).param("res", cut(f.resource(), 500))
                        .param("env", environment).param("corr", ctx.correlationId()).param("uid", ctx.actorUserId()).param("uname", cut(ctx.actorName(), 200))
                        .param("sess", ctx.sessionRef()).param("ip", ctx.clientIp())
                        .param("action", cut(f.actionTaken() == null ? "Logged" : f.actionTaken(), 500)).update();
                if (severity != Severity.WARNING && alerts.due("error:" + f.code() + ":" + f.source())) {
                    alerts.send(MANAGE, "SYSTEM", (severity == Severity.CRITICAL ? "Critical error: " : "Error: ") + f.code() + " in " + f.source(),
                            "An error was logged at " + at + " UTC (correlation ID " + ctx.correlationId() + "). Further errors of this kind in the "
                                    + "next minutes are logged without another alert.", "/operations?tab=errors");
                }
            });
        } catch (RuntimeException e) {
            log.error("Could not record error {} from {}", f.code(), f.source(), e);
        }
    }

    static String environment(Environment env, BuildProperties build) {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown";
        }
        var profiles = env.getActiveProfiles().length == 0 ? "default" : String.join(",", Arrays.asList(env.getActiveProfiles()));
        return cut("FAS " + (build == null ? "dev" : build.getVersion()) + "; host " + host + "; profiles " + profiles + "; Java "
                + System.getProperty("java.version"), 500);
    }

    static String stackTrace(Throwable t) {
        var w = new StringWriter();
        t.printStackTrace(new PrintWriter(w));
        return w.toString();
    }

    static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
