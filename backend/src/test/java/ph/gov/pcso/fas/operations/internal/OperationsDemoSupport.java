package ph.gov.pcso.fas.operations.internal;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.support.Actors;

/** The error log and legal holds for the demo portal, handled through the services as the administrators would (synthetic). */
public final class OperationsDemoSupport {

    private final ApplicationContext ctx;

    public OperationsDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** The newest logged error with this code. */
    public UUID error(String code) {
        return ctx.getBean(JdbcClient.class).sql("SELECT TOP 1 public_id FROM ops.error_log WHERE error_code = :c ORDER BY id DESC").param("c", code)
                .query(UUID.class).single();
    }

    public void acknowledge(long admin, UUID error) {
        Actors.as(admin, () -> ctx.getBean(OperationsLogs.class).handle(error, "acknowledge", null));
    }

    public void resolve(long admin, UUID error, String resolution) {
        Actors.as(admin, () -> ctx.getBean(OperationsLogs.class).handle(error, "resolve", resolution));
    }

    /** Places a legal hold on a family of records (or one record when {@code recordRef} is given); its ID. */
    public UUID hold(long actor, String family, String recordRef, String reason, String authority) {
        return Actors.as(actor, () -> ctx.getBean(RetentionService.class).place(family, recordRef, reason, authority)).id();
    }

    /** Releases a hold; it must be someone other than the person who placed it. */
    public void release(long actor, UUID hold, String reason) {
        Actors.as(actor, () -> ctx.getBean(RetentionService.class).release(hold, reason));
    }
}
