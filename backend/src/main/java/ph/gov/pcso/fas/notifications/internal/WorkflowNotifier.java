package ph.gov.pcso.fas.notifications.internal;

import java.util.List;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Tells approvers about work waiting for them (TOR 8.1) and initiators about outcomes. Runs in the workflow's
 * transaction, so notices exist only if the workflow step commits. People who cannot act on the task (initiator,
 * excluded users, earlier approvers) are not notified.
 */
@Component
class WorkflowNotifier {

    static final String TASK_PENDING = "TASK_PENDING";
    static final String TASK_ESCALATED = "TASK_ESCALATED";
    static final String WORKFLOW_OUTCOME = "WORKFLOW_OUTCOME";

    private final NotificationApi notifications;
    private final UserDirectory users;

    WorkflowNotifier(NotificationApi notifications, UserDirectory users) {
        this.notifications = notifications;
        this.users = users;
    }

    private static final java.time.format.DateTimeFormatter WHEN = java.time.format.DateTimeFormatter
            .ofPattern("MMMM d, yyyy, h:mm a", java.util.Locale.ENGLISH).withZone(ph.gov.pcso.fas.shared.time.BusinessClock.BUSINESS_ZONE);

    /** A due time as the reader says it, in Philippine time: "October 29, 2026, 11:00 AM". */
    static String manila(java.time.Instant at) {
        return WHEN.format(at);
    }

    @EventListener
    void on(WorkflowEvents.TaskOpened e) {
        var recipients = e.assignedUserId() != null
                ? users.find(e.assignedUserId()).map(List::of).orElse(List.of())
                : users.holders(e.permission(), new AccessGuard.Scope(e.orgUnitId(), e.fundCode()));
        for (var r : recipients) {
            if (!e.ineligibleUserIds().contains(r.id())) {
                notifications.notify(new NotificationApi.Notice(r.id(), TASK_PENDING, "Approval needed: " + e.summary(),
                        "Step \"" + e.stepName() + "\" is waiting for your decision"
                                + (e.dueAt() == null ? "." : ", due " + manila(e.dueAt()) + "."), "/tasks"));
            }
        }
    }

    @EventListener
    void on(WorkflowEvents.TaskEscalated e) {
        for (var r : users.holders(e.permission(), new AccessGuard.Scope(e.orgUnitId(), e.fundCode()))) {
            if (!e.ineligibleUserIds().contains(r.id())) {
                notifications.notify(new NotificationApi.Notice(r.id(), TASK_ESCALATED, "Overdue approval: " + e.summary(),
                        "Step \"" + e.stepName() + "\" passed its due time (" + manila(e.dueAt()) + ") and was escalated to you.",
                        "/tasks"));
            }
        }
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (e.outcome() == WorkflowEvents.Outcome.CANCELLED) {
            return; // the initiator did it themselves
        }
        notifications.notify(new NotificationApi.Notice(e.initiatorUserId(), WORKFLOW_OUTCOME,
                "Your submission was " + e.outcome().name().toLowerCase(),
                (e.reason() == null ? "" : "Comment: " + e.reason()), "/tasks?tab=submissions"));
    }
}
