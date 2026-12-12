package ph.gov.pcso.fas.integration.internal;

import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.shared.context.RequestContext;

/** Runs the outbox relay once, as its scheduled job does (for tests and the demo, where the schedule is off or too slow). */
public final class OutboxRelaySupport {

    private OutboxRelaySupport() {
    }

    /** Delivers the messages due now; returns how many were claimed. */
    public static int relayOnce(ApplicationContext ctx) {
        var previous = RequestContext.current();
        RequestContext.set(RequestContext.system("outbox-relay"));
        try {
            return ctx.getBean(OutboxRelay.class).relay();
        } finally {
            RequestContext.set(previous);
        }
    }
}
