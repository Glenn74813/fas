package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Check booklets for other tests and the demo. */
public final class CheckTestSupport {

    private final CheckService checks;

    public CheckTestSupport(ApplicationContext ctx) {
        this.checks = ctx.getBean(CheckService.class);
    }

    public void booklet(long preparer, UUID bankAccountId, long first, long last, int digits) {
        Actors.as(preparer, () -> checks.registerBooklet(bankAccountId, first, last, digits));
    }

    public UUID prepare(long preparer, UUID dvId, UUID bankAccountId, java.time.LocalDate date) {
        return Actors.as(preparer, () -> checks.prepare(dvId, bankAccountId, date)).id();
    }

    public void sign(long signatory, UUID checkId, int level) {
        Actors.as(signatory, () -> checks.sign(checkId, level));
    }

    public void release(long officer, UUID checkId, String to) {
        Actors.as(officer, () -> checks.release(checkId, to));
    }
}
