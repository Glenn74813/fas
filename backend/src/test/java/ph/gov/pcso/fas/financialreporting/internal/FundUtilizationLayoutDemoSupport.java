package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 102 (CL-017): the fund utilization formats approved as demo statement layouts, so the reports run on an
 * approved format and not on the built-in default. The lines are the default's (RA 1169 Sec. 6 as amended by BP 42 and
 * the Revised Chart of Accounts for Government Corporations), proposed by {@code proposer} and approved by {@code approver}.
 */
public final class FundUtilizationLayoutDemoSupport {

    private final ApplicationContext ctx;

    public FundUtilizationLayoutDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Proposes and approves FUND_UTIL_PRIZE, FUND_UTIL_CHARITY and FUND_UTIL_OPERATING effective {@code from}. */
    public void approveAll(long proposer, long approver, LocalDate from) {
        var statements = ctx.getBean(StatementService.class);
        var shares = new String[][] {{"PRIZE", "0.55"}, {"CHARITY", "0.30"}, {"OPERATING", "0.15"}};
        for (var s : shares) {
            var code = FundUtilization.code(s[0]);
            if (statements.approvedLayout(code, from).isPresent()) {
                continue;
            }
            var v = Actors.as(proposer, () -> statements.propose(new StatementService.LayoutInput(code, FundUtilization.name(s[0]) + " (demo format)",
                    "ACTIVITY", from, FundUtilization.defaultLines(s[0], new BigDecimal(s[1])),
                    "Demo format approved in place of PCSO's own (CL-017); PCSO may replace it with a later version (demo)")));
            new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), approver);
        }
    }
}
