package ph.gov.pcso.fas.bankreconciliation.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Demo portal records for bank reconciliation: statement lines matched to the books, and reconciliations kept and reviewed. */
public final class ReconDemoSupport {

    private final ApplicationContext ctx;
    private final ReconService recon;

    public ReconDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.recon = ctx.getBean(ReconService.class);
    }

    /** Marks the statement line with this bank reference as booked, with a note of where. */
    public void booked(long reconciler, UUID bankAccount, String bankRef, String note) {
        var line = Actors.as(reconciler, () -> recon.lines(bankAccount, null, null, null)).stream().filter(l -> bankRef.equals(l.bankRef()))
                .findFirst().orElseThrow(() -> new IllegalStateException("No statement line " + bankRef));
        Actors.as(reconciler, () -> recon.match(line.id(), "BOOKED", null, note));
    }

    /** Keeps the reconciliation as of {@code asOf}; when {@code reviewer} is given, it is approved. Returns its ID. */
    public UUID reconciliation(long reconciler, Long reviewer, UUID bankAccount, LocalDate asOf, String explanation) {
        var kept = Actors.as(reconciler, () -> recon.submit(bankAccount, asOf, explanation));
        if (reviewer != null) {
            new WorkflowFixtures(ctx).approve(ReconRecords.WORKFLOW, kept.id(), reviewer);
        }
        return kept.id();
    }
}
