package ph.gov.pcso.fas.budget.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Budget proposals for other modules' tests and the demo portal. */
public final class BudgetTestSupport {

    private final ApplicationContext ctx;

    public BudgetTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** An approved OPERATING-fund proposal of one office; each line is "KIND|account|phasing|annual". */
    public UUID approvedProposal(long officer, long approver, int year, String title, UUID office, List<String> lines) {
        var proposals = ctx.getBean(BudgetProposalService.class);
        var in = new BudgetProposalService.ProposalInput(year, title, null, lines.stream().map(l -> l.split("\\|")).map(p ->
                new BudgetProposalService.LineInput(p[0], "OPERATING", office, p[1], p[2], new BigDecimal(p[3]), null, "Demo / test basis")).toList());
        var p = Actors.as(officer, () -> proposals.create(in));
        Actors.as(officer, () -> proposals.submit(p.id()));
        new WorkflowFixtures(ctx).approve(BudgetProposalService.WORKFLOW, p.id(), approver);
        return p.id();
    }
}
