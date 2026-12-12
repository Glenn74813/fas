package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Checks paying foreign-currency vouchers, for tests and the demo (TOR 1.14). */
public final class ForeignCheckSupport {

    /** {@code amount} is the peso book amount; {@code realizedFx} the exchange gain (+) or loss (-) posted with the check. */
    public record Drawn(UUID id, String checkNo, BigDecimal amount, String currency, BigDecimal foreignAmount, BigDecimal rate, BigDecimal realizedFx) {
    }

    private final CheckService checks;

    public ForeignCheckSupport(ApplicationContext ctx) {
        this.checks = ctx.getBean(CheckService.class);
    }

    public Drawn prepare(long preparer, UUID dvId, UUID bankAccountId, LocalDate date, String rate, String rateReason) {
        var v = Actors.as(preparer, () -> checks.prepare(dvId, bankAccountId, date, rate == null ? null : new BigDecimal(rate), rateReason));
        return new Drawn(v.id(), v.checkNo(), v.amount(), v.currency(), v.foreignAmount(), v.fxRate(), v.realizedFx());
    }
}
