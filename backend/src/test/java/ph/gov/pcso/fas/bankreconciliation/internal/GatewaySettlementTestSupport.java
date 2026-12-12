package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** The gateway settlement reconciliation (TOR 1.21) from tests outside the module. */
public final class GatewaySettlementTestSupport {

    public record Settlement(UUID id, String providerRef, String matchStatus, String matchNote, BigDecimal gross, BigDecimal fee, boolean resolved,
            String resolvedBy) {
    }

    public record Payout(String payoutRef, BigDecimal gross, BigDecimal fee, BigDecimal net, int payments, UUID journalId, String bankRef) {
    }

    private final GatewaySettlements settlements;

    public GatewaySettlementTestSupport(ApplicationContext ctx) {
        this.settlements = ctx.getBean(GatewaySettlements.class);
    }

    public List<Settlement> settlements(long user, String status) {
        return Actors.as(user, () -> settlements.settlements(status)).items().stream().map(GatewaySettlementTestSupport::of).toList();
    }

    public List<Payout> payouts(long user) {
        return Actors.as(user, () -> settlements.payouts()).stream()
                .map(p -> new Payout(p.payoutRef(), p.gross(), p.fee(), p.net(), p.payments(), p.journalId(), p.bankRef())).toList();
    }

    public Settlement resolve(long user, UUID id, String note) {
        return of(Actors.as(user, () -> settlements.resolve(id, note)));
    }

    public int matchBank(long user) {
        return Actors.as(user, () -> settlements.matchBankCredits());
    }

    private static Settlement of(GatewaySettlements.SettlementView s) {
        return new Settlement(s.id(), s.providerRef(), s.matchStatus(), s.matchNote(), s.gross(), s.fee(), s.resolved(), s.resolvedBy());
    }
}
