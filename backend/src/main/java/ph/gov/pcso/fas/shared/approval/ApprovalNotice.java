package ph.gov.pcso.fas.shared.approval;

import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Events for approvals kept outside the workflow engine's task list (maker-checker records such as a routing, a holiday,
 * a valuation or a retention rule): publish them with Spring's {@code ApplicationEventPublisher} inside the business
 * transaction, and the notifications module tells the approvers and, after the decision, the preparer (TOR 8.1). Keep
 * {@code what} free of sensitive data; the link opens the FAS page where permissions apply.
 */
public final class ApprovalNotice {

    private ApprovalNotice() {
    }

    /** {@code what} waits for a decision by the holders of {@code approverPermission} in {@code scope}; the preparer is not told. */
    public record Awaiting(String what, String approverPermission, AccessGuard.Scope scope, long preparerUserId, String link) {
    }

    /** {@code what} was approved or rejected by {@code deciderUserId}; the preparer is told, with the reason. */
    public record Decided(String what, boolean approved, String reason, long preparerUserId, long deciderUserId, String link) {
    }
}
