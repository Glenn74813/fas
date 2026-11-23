package ph.gov.pcso.fas.budget.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Budget proposals and amendments for the demo portal, through the services as the budget officer enters them (synthetic). */
public final class BudgetDemoSupport {

    public static final String PROPOSAL_WORKFLOW = BudgetProposalService.WORKFLOW;
    public static final String AMENDMENT_WORKFLOW = BudgetService.AMENDMENT_WORKFLOW;
    public static final String OVERRIDE_WORKFLOW = BudgetControl.OVERRIDE_WORKFLOW;

    /** One line of a proposal or amendment, in the OPERATING fund: kind (REVENUE or EXPENSE; ignored for amendments). */
    public record Line(String kind, UUID office, String account, String amount) {
    }

    private final ApplicationContext ctx;

    public BudgetDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** A draft proposal of evenly phased lines; its ID. */
    public UUID proposal(long officer, int year, String title, String basis, List<Line> lines) {
        var service = ctx.getBean(BudgetProposalService.class);
        var in = new BudgetProposalService.ProposalInput(year, title, basis, lines.stream().map(l -> new BudgetProposalService.LineInput(l.kind(),
                "OPERATING", l.office(), l.account(), "EVEN", new BigDecimal(l.amount()), null, "Demo basis: prior-year actuals (synthetic)")).toList());
        return Actors.as(officer, () -> service.create(in)).id();
    }

    public void submitProposal(long officer, UUID proposal) {
        Actors.as(officer, () -> ctx.getBean(BudgetProposalService.class).submit(proposal));
    }

    public void cancelProposal(long officer, UUID proposal, String reason) {
        Actors.as(officer, () -> ctx.getBean(BudgetProposalService.class).cancel(proposal, reason));
    }

    /** Requests an amendment (SUPPLEMENTAL, REDUCTION or REALIGNMENT) of the year's budget; it waits for approval. Its ID. */
    public UUID amendment(long officer, int year, String kind, String reference, String reason, List<Line> lines) {
        var service = ctx.getBean(BudgetService.class);
        return Actors.as(officer, () -> service.requestAmendment(new BudgetService.AmendmentInput(year, kind, reference, reason, lines.stream()
                .map(l -> new BudgetService.AmendmentLineInput("OPERATING", l.office(), l.account(), new BigDecimal(l.amount()))).toList()))).id();
    }
}
