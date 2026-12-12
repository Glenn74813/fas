package ph.gov.pcso.fas.workflow.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/**
 * Workflow schema (D §3 wf): definition → versions (effective-dated, approved by someone other than the proposer)
 * → ordered steps; at run time an instance pinned to one version, with one task per step reached.
 */
final class WorkflowEntities {
    private WorkflowEntities() {
    }

    static String joinIds(Set<Long> ids) {
        return ids == null || ids.isEmpty() ? "" : ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    static Set<Long> splitIds(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(csv.split(",")).map(Long::valueOf).collect(Collectors.toCollection(LinkedHashSet::new));
    }
}

@Entity
@Table(name = "workflow_definition", schema = "wf")
class WorkflowDefinition extends BaseEntity {

    @Column(name = "document_type", nullable = false, unique = true, updatable = false, length = 60)
    private String documentType;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "description", length = 1000)
    private String description;

    protected WorkflowDefinition() {
    }

    String getDocumentType() {
        return documentType;
    }

    String getName() {
        return name;
    }

    String getDescription() {
        return description;
    }
}

@Entity
@Table(name = "workflow_version", schema = "wf")
class WorkflowVersion extends BaseEntity {

    enum Status { PENDING_APPROVAL, APPROVED, REJECTED }

    @Column(name = "definition_id", nullable = false, updatable = false)
    private long definitionId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "proposed_by", updatable = false)
    private Long proposedBy;

    @Column(name = "proposed_at", nullable = false, updatable = false)
    private Instant proposedAt;

    @Column(name = "proposal_reason", nullable = false, updatable = false, length = 1000)
    private String proposalReason;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    protected WorkflowVersion() {
    }

    WorkflowVersion(long definitionId, int versionNo, LocalDate effectiveFrom, long proposedBy, Instant now, String reason) {
        this.definitionId = definitionId;
        this.versionNo = versionNo;
        this.effectiveFrom = effectiveFrom;
        this.proposedBy = proposedBy;
        this.proposedAt = now;
        this.proposalReason = reason;
    }

    void decide(boolean approve, long approverId, Instant now, String reason) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("VERSION_STATUS", "Version is " + status + ", expected PENDING_APPROVAL");
        }
        status = approve ? Status.APPROVED : Status.REJECTED;
        decidedBy = approverId;
        decidedAt = now;
        decisionReason = reason;
    }

    long getDefinitionId() {
        return definitionId;
    }

    int getVersionNo() {
        return versionNo;
    }

    LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    Status getStatus() {
        return status;
    }

    Long getProposedBy() {
        return proposedBy;
    }

    String getProposalReason() {
        return proposalReason;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }
}

@Entity
@Table(name = "workflow_step", schema = "wf")
class WorkflowStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "version_id", nullable = false, updatable = false)
    private long versionId;

    @Column(name = "step_no", nullable = false, updatable = false)
    private int stepNo;

    @Column(name = "name", nullable = false, updatable = false, length = 200)
    private String name;

    @Column(name = "approver_permission", nullable = false, updatable = false, length = 100)
    private String approverPermission;

    @Column(name = "min_amount", precision = 19, scale = 4, updatable = false)
    private BigDecimal minAmount;

    @Column(name = "fund_code", length = 30, updatable = false)
    private String fundCode;

    @Column(name = "sla_hours", updatable = false)
    private Integer slaHours;

    @Column(name = "escalation_permission", length = 100, updatable = false)
    private String escalationPermission;

    /** A reminder goes to the approvers when this share of the SLA has passed (e.g. 75). */
    @Column(name = "reminder_percent", updatable = false)
    private Integer reminderPercent;

    protected WorkflowStep() {
    }

    WorkflowStep(long versionId, int stepNo, String name, String approverPermission, BigDecimal minAmount,
            String fundCode, Integer slaHours, String escalationPermission, Integer reminderPercent) {
        this(versionId, stepNo, name, approverPermission, minAmount, fundCode, slaHours, escalationPermission);
        this.reminderPercent = reminderPercent;
    }

    WorkflowStep(long versionId, int stepNo, String name, String approverPermission, BigDecimal minAmount,
            String fundCode, Integer slaHours, String escalationPermission) {
        this.versionId = versionId;
        this.stepNo = stepNo;
        this.name = name;
        this.approverPermission = approverPermission;
        this.minAmount = minAmount;
        this.fundCode = fundCode;
        this.slaHours = slaHours;
        this.escalationPermission = escalationPermission;
    }

    RoutePlanner.StepRule rule() {
        return new RoutePlanner.StepRule(stepNo, minAmount, fundCode);
    }

    long getVersionId() {
        return versionId;
    }

    int getStepNo() {
        return stepNo;
    }

    String getName() {
        return name;
    }

    String getApproverPermission() {
        return approverPermission;
    }

    BigDecimal getMinAmount() {
        return minAmount;
    }

    String getFundCode() {
        return fundCode;
    }

    Integer getSlaHours() {
        return slaHours;
    }

    String getEscalationPermission() {
        return escalationPermission;
    }

    Integer getReminderPercent() {
        return reminderPercent;
    }

    Long getId() {
        return id;
    }
}

