package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Transfer limits and refused transfers (TOR 1.20) from tests outside the module (the demo portal). */
public final class TransferControlsTestSupport {

    private final ApplicationContext ctx;

    public TransferControlsTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Proposes a limit for one bank account and, with {@code approver}, approves it; returns its ID. */
    public UUID accountLimit(long proposer, Long approver, String accountCode, String perTransaction, String daily, List<String> allowed,
            LocalTime cutoff, LocalDate from, String reason) {
        var account = ctx.getBean(BankAccountRepository.class).findByCode(accountCode).orElseThrow().getPublicId();
        var v = Actors.as(proposer, () -> ctx.getBean(TransferLimits.class).propose(new TransferLimits.LimitInput("ACCOUNT", account, null,
                perTransaction == null ? null : new BigDecimal(perTransaction), daily == null ? null : new BigDecimal(daily), allowed, cutoff, from,
                reason)));
        if (approver != null) {
            new WorkflowFixtures(ctx).approve(TransferLimits.WORKFLOW, v.id(), approver);
        }
        return v.id();
    }

    /** Requests a fund transfer expected to be refused; returns the rule it broke (the refusal is in the exception log). */
    public String refusedTransfer(long requester, String fromCode, String toCode, String amount, LocalDate date, String reason) {
        var banks = ctx.getBean(BankAccountRepository.class);
        var from = banks.findByCode(fromCode).orElseThrow().getPublicId();
        var to = banks.findByCode(toCode).orElseThrow().getPublicId();
        try {
            Actors.as(requester, () -> ctx.getBean(FundTransferService.class).request(new FundTransferService.TransferInput(from, to, new BigDecimal(amount),
                    date, null, reason)));
        } catch (DomainException e) {
            return e.code();
        }
        throw new IllegalStateException("The transfer was not refused");
    }

    /** Resolves a logged refusal with a note. */
    public void resolve(long user, String ruleCode, String fromCode, String note) {
        var limits = ctx.getBean(TransferLimits.class);
        var x = Actors.as(user, () -> limits.exceptions(new TransferLimits.Filter("OPEN", null, null, null, ruleCode, fromCode))).items().get(0);
        Actors.as(user, () -> limits.resolve(x.id(), note));
    }
}
