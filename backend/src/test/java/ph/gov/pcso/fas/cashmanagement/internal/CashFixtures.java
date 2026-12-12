package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Test and demo data for cash management: bank accounts opened through the real approval. */
public final class CashFixtures {

    private final ApplicationContext ctx;

    public CashFixtures(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    public void bankAccount(long requester, long approver, String code, String bank, String number, String fund, UUID unit,
            String glAccount) {
        var banks = ctx.getBean(BankAccountService.class);
        var r = Actors.as(requester, () -> banks.requestOpen(new BankAccountService.Spec(code, bank, null, "PCSO " + code, number,
                "CURRENT", fund, unit, glAccount), "demo / test fixture"));
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, r.id(), approver);
    }

    /** A foreign-currency deposit account (TOR 1.14), opened through the same approval. */
    public void bankAccount(long requester, long approver, String code, String bank, String number, String fund, UUID unit,
            String glAccount, String currency) {
        var banks = ctx.getBean(BankAccountService.class);
        var r = Actors.as(requester, () -> banks.requestOpen(new BankAccountService.Spec(code, bank, null, "PCSO " + code, number,
                "CURRENT", fund, unit, glAccount, currency), "demo / test fixture"));
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, r.id(), approver);
    }
}
