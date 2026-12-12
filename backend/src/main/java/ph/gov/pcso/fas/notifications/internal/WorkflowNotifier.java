package ph.gov.pcso.fas.notifications.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.approval.ApprovalNotice;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Tells approvers about work waiting for them (TOR 8.1) and initiators about progress and outcomes. Runs in the workflow's
 * transaction, so notices exist only if the workflow step commits. People who cannot act on the task (initiator,
 * excluded users, earlier approvers) are not notified; the active delegates of those who can are, as delegates. Each
 * notice links to the task itself, and any SMS is charged to the office of the document (TOR 8.2).
 */
@Component
class WorkflowNotifier {

    static final String TASK_PENDING = NoticeKinds.TASK_PENDING;
    static final String TASK_ESCALATED = NoticeKinds.TASK_ESCALATED;
    static final String TASK_REMINDER = NoticeKinds.TASK_REMINDER;
    static final String WORKFLOW_OUTCOME = NoticeKinds.WORKFLOW_OUTCOME;

    private final NotificationApi notifications;
    private final UserDirectory users;
    private final WorkflowApi workflow;

    WorkflowNotifier(NotificationApi notifications, UserDirectory users, WorkflowApi workflow) {
        this.notifications = notifications;
        this.users = users;
        this.workflow = workflow;
    }

    private static final java.time.format.DateTimeFormatter WHEN = java.time.format.DateTimeFormatter
            .ofPattern("MMMM d, yyyy, h:mm a", java.util.Locale.ENGLISH).withZone(ph.gov.pcso.fas.shared.time.BusinessClock.BUSINESS_ZONE);

    /** A due time as the reader says it, in Philippine time: "October 29, 2026, 11:00 AM". */
    static String manila(java.time.Instant at) {
        return WHEN.format(at);
    }

    static String taskLink(java.util.UUID taskId) {
        return "/tasks?task=" + taskId;
    }

    /**
     * The people to tell: the assigned person, or the holders of the permission in scope; then the active delegates of
     * each for this kind of document. Value: the person they act for, or null when they act in their own right.
     */
    private Map<Long, Long> recipients(Long assignedUserId, String permission, Long orgUnitId, String fundCode, String documentType, Set<Long> ineligible) {
        var direct = assignedUserId != null
                ? users.find(assignedUserId).map(List::of).orElse(List.of())
                : users.holders(permission, new AccessGuard.Scope(orgUnitId, fundCode));
        var out = new LinkedHashMap<Long, Long>();
        for (var r : direct) {
            if (!ineligible.contains(r.id())) {
                out.put(r.id(), null);
            }
        }
        for (var r : direct) {
            if (ineligible.contains(r.id())) {
                continue;
            }
            for (long d : workflow.activeDelegatesOf(r.id(), documentType)) {
                if (!ineligible.contains(d) && !out.containsKey(d)) {
                    out.put(d, r.id());
                }
            }
        }
        return out;
    }

    private String asDelegate(Long forUser) {
        return forUser == null ? "" : " You may act on it as delegate of " + users.find(forUser).map(UserDirectory.UserRef::displayName).orElse("another approver") + ".";
    }

    private String documentName(java.util.UUID instanceId) {
        return workflow.instanceInfo(instanceId).map(WorkflowApi.InstanceInfo::documentName).orElse("Document");
    }

    @EventListener
    void on(WorkflowEvents.TaskOpened e) {
        var doc = documentName(e.instanceId());
        recipients(e.assignedUserId(), e.permission(), e.orgUnitId(), e.fundCode(), e.documentType(), e.ineligibleUserIds()).forEach((r, forUser) ->
                notifications.notify(new NotificationApi.Notice(r, TASK_PENDING, "Approval needed: " + e.summary(),
                        doc + ": step \"" + e.stepName() + "\" is waiting for your decision"
                                + (e.dueAt() == null ? "." : ", due " + manila(e.dueAt()) + ".") + asDelegate(forUser), taskLink(e.taskId())),
                        e.orgUnitId()));
    }

