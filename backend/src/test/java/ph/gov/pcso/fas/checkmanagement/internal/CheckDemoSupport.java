package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Demo portal records for checks: a check cancelled through the treasurer's approval. */
public final class CheckDemoSupport {

    private final ApplicationContext ctx;
    private final CheckService checks;

    public CheckDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.checks = ctx.getBean(CheckService.class);
    }

    /** The preparer asks to cancel the check; when {@code treasurer} is given, the cancellation is approved. */
    public void cancel(long preparer, Long treasurer, UUID checkId, String reason) {
        Actors.as(preparer, () -> checks.requestCancel(checkId, reason));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, checkId, treasurer);
        }
    }

    /** As {@link #cancel}, as a SPOILED, RETURNED or CANCELLED check (TOR 10.1.14(6)). */
    public void cancel(long preparer, Long treasurer, UUID checkId, String reason, String kind) {
        Actors.as(preparer, () -> checks.requestCancel(checkId, reason, kind));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, checkId, treasurer);
        }
    }

    /** The preparer reports a released check lost; the treasurer approves taking it off the bank balance. */
    public void lost(long preparer, long treasurer, UUID checkId, String reason) {
        Actors.as(preparer, () -> checks.requestLost(checkId, reason));
        new WorkflowFixtures(ctx).approve(CheckService.STALE_WORKFLOW, checkId, treasurer);
    }

    /** A replacement for a stale or lost check; returns the new check's ID. */
    public UUID replace(long preparer, UUID checkId, String reason) {
        return Actors.as(preparer, () -> checks.replace(checkId, null, reason)).id();
    }
}
