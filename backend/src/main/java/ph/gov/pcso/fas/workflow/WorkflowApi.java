package ph.gov.pcso.fas.workflow;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

/**
 * Configurable approval routing for any document (TOR 1.17, 1.18, 2.1.17, 8.1; MP §15; C §5).
 *
 * <p>Modules start an instance for a document and learn the outcome through {@link WorkflowEvents.InstanceCompleted},
 * which is published synchronously inside the transaction of the final action. A listener that throws (for example
 * because a business rule no longer holds) rolls that action back.
 */
public interface WorkflowApi {

    /**
     * @param documentType workflow definition key, e.g. {@code IAM_ROLE_GRANT}
     * @param documentRef  the document's public ID; at most one running instance per document
     * @param summary      one line shown to approvers
     * @param amount       drives amount-based routing; null when not applicable
     * @param fundCode     drives fund-based routing and approver scope; null when not applicable
     * @param orgUnitId    approver scope (internal org unit ID); null = approvers need system-wide authority
     * @param excludedUserIds people who must not act on this document beyond the initiator (e.g. a grant's grantee)
     */
    record StartRequest(String documentType, String documentRef, String summary, BigDecimal amount, String currency,
            String fundCode, Long orgUnitId, Set<Long> excludedUserIds) {
    }

    /** Starts the active definition version for {@code documentType}; the caller is the initiator. */
    UUID start(StartRequest request);

    /** Withdraws a running instance. Only its initiator may do this; a reason is required. */
    void cancel(UUID instanceId, String reason);

    /** The step of a running approval that waits for a decision now. */
    record OpenStep(int stepNo, String stepName, String approverPermission, int stepCount, java.time.Instant dueAt) {
    }

    /** The open step of the document's running approval; empty when none is running. */
    java.util.Optional<OpenStep> openStep(String documentType, String documentRef);

    /**
     * The module's own approve or reject button: acts on the open task of the document's running approval as the
     * current user, with the same authority, separation-of-duties and audit as the task list (TOR 1.17). Returns the
     * approval's status afterwards ({@code IN_PROGRESS} while further levels remain, or {@code APPROVED},
     * {@code REJECTED}). A rejection needs a reason.
     */
    String decide(String documentType, String documentRef, boolean approve, String comment);

    /**
     * Ends a running approval because the owning module changed, deleted or cancelled the document (no initiator check;
     * publishes {@link WorkflowEvents.InstanceCompleted} with {@code CANCELLED}). Does nothing when none is running.
     */
    void withdraw(String documentType, String documentRef, String reason);

    /**
     * What a notice says about an approval (TOR 8.1): the kind of document by name, its summary, who submitted it, its
     * status and its planned levels.
     */
    record InstanceInfo(UUID instanceId, String documentType, String documentName, String documentRef, String summary,
            long initiatorUserId, String status, java.util.List<Integer> plannedSteps) {
    }

    java.util.Optional<InstanceInfo> instanceInfo(UUID instanceId);

    /** People who may act today for {@code delegatorUserId} on {@code documentType} by delegation. */
    java.util.List<Long> activeDelegatesOf(long delegatorUserId, String documentType);

    /** One approval waiting for a person, for the daily summary of what is waiting. */
    record PendingApproval(UUID taskId, String documentName, String summary, String stepName, java.time.Instant openedAt,
            java.time.Instant dueAt, boolean overdue, boolean asDelegate) {
    }

    /** Everyone who may act on an open task now (directly or as a delegate), with what waits for them. */
    java.util.Map<Long, java.util.List<PendingApproval>> pendingApprovals();
}