    @EventListener
    void on(WorkflowEvents.TaskEscalated e) {
        var doc = documentName(e.instanceId());
        recipients(null, e.permission(), e.orgUnitId(), e.fundCode(), e.documentType(), e.ineligibleUserIds()).forEach((r, forUser) ->
                notifications.notify(new NotificationApi.Notice(r, TASK_ESCALATED, "Overdue approval: " + e.summary(),
                        doc + ": step \"" + e.stepName() + "\" passed its due time (" + manila(e.dueAt()) + ") and was escalated to you." + asDelegate(forUser),
                        taskLink(e.taskId())), e.orgUnitId()));
    }

    @EventListener
    void on(WorkflowEvents.TaskReminded e) {
        var doc = documentName(e.instanceId());
        recipients(e.assignedUserId(), e.permission(), e.orgUnitId(), e.fundCode(), e.documentType(), e.ineligibleUserIds()).forEach((r, forUser) ->
                notifications.notify(new NotificationApi.Notice(r, TASK_REMINDER, "Reminder: approval due soon: " + e.summary(),
                        doc + ": step \"" + e.stepName() + "\" is due " + (e.dueAt() == null ? "soon" : manila(e.dueAt())) + "." + asDelegate(forUser),
                        taskLink(e.taskId())), e.orgUnitId()));
    }

    /** An escalation tier: its target is told, whether the task was only brought to their attention or moved to them. */
    @EventListener
    void on(WorkflowEvents.TaskTierFired e) {
        var moved = "REASSIGN".equals(e.action());
        recipients(e.userId(), e.permission(), e.orgUnitId(), e.fundCode(), e.documentType(), e.ineligibleUserIds()).forEach((r, forUser) ->
                notifications.notify(new NotificationApi.Notice(r, TASK_ESCALATED,
                        (moved ? "Approval reassigned to you: " : "Approval still waiting: ") + e.summary(),
                        "Step \"" + e.stepName() + "\" has waited since " + manila(e.openedAt())
                                + (e.dueAt() == null ? "" : " (due " + manila(e.dueAt()) + ")")
                                + (moved ? " and was reassigned to you by escalation tier " + e.tierNo() + "." : "; escalation tier " + e.tierNo()
                                        + (e.fireNo() > 1 ? " (repeat " + e.fireNo() + ")" : "") + " brings it to your attention.")
                                + asDelegate(forUser),
                        taskLink(e.taskId())), e.orgUnitId()));
    }

    /** An administrator moved a task: the person it was with is told it no longer waits for them (the new holder gets "Approval needed"). */
    @EventListener
    void on(WorkflowEvents.TaskReassigned e) {
        if (e.fromUserId() == null || e.fromUserId().equals(e.toUserId())) {
            return;
        }
        var to = e.toUserId() == null ? "the step's approvers" : users.find(e.toUserId()).map(UserDirectory.UserRef::displayName).orElse("another approver");
        notifications.notify(new NotificationApi.Notice(e.fromUserId(), NoticeKinds.TASK_REASSIGNED, "Approval moved from you: " + e.summary(),
                "Step \"" + e.stepName() + "\" no longer waits for you; it was reassigned to " + to + ". Reason: " + e.reason(), "/tasks"));
    }

    /** The initiator cancelled the approval, or its module withdrew it: whoever could act on the open task is told (TOR 8.1). */
    @EventListener
    void on(WorkflowEvents.TaskWithdrawn e) {
        var doc = documentName(e.instanceId());
        var told = recipients(e.assignedUserId(), e.permission(), e.orgUnitId(), e.fundCode(), e.documentType(), e.ineligibleUserIds());
        if (e.assignedUserId() == null && e.escalationPermission() != null && !e.escalationPermission().equals(e.permission())) {
            recipients(null, e.escalationPermission(), e.orgUnitId(), e.fundCode(), e.documentType(), e.ineligibleUserIds())
                    .forEach(told::putIfAbsent);
        }
        told.forEach((r, forUser) -> notifications.notify(new NotificationApi.Notice(r, NoticeKinds.TASK_WITHDRAWN,
                "Approval withdrawn: " + e.summary(),
                doc + ": step \"" + e.stepName() + "\" no longer waits for your decision; it was withdrawn by " + name(e.byUserId()) + "."
                        + (e.reason() == null || e.reason().isBlank() ? "" : " Reason: " + e.reason()) + asDelegate(forUser),
                "/tasks"), e.orgUnitId()));
    }