/**
 * One escalation tier of a step: after {@code afterHours} working hours from the task's opening, notify or reassign to a
 * permission's holders or one person; a notification may repeat every {@code repeatHours} working hours while the task
 * stays open.
 */
@Entity
@Table(name = "escalation_tier", schema = "wf")
class WorkflowEscalationTier {

    enum Action { NOTIFY, REASSIGN }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "step_id", nullable = false, updatable = false)
    private long stepId;

    @Column(name = "tier_no", nullable = false, updatable = false)
    private int tierNo;

    @Column(name = "after_hours", nullable = false, updatable = false)
    private int afterHours;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 10)
    private Action action;

    @Column(name = "target_permission", length = 100, updatable = false)
    private String targetPermission;

    @Column(name = "target_user_id", updatable = false)
    private Long targetUserId;

    @Column(name = "repeat_hours", updatable = false)
    private Integer repeatHours;

    protected WorkflowEscalationTier() {
    }

    WorkflowEscalationTier(long stepId, int tierNo, int afterHours, Action action, String targetPermission, Long targetUserId, Integer repeatHours) {
        this.stepId = stepId;
        this.tierNo = tierNo;
        this.afterHours = afterHours;
        this.action = action;
        this.targetPermission = targetPermission;
        this.targetUserId = targetUserId;
        this.repeatHours = repeatHours;
    }

    /** How many times the tier has become due after {@code elapsedMinutes} working minutes (0 = not yet). */
    int firingsDue(long elapsedMinutes) {
        long after = afterHours * 60L;
        if (elapsedMinutes < after) {
            return 0;
        }
        return repeatHours == null ? 1 : (int) Math.min(1000, 1 + (elapsedMinutes - after) / (repeatHours * 60L));
    }

    long getStepId() {
        return stepId;
    }

    int getTierNo() {
        return tierNo;
    }

    int getAfterHours() {
        return afterHours;
    }

    Action getAction() {
        return action;
    }

    String getTargetPermission() {
        return targetPermission;
    }

    Long getTargetUserId() {
        return targetUserId;
    }

    Integer getRepeatHours() {
        return repeatHours;
    }
}

@Entity
@Table(name = "workflow_instance", schema = "wf")
class WorkflowInstance extends BaseEntity {

    enum Status { IN_PROGRESS, APPROVED, REJECTED, RETURNED, CANCELLED }

    @Column(name = "definition_id", nullable = false, updatable = false)
    private long definitionId;

    @Column(name = "version_id", nullable = false, updatable = false)
    private long versionId;

    @Column(name = "document_type", nullable = false, updatable = false, length = 60)
    private String documentType;

    @Column(name = "document_ref", nullable = false, updatable = false, length = 100)
    private String documentRef;

    @Column(name = "summary", nullable = false, updatable = false, length = 500)
    private String summary;

    @Column(name = "amount", precision = 19, scale = 4, updatable = false)
    private BigDecimal amount;

    @Column(name = "currency", length = 3, updatable = false)
    private String currency;

    @Column(name = "fund_code", length = 30, updatable = false)
    private String fundCode;

    @Column(name = "org_unit_id", updatable = false)
    private Long orgUnitId;

    @Column(name = "initiator_user_id", nullable = false, updatable = false)
    private long initiatorUserId;

    @Column(name = "excluded_user_ids", nullable = false, updatable = false, length = 400)
    private String excludedUserIds;

    /** Steps that apply to this document, decided at start: comma-separated step numbers. */
    @Column(name = "planned_steps", nullable = false, updatable = false, length = 100)
    private String plannedSteps;

    @Column(name = "current_step_no")
    private Integer currentStepNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.IN_PROGRESS;

