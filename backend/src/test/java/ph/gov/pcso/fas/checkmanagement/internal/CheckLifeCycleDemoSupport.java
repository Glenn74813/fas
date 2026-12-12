package ph.gov.pcso.fas.checkmanagement.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Demo portal records for the check's life cycle and tags (increment 92). */
public final class CheckLifeCycleDemoSupport {

    private final ApplicationContext ctx;
    private final CheckService checks;
    private final CheckTagging tagging;

    public CheckLifeCycleDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.checks = ctx.getBean(CheckService.class);
        this.tagging = ctx.getBean(CheckTagging.class);
    }

    /** Releases an available check with the receiver's ID and, if given, the payee's official receipt. */
    public void release(long officer, UUID checkId, String to, String idType, String idNo, String orNo, LocalDate orDate) {
        Actors.as(officer, () -> tagging.release(checkId, new CheckTagging.ReleaseInput(to, idType, idNo, null, orNo, orNo == null ? null : orDate)));
    }

    public void onHand(long officer, List<UUID> checkIds, String custodian, String place) {
        Actors.as(officer, () -> tagging.onHand(checkIds, custodian, place, null));
    }

    /** Tags a released check stale; when {@code treasurer} is given the tagging (and its JEV) is approved. */
    public void stale(long preparer, Long treasurer, UUID checkId, String reason) {
        Actors.as(preparer, () -> checks.requestStale(checkId, reason));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(CheckService.STALE_WORKFLOW, checkId, treasurer);
        }
    }

    /** Reports the released checks of a bank account and period; when {@code accountant} is given, accounting receives it. */
    public void report(long officer, Long accountant, UUID bankAccountId, LocalDate from, LocalDate to) {
        var r = Actors.as(officer, () -> tagging.report(bankAccountId, from, to));
        if (accountant != null) {
            Actors.as(accountant, () -> tagging.receive(r.id(), "Agrees with the Report of Checks Issued (demo)"));
        }
    }

    /** Voids the next blank form of the bank account's booklet; when {@code treasurer} is given the voiding is approved. */
    public void voidForm(long preparer, Long treasurer, UUID bankAccountId, String reason) {
        var f = Actors.as(preparer, () -> tagging.voidForm(bankAccountId, reason));
        if (treasurer != null) {
            new WorkflowFixtures(ctx).approve(CheckTagging.FORM_VOID_WORKFLOW, f.id(), treasurer);
        }
    }
}