    /** A level approved with more to come: the initiator is told where the submission stands. */
    @EventListener
    void on(WorkflowEvents.TaskActed e) {
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            return; // returned and rejected end the approval: told by the outcome
        }
        var info = workflow.instanceInfo(e.instanceId()).orElse(null);
        if (info == null || info.plannedSteps().isEmpty() || info.plannedSteps().get(info.plannedSteps().size() - 1) == e.stepNo()) {
            return; // the last level: told by the outcome
        }
        int level = info.plannedSteps().indexOf(e.stepNo()) + 1;
        notifications.notify(new NotificationApi.Notice(info.initiatorUserId(), NoticeKinds.TASK_PROGRESS,
                "Approved at level " + level + " of " + info.plannedSteps().size() + ": " + info.summary(),
                info.documentName() + ": step \"" + e.stepName() + "\" was approved by " + name(e.actorUserId())
                        + (e.onBehalfOf() == null ? "" : " for " + name(e.onBehalfOf())) + "; it goes on to the next level.",
                "/tasks?tab=submissions"));
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (e.outcome() == WorkflowEvents.Outcome.CANCELLED) {
            return; // the initiator did it themselves
        }
        var info = workflow.instanceInfo(e.instanceId()).orElse(null);
        var what = info == null ? e.documentRef() : info.summary();
        var outcome = switch (e.outcome()) {
            case APPROVED -> "Approved";
            case RETURNED -> "Returned for correction";
            case REJECTED -> "Rejected";
            default -> e.outcome().name();
        };
        var by = e.actorUserId() == null ? "" : " by " + name(e.actorUserId());
        notifications.notify(new NotificationApi.Notice(e.initiatorUserId(), WORKFLOW_OUTCOME, outcome + ": " + what,
                (info == null ? "Your submission" : info.documentName()) + " was " + outcome.toLowerCase(java.util.Locale.ENGLISH) + by + "."
                        + (e.reason() == null ? "" : " Comment: " + e.reason())
                        + (e.outcome() == WorkflowEvents.Outcome.RETURNED ? " Correct it and submit it again." : ""),
                "/tasks?tab=submissions"));
    }

    // --- approvals kept outside the task list (TOR 8.1) ---

    @EventListener
    void on(ApprovalNotice.Awaiting e) {
        for (var r : users.holders(e.approverPermission(), e.scope() == null ? AccessGuard.Scope.ANY : e.scope())) {
            if (r.id() != e.preparerUserId()) {
                notifications.notify(new NotificationApi.Notice(r.id(), TASK_PENDING, "Approval needed: " + e.what(),
                        e.what() + " was prepared by " + name(e.preparerUserId()) + " and is waiting for approval by someone other than the preparer.",
                        e.link()), e.scope() == null ? null : e.scope().orgUnitId());
            }
        }
    }

    @EventListener
    void on(ApprovalNotice.Decided e) {
        if (e.preparerUserId() == e.deciderUserId()) {
            return;
        }
        notifications.notify(new NotificationApi.Notice(e.preparerUserId(), WORKFLOW_OUTCOME, (e.approved() ? "Approved: " : "Rejected: ") + e.what(),
                e.what() + " was " + (e.approved() ? "approved" : "rejected") + " by " + name(e.deciderUserId()) + "."
                        + (e.reason() == null || e.reason().isBlank() ? "" : " Comment: " + e.reason()),
                e.link()));
    }

    private String name(long userId) {
        return users.find(userId).map(u -> u.displayName() == null ? "another user" : u.displayName()).orElse("another user");
    }
}