    @Column(name = "outcome_reason", length = 1000)
    private String outcomeReason;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected WorkflowInstance() {
    }

    WorkflowInstance(long definitionId, long versionId, String documentType, String documentRef, String summary,
            BigDecimal amount, String currency, String fundCode, Long orgUnitId, long initiatorUserId,
            Set<Long> excluded, List<Integer> plannedSteps, Instant now) {
        this.definitionId = definitionId;
        this.versionId = versionId;
        this.documentType = documentType;
        this.documentRef = documentRef;
        this.summary = summary;
        this.amount = amount;
        this.currency = currency;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.initiatorUserId = initiatorUserId;
        this.excludedUserIds = WorkflowEntities.joinIds(excluded);
        this.plannedSteps = plannedSteps.stream().map(String::valueOf).collect(Collectors.joining(","));
        this.startedAt = now;
    }

    List<Integer> planned() {
        return Arrays.stream(plannedSteps.split(",")).filter(s -> !s.isBlank()).map(Integer::valueOf).toList();
    }

    /** The next planned step after the current one, or null when the current step was the last. */
    Integer nextStep() {
        var plan = planned();
        if (currentStepNo == null) {
            return plan.isEmpty() ? null : plan.get(0);
        }
        int i = plan.indexOf(currentStepNo);
        return i + 1 < plan.size() ? plan.get(i + 1) : null;
    }

    void moveTo(int stepNo) {
        requireRunning();
        currentStepNo = stepNo;
    }

    void finish(Status outcome, String reason, Instant now) {
        requireRunning();
        status = outcome;
        outcomeReason = reason;
        completedAt = now;
        currentStepNo = null;
    }

    void requireRunning() {
        if (status != Status.IN_PROGRESS) {
            throw new Errors.Conflict("WORKFLOW_NOT_RUNNING", "The approval is already " + status);
        }
    }

    long getDefinitionId() {
        return definitionId;
    }

    long getVersionId() {
        return versionId;
    }

    String getDocumentType() {
        return documentType;
    }

    String getDocumentRef() {
        return documentRef;
    }

    String getSummary() {
        return summary;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getCurrency() {
        return currency;
    }

    String getFundCode() {
        return fundCode;
    }

    Long getOrgUnitId() {
        return orgUnitId;
    }

    long getInitiatorUserId() {
        return initiatorUserId;
    }

    Set<Long> excluded() {
        return WorkflowEntities.splitIds(excludedUserIds);
    }

    Integer getCurrentStepNo() {
        return currentStepNo;
    }

    Status getStatus() {
        return status;
    }

    String getOutcomeReason() {
        return outcomeReason;
    }

    Instant getStartedAt() {
        return startedAt;
    }

    Instant getCompletedAt() {
        return completedAt;
    }
}

@Entity
@Table(name = "approval_task", schema = "wf")
class ApprovalTask extends BaseEntity {

    enum Status { OPEN, APPROVED, REJECTED, RETURNED, CANCELLED }

    @Column(name = "instance_id", nullable = false, updatable = false)
    private long instanceId;

    @Column(name = "step_no", nullable = false, updatable = false)
    private int stepNo;

    @Column(name = "step_name", nullable = false, updatable = false, length = 200)
    private String stepName;

    @Column(name = "approver_permission", nullable = false, updatable = false, length = 100)
    private String approverPermission;

    @Column(name = "escalation_permission", length = 100, updatable = false)
    private String escalationPermission;

    @Column(name = "assigned_user_id")
    private Long assignedUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.OPEN;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    @Column(name = "due_at", updatable = false)
    private Instant dueAt;

    @Column(name = "escalated_at")
    private Instant escalatedAt;

    @Column(name = "acted_by")
    private Long actedBy;

    /** The delegator, when the actor acted as delegate. */
    @Column(name = "acted_for")
    private Long actedFor;

    @Column(name = "acted_at")
    private Instant actedAt;

    @Column(name = "comment", length = 1000)
    private String comment;

    @Column(name = "sla_hours", updatable = false)
    private Integer slaHours;

    @Column(name = "reminder_at", updatable = false)
    private Instant reminderAt;

    @Column(name = "reminded_at")
    private Instant remindedAt;

    /** A permission the task was reassigned to by an escalation tier; its holders may act too. */
    @Column(name = "reassigned_permission", length = 100)
    private String reassignedPermission;

