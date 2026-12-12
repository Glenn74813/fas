package ph.gov.pcso.fas.workflow;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Events published by the workflow engine. Listeners filter on {@code documentType}. */
public final class WorkflowEvents {

    private WorkflowEvents() {
    }

    public enum Outcome { APPROVED, REJECTED, RETURNED, CANCELLED }

    /** A task is waiting for anyone holding {@code permission} in scope (or {@code assignedUserId}, if set). */
    public record TaskOpened(UUID taskId, UUID instanceId, String documentType, String documentRef, String summary,
            String stepName, String permission, Long orgUnitId, String fundCode, Long assignedUserId, Instant dueAt,
            Set<Long> ineligibleUserIds) {
    }

    /** A task passed its SLA; {@code permission} is the escalation permission (or the step's own if none). */
    public record TaskEscalated(UUID taskId, UUID instanceId, String documentType, String documentRef, String summary,
            String stepName, String permission, Long orgUnitId, String fundCode, Instant dueAt,
            Set<Long> ineligibleUserIds) {
    }

    /** One level was decided (approved, rejected or returned) by {@code actorUserId}, possibly for {@code onBehalfOf}. */
    public record TaskActed(UUID taskId, UUID instanceId, String documentType, String documentRef, int stepNo, String stepName,
            String approverPermission, Outcome outcome, long actorUserId, Long onBehalfOf, Instant actedAt) {
    }

    /** A share of the task's SLA has passed: its approvers (or the assigned person) are reminded before the due time. */
    public record TaskReminded(UUID taskId, UUID instanceId, String documentType, String documentRef, String summary, String stepName,
            String permission, Long orgUnitId, String fundCode, Long assignedUserId, Instant dueAt, Set<Long> ineligibleUserIds) {
    }

    /**
     * An escalation tier fired: {@code action} is {@code NOTIFY} or {@code REASSIGN}, to the holders of {@code permission}
     * or to {@code userId}; {@code fireNo} counts repeats of the tier.
     */
    public record TaskTierFired(UUID taskId, UUID instanceId, String documentType, String documentRef, String summary, String stepName,
            int tierNo, int fireNo, String action, String permission, Long userId, Long orgUnitId, String fundCode, Instant openedAt,
            Instant dueAt, Set<Long> ineligibleUserIds) {
    }

    /**
     * An open task ended because the initiator cancelled the approval or the document's module withdrew it (TOR 8.1): its
     * approvers (the assigned person, or the holders of {@code permission} and, once escalated, of
     * {@code escalationPermission}) are told it no longer waits for them. {@code byUserId} took the action.
     */
    public record TaskWithdrawn(UUID taskId, UUID instanceId, String documentType, String documentRef, String summary, String stepName,
            String permission, String escalationPermission, Long orgUnitId, String fundCode, Long assignedUserId, Set<Long> ineligibleUserIds,
            long byUserId, String reason) {
    }

    /**
     * An administrator moved an open task (MP §15 reassignment): from {@code fromUserId} (null: the pool of approvers) to
     * {@code toUserId} (null: back to the pool). The new holder also receives {@link TaskOpened}.
     */
    public record TaskReassigned(UUID taskId, UUID instanceId, String documentType, String documentRef, String summary, String stepName,
            Long fromUserId, Long toUserId, long byUserId, String reason) {
    }

    /**
     * The instance ended. {@code actorUserId} is who took the final action (the last approver, the rejecter, or the
     * initiator for a cancellation); {@code reason} is their comment.
     */
    public record InstanceCompleted(UUID instanceId, String documentType, String documentRef, Outcome outcome,
            long initiatorUserId, Long actorUserId, String reason) {
    }
}
