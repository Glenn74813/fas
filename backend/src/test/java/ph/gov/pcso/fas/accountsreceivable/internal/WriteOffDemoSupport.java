package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.documents.internal.SupportingDocumentsTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;

/**
 * Write-off requests under the write-off policy for the demo portal (Increment 160, {@code localportal.WriteOffPolicyDemo}),
 * each action as the given user through the module's services; approvals are given by the caller through the workflow.
 */
public final class WriteOffDemoSupport {

    public static final String WORKFLOW = WriteOffRequestService.WORKFLOW;
    public static final String RECOVERY_WORKFLOW = WriteOffRequestService.RECOVERY_WORKFLOW;
    public static final String POLICY_KEY = ArSettings.WRITE_OFF_POLICY;
    public static final String PLACEHOLDER = WriteOffPolicy.PLACEHOLDER;

    /** One receivable of a debtor other than an agent. */
    public record Line(String reference, String description, String fund, String account, LocalDate incurredOn, LocalDate lastMovementOn, String amount) {
    }

    private final WriteOffRequestService service;
    private final SupportingDocumentsTestSupport documents;

    public WriteOffDemoSupport(ApplicationContext ctx) {
        this.service = ctx.getBean(WriteOffRequestService.class);
        this.documents = new SupportingDocumentsTestSupport(ctx);
    }

    /** Drafts a request for a debtor other than an agent; returns its ID. */
    public UUID draft(long actor, String debtorType, String ref, String name, UUID office, String ground, String reason, List<Line> lines) {
        return Actors.as(actor, () -> service.create(new WriteOffRequestService.RequestInput(debtorType, null, ref, name, office, ground, reason,
                lines.stream().map(l -> new WriteOffRequestService.LineInput(l.reference(), l.description(), l.fund(), l.account(), l.incurredOn(),
                        l.lastMovementOn(), new BigDecimal(l.amount()))).toList()))).id();
    }

    public void file(long actor, UUID request, String... kinds) {
        for (var k : kinds) {
            documents.attach(actor, WriteOffRequestDocuments.OWNER, request.toString(), k);
        }
    }

    /** Submits; returns null when submitted, or the refusal's message when the request does not meet the policy yet. */
    public String submit(long actor, UUID request) {
        try {
            Actors.as(actor, () -> service.submit(request));
            return null;
        } catch (Errors.RuleViolation e) {
            return e.getMessage();
        }
    }

    public String status(long actor, UUID request) {
        return Actors.as(actor, () -> service.get(request)).status();
    }

    public void coaDecision(long actor, UUID request, boolean approved, String reference, LocalDate on, String note) {
        Actors.as(actor, () -> service.externalDecision(request, approved, reference, on, note));
    }

    /** Records a recovery; returns its ID (the workflow document reference). */
    public UUID recover(long actor, UUID request, String amount, LocalDate on, String receipt, String note) {
        return Actors.as(actor, () -> service.requestRecovery(request, new BigDecimal(amount), on, receipt, note)).id();
    }
}