    protected ApprovalTask() {
    }

    /** {@code dueAt} and {@code reminderAt} are working-time instants from the business calendar (null without an SLA). */
    ApprovalTask(long instanceId, WorkflowStep step, Instant now, Instant dueAt, Instant reminderAt) {
        this.instanceId = instanceId;
        this.stepNo = step.getStepNo();
        this.stepName = step.getName();
        this.approverPermission = step.getApproverPermission();
        this.escalationPermission = step.getEscalationPermission();
        this.openedAt = now;
        this.slaHours = step.getSlaHours();
        this.dueAt = dueAt;
        this.reminderAt = reminderAt;
    }

    void reassignToPermission(String permission) {
        requireOpen();
        reassignedPermission = permission;
        assignedUserId = null;
    }

    void act(Status outcome, long actor, Long onBehalfOf, Instant now, String comment) {
        requireOpen();
        this.status = outcome;
        this.actedBy = actor;
        this.actedFor = onBehalfOf;
        this.actedAt = now;
        this.comment = comment;
    }

    void cancel(Instant now) {
        requireOpen();
        status = Status.CANCELLED;
        actedAt = now;
    }

    void assignTo(Long userId) {
        requireOpen();
        assignedUserId = userId;
    }

    void requireOpen() {
        if (status != Status.OPEN) {
            throw new Errors.Conflict("TASK_NOT_OPEN", "This task is already " + status);
        }
    }

    /** Before escalation the step's approvers act; afterwards holders of the escalation permission may act too. */
    boolean actableWith(java.util.function.Predicate<String> holds) {
        return holds.test(approverPermission)
                || (escalatedAt != null && escalationPermission != null && holds.test(escalationPermission))
                || (reassignedPermission != null && holds.test(reassignedPermission));
    }

    long getInstanceId() {
        return instanceId;
    }

    int getStepNo() {
        return stepNo;
    }

    String getStepName() {
        return stepName;
    }

    String getApproverPermission() {
        return approverPermission;
    }

    String getEscalationPermission() {
        return escalationPermission;
    }

    Long getAssignedUserId() {
        return assignedUserId;
    }

    Status getStatus() {
        return status;
    }

    Instant getOpenedAt() {
        return openedAt;
    }

    Instant getDueAt() {
        return dueAt;
    }

    Instant getEscalatedAt() {
        return escalatedAt;
    }

    Long getActedBy() {
        return actedBy;
    }

    Long getActedFor() {
        return actedFor;
    }

    Instant getActedAt() {
        return actedAt;
    }

    String getComment() {
        return comment;
    }

    Integer getSlaHours() {
        return slaHours;
    }

    Instant getReminderAt() {
        return reminderAt;
    }

    Instant getRemindedAt() {
        return remindedAt;
    }

    String getReassignedPermission() {
        return reassignedPermission;
    }
}

@Entity
@Table(name = "delegation", schema = "wf")
class Delegation extends BaseEntity {

    enum Status { ACTIVE, REVOKED }

    @Column(name = "delegator_user_id", nullable = false, updatable = false)
    private long delegatorUserId;

    @Column(name = "delegate_user_id", nullable = false, updatable = false)
    private long delegateUserId;

    /** Null = all document types. */
    @Column(name = "document_type", length = 60, updatable = false)
    private String documentType;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to", nullable = false, updatable = false)
    private LocalDate validTo;

    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.ACTIVE;

    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected Delegation() {
    }

    Delegation(long delegator, long delegate, String documentType, LocalDate from, LocalDate to, String reason,
            long createdBy, Instant now) {
        this.delegatorUserId = delegator;
        this.delegateUserId = delegate;
        this.documentType = documentType;
        this.validFrom = from;
        this.validTo = to;
        this.reason = reason;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    void revoke(Instant now) {
        if (status != Status.ACTIVE) {
            throw new Errors.Conflict("DELEGATION_STATUS", "Delegation is already revoked");
        }
        status = Status.REVOKED;
        revokedAt = now;
    }

    long getDelegatorUserId() {
        return delegatorUserId;
    }

    long getDelegateUserId() {
        return delegateUserId;
    }

    String getDocumentType() {
        return documentType;
    }

    LocalDate getValidFrom() {
        return validFrom;
    }

    LocalDate getValidTo() {
        return validTo;
    }

    String getReason() {
        return reason;
    }

    Status getStatus() {
        return status;
    }
}
