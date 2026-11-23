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

    /**
     * The instance ended. {@code actorUserId} is who took the final action (the last approver, the rejecter, or the
     * initiator for a cancellation); {@code reason} is their comment.
     */
    public record InstanceCompleted(UUID instanceId, String documentType, String documentRef, Outcome outcome,
            long initiatorUserId, Long actorUserId, String reason) {
    }
}
