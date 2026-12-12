package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Online payments through the simulated gateway (TOR 1.21) from tests outside the module (the demo portal). */
public final class GatewayDemoSupport {

    public record Link(UUID id, String providerRef, BigDecimal amount, String status) {
    }

    private final ApplicationContext ctx;
    private final OnlinePayments online;
    private final SimulatedGateway gateway;

    public GatewayDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.online = ctx.getBean(OnlinePayments.class);
        this.gateway = ctx.getBean(SimulatedGateway.class);
    }

    /** A payment link for the bill, paid at the gateway for {@code paid} (null: the full amount) and called back from the gateway's address. */
    public Link paid(long officer, UUID bill, BigDecimal paid) {
        var link = Actors.as(officer, () -> online.create(bill, "SIMULATED"));
        gateway.pay(link.providerRef(), paid == null ? link.amount() : paid);
        var cb = gateway.callback(link.providerRef());
        online.callback("SIMULATED", cb.getValue(), cb.getKey(), "127.0.0.1");
        var now = Actors.as(officer, () -> online.forBill(bill)).stream().filter(l -> l.id().equals(link.id())).findFirst().orElseThrow();
        return new Link(now.id(), now.providerRef(), now.amount(), now.status());
    }

    /** A genuine callback sent from an address not on the gateway's allow-list: refused and kept. */
    public boolean callbackFrom(String providerRef, String remoteAddress) {
        var cb = gateway.callback(providerRef);
        return online.callback("SIMULATED", cb.getValue(), cb.getKey(), remoteAddress);
    }

    /** Requests a resolution (ACCEPT, REFUND, WRITE_OFF, VOID) and, with {@code approver}, approves it. */
    public void resolve(long officer, Long approver, UUID link, String action, String reason) {
        Actors.as(officer, () -> online.resolve(link, action, reason));
        if (approver != null) {
            var id = ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class).sql("""
                    SELECT a.public_id FROM bill.gateway_action a JOIN bill.payment_intent i ON i.id = a.intent_id
                    WHERE i.public_id = :id AND a.status = 'PENDING'""").param("id", link).query(UUID.class).single();
            new WorkflowFixtures(ctx).approve(OnlinePayments.RESOLUTION_WORKFLOW, id, approver);
        }
    }
}
