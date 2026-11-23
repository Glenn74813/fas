package ph.gov.pcso.fas.workflow.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Runs approval instances (C §5). Each task is offered to everyone holding the step's permission for the document's
 * scope; who may actually act is decided at action time by {@link ActionPolicy}, so a grant revoked or a delegation
 * ended after the task opened is respected.
 */
@Service
class WorkflowEngine implements WorkflowApi {

    static final String READ_ALL = "wf:instance:read";
    static final String REASSIGN = "wf:task:reassign";

    enum Action { APPROVE, REJECT, RETURN }

    private final WorkflowDefinitionRepository definitions;
    private final WorkflowVersionRepository versions;
    private final WorkflowStepRepository steps;
    private final WorkflowInstanceRepository instances;
    private final ApprovalTaskRepository tasks;
    private final DelegationService delegations;
    private final AccessGuard access;
    private final UserDirectory users;
    private final ApplicationEventPublisher events;
    private final BusinessClock clock;
    private final AuditTrail audit;

    WorkflowEngine(WorkflowDefinitionRepository definitions, WorkflowVersionRepository versions,
            WorkflowStepRepository steps, WorkflowInstanceRepository instances, ApprovalTaskRepository tasks,
            DelegationService delegations, AccessGuard access, UserDirectory users, ApplicationEventPublisher events,
            BusinessClock clock, AuditTrail audit) {
        this.definitions = definitions;
        this.versions = versions;
        this.steps = steps;
        this.instances = instances;
        this.tasks = tasks;
        this.delegations = delegations;
        this.access = access;
        this.users = users;
        this.events = events;
        this.clock = clock;
        this.audit = audit;
    }

    record TaskView(UUID taskId, UUID instanceId, String documentType, String documentRef, String summary,
            java.math.BigDecimal amount, String currency, String fundCode, int stepNo, String stepName,
            int stepCount, String status, Instant openedAt, Instant dueAt, boolean escalated, String initiatorName,
            String actingForName) {
    }

    record HistoryEntry(int stepNo, String stepName, String status, String actedByName, String actedForName,
            Instant actedAt, String comment) {
    }

    record InstanceView(UUID instanceId, String documentType, String documentRef, String summary, String status,
            String initiatorName, Instant startedAt, Instant completedAt, String outcomeReason, List<Integer> plannedSteps,
            List<HistoryEntry> history) {
    }

    // --- WorkflowApi ---

    @Override
    @Transactional
    public UUID start(StartRequest req) {
        var initiator = actor();
        var definition = definitions.findByDocumentType(req.documentType()).orElseThrow(() ->
                new Errors.RuleViolation("WORKFLOW_NOT_CONFIGURED", "No approval workflow is defined for " + req.documentType()));
        var version = versions.findInForce(definition.getId(), clock.today()).stream().findFirst().orElseThrow(() ->
                new Errors.RuleViolation("WORKFLOW_NOT_CONFIGURED", "No approved workflow version is in force for "
                        + req.documentType()));
        var versionSteps = steps.findByVersionIdOrderByStepNoAsc(version.getId());
        var plan = RoutePlanner.plan(versionSteps.stream().map(WorkflowStep::rule).toList(), req.amount(), req.fundCode());
        if (plan.isEmpty()) {
            throw new Errors.RuleViolation("NO_APPLICABLE_STEP", "The workflow for " + req.documentType()
                    + " has no step for this document; every document needs at least one approver");
        }
        if (instances.findByDocumentTypeAndDocumentRefOrderByStartedAtDesc(req.documentType(), req.documentRef()).stream()
                .anyMatch(i -> i.getStatus() == WorkflowInstance.Status.IN_PROGRESS)) {
            throw new Errors.Conflict("WORKFLOW_RUNNING", "This document already has an approval in progress");
        }
        var excluded = req.excludedUserIds() == null ? Set.<Long>of() : req.excludedUserIds();
        var instance = instances.save(new WorkflowInstance(definition.getId(), version.getId(), req.documentType(),
                req.documentRef(), truncate(req.summary(), 500), req.amount(), req.currency(), req.fundCode(),
                req.orgUnitId(), initiator, excluded, plan, clock.now()));
        audit.record(AuditEntry.of("workflow", "instances", "WORKFLOW_STARTED").object("WorkflowInstance", instance.getPublicId())
                .transactionRef(req.documentType() + ":" + req.documentRef())
                .after(Map.of("documentType", req.documentType(), "documentRef", req.documentRef(),
                        "version", version.getVersionNo(), "plannedSteps", plan))
                .build());
        open(instance, plan.get(0), versionSteps);
        return instance.getPublicId();
    }

    @Override
    @Transactional
    public void cancel(UUID instanceId, String reason) {
        requireReason(reason);
        var instance = lock(instances.findByPublicId(instanceId).orElseThrow(() -> new Errors.NotFound("Approval")));
        long actor = actor();
        if (actor != instance.getInitiatorUserId()) {
            throw new Errors.Forbidden("initiator of this document");
        }
        tasks.findByInstanceIdAndStatus(instance.getId(), ApprovalTask.Status.OPEN).forEach(t -> t.cancel(clock.now()));
        finish(instance, WorkflowEvents.Outcome.CANCELLED, actor, reason);
    }

    // --- task actions ---

    @Transactional
    public InstanceView act(UUID taskId, Action action, String comment) {
        if (action != Action.APPROVE) {
            requireReason(comment);
        }
        var task = tasks.lockByPublicId(taskId).orElseThrow(() -> new Errors.NotFound("Task"));
        var instance = lock(instances.findById(task.getInstanceId()).orElseThrow());
        instance.requireRunning();
        task.requireOpen();
        long actor = actor();
        var decision = decide(task, instance, actor);
        if (decision instanceof ActionPolicy.Refused r) {
            audit.recordIndependently(AuditEntry.of("workflow", "tasks", "TASK_ACTION_BLOCKED").object("ApprovalTask", taskId)
                    .outcome(AuditEntry.Outcome.DENIED).severity(AuditEntry.Severity.HIGH).reason(r.rule() + ": " + r.message())
                    .transactionRef(instance.getDocumentType() + ":" + instance.getDocumentRef()).alert().build());
            throw switch (r.rule()) {
                case "NO_AUTHORITY" -> new Errors.Forbidden(task.getApproverPermission());
                case "ASSIGNED_ELSEWHERE" -> new Errors.Conflict(r.rule(), r.message());
                default -> new Errors.SodViolation(r.rule(), r.message());
            };
        }
        var onBehalfOf = ((ActionPolicy.Allowed) decision).onBehalfOf();
        var outcome = switch (action) {
            case APPROVE -> ApprovalTask.Status.APPROVED;
            case REJECT -> ApprovalTask.Status.REJECTED;
            case RETURN -> ApprovalTask.Status.RETURNED;
        };
        task.act(outcome, actor, onBehalfOf, clock.now(), blankToNull(comment));
        audit.record(AuditEntry.of("workflow", "tasks", "TASK_" + outcome.name()).object("ApprovalTask", taskId)
                .severity(AuditEntry.Severity.MEDIUM).reason(comment)
                .transactionRef(instance.getDocumentType() + ":" + instance.getDocumentRef())
                .after(Map.of("step", task.getStepNo(), "stepName", task.getStepName(),
                        "onBehalfOf", onBehalfOf == null ? "" : onBehalfOf.toString()))
                .build());
        switch (action) {
            case APPROVE -> {
                var next = instance.nextStep();
                if (next == null) {
                    finish(instance, WorkflowEvents.Outcome.APPROVED, actor, comment);
                } else {
                    open(instance, next, steps.findByVersionIdOrderByStepNoAsc(instance.getVersionId()));
                }
            }
            case REJECT -> finish(instance, WorkflowEvents.Outcome.REJECTED, actor, comment);
            case RETURN -> finish(instance, WorkflowEvents.Outcome.RETURNED, actor, comment);
        }
        return view(instance);
    }

    /** Assigns an open task to one eligible person (MP §15 reassignment); null returns it to the pool. */
    @Transactional
    public void reassign(UUID taskId, UUID userPublicId, String reason) {
        access.require(REASSIGN);
        requireReason(reason);
        var task = tasks.lockByPublicId(taskId).orElseThrow(() -> new Errors.NotFound("Task"));
        var instance = instances.findById(task.getInstanceId()).orElseThrow();
        Long target = null;
        if (userPublicId != null) {
            var user = users.findByPublicId(userPublicId).filter(UserDirectory.UserRef::active)
                    .orElseThrow(() -> new Errors.NotFound("Active user"));
            target = user.id();
            var check = ActionPolicy.decide(facts(task, instance, user.id(), true),
                    p -> task.actableWith(perm -> access.userCan(p, perm, scope(instance))), List.of());
            if (check instanceof ActionPolicy.Refused r) {
                throw new Errors.RuleViolation("NOT_ELIGIBLE", "That person cannot act on this task: " + r.message());
            }
        }
        var before = task.getAssignedUserId();
        task.assignTo(target);
        audit.record(AuditEntry.of("workflow", "tasks", "TASK_REASSIGNED").object("ApprovalTask", taskId).reason(reason)
                .before(Map.of("assignedUserId", String.valueOf(before)))
                .after(Map.of("assignedUserId", String.valueOf(target))).build());
        publishOpened(instance, task);
    }

    // --- queries ---

    /** Open tasks the current user may act on now, directly or as a delegate. */
    @Transactional(readOnly = true)
    public List<TaskView> myTasks() {
        long actor = actor();
        var result = new ArrayList<TaskView>();
        for (var task : tasks.findByStatusOrderByOpenedAtAsc(ApprovalTask.Status.OPEN)) {
            var instance = instances.findById(task.getInstanceId()).orElseThrow();
            if (decide(task, instance, actor) instanceof ActionPolicy.Allowed a) {
                result.add(taskView(task, instance, a.onBehalfOf()));
            }
        }
        return result;
    }

    /**
     * Every open task, for the workflow administrator who reassigns work (a step's approvers away, a task stuck with one
     * person). Seeing a task here gives no right to decide it.
     */
    @Transactional(readOnly = true)
    public List<TaskView> openTasks() {
        access.require(REASSIGN);
        var result = new ArrayList<TaskView>();
        for (var task : tasks.findByStatusOrderByOpenedAtAsc(ApprovalTask.Status.OPEN)) {
            result.add(taskView(task, instances.findById(task.getInstanceId()).orElseThrow(), null));
        }
        return result;
    }

    /** Documents the current user started. */
    @Transactional(readOnly = true)
    public List<InstanceView> mySubmissions() {
        return instances.findByInitiatorUserIdOrderByStartedAtDesc(actor()).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public InstanceView instance(UUID instanceId) {
        var instance = instances.findByPublicId(instanceId).orElseThrow(() -> new Errors.NotFound("Approval"));
        long actor = actor();
        var involved = actor == instance.getInitiatorUserId() || tasks.findByInstanceIdOrderByStepNoAsc(instance.getId())
                .stream().anyMatch(t -> Long.valueOf(actor).equals(t.getActedBy()) || decide(t, instance, actor) instanceof ActionPolicy.Allowed);
        if (!involved) {
            access.require(READ_ALL, scope(instance));
        }
        return view(instance);
    }

    @Transactional(readOnly = true)
    public List<InstanceView> forDocument(String documentType, String documentRef) {
        access.require(READ_ALL);
        return instances.findByDocumentTypeAndDocumentRefOrderByStartedAtDesc(documentType, documentRef).stream()
                .map(this::view).toList();
    }

    // --- internals ---

    ActionPolicy.Decision decide(ApprovalTask task, WorkflowInstance instance, long actor) {
        if (task.getStatus() != ApprovalTask.Status.OPEN) {
            return new ActionPolicy.Refused("TASK_NOT_OPEN", "Task is not open");
        }
        var scope = scope(instance);
        var delegators = delegations.activeDelegatorsOf(actor, instance.getDocumentType());
        return ActionPolicy.decide(facts(task, instance, actor, false),
                principal -> task.actableWith(perm -> access.userCan(principal, perm, scope)), delegators);
    }

    private ActionPolicy.Facts facts(ApprovalTask task, WorkflowInstance instance, long actor, boolean ignoreAssignment) {
        var earlier = new HashSet<Long>();
        for (var t : tasks.findByInstanceIdOrderByStepNoAsc(instance.getId())) {
            if (!t.getId().equals(task.getId())) {
                if (t.getActedBy() != null) earlier.add(t.getActedBy());
                if (t.getActedFor() != null) earlier.add(t.getActedFor());
            }
        }
        return new ActionPolicy.Facts(actor, instance.getInitiatorUserId(), instance.excluded(), earlier,
                ignoreAssignment ? null : task.getAssignedUserId());
    }

    private void open(WorkflowInstance instance, int stepNo, List<WorkflowStep> versionSteps) {
        var step = versionSteps.stream().filter(s -> s.getStepNo() == stepNo).findFirst().orElseThrow();
        instance.moveTo(stepNo);
        var task = tasks.save(new ApprovalTask(instance.getId(), step, clock.now()));
        audit.record(AuditEntry.of("workflow", "tasks", "TASK_OPENED").object("ApprovalTask", task.getPublicId())
                .transactionRef(instance.getDocumentType() + ":" + instance.getDocumentRef())
                .after(Map.of("step", stepNo, "stepName", step.getName(), "permission", step.getApproverPermission()))
                .build());
        publishOpened(instance, task);
    }

    private void publishOpened(WorkflowInstance instance, ApprovalTask task) {
        events.publishEvent(new WorkflowEvents.TaskOpened(task.getPublicId(), instance.getPublicId(),
                instance.getDocumentType(), instance.getDocumentRef(), instance.getSummary(), task.getStepName(),
                task.getApproverPermission(), instance.getOrgUnitId(), instance.getFundCode(), task.getAssignedUserId(),
                task.getDueAt(), ineligible(instance)));
    }

    Set<Long> ineligible(WorkflowInstance instance) {
        var out = new HashSet<>(instance.excluded());
        out.add(instance.getInitiatorUserId());
        for (var t : tasks.findByInstanceIdOrderByStepNoAsc(instance.getId())) {
            if (t.getActedBy() != null) out.add(t.getActedBy());
            if (t.getActedFor() != null) out.add(t.getActedFor());
        }
        return out;
    }

    private void finish(WorkflowInstance instance, WorkflowEvents.Outcome outcome, long actor, String reason) {
        instance.finish(WorkflowInstance.Status.valueOf(outcome.name()), blankToNull(reason), clock.now());
        audit.record(AuditEntry.of("workflow", "instances", "WORKFLOW_" + outcome.name()).object("WorkflowInstance",
                instance.getPublicId()).reason(reason)
                .transactionRef(instance.getDocumentType() + ":" + instance.getDocumentRef()).build());
        // Synchronous, inside this transaction: if the owning module refuses the outcome, the action rolls back.
        events.publishEvent(new WorkflowEvents.InstanceCompleted(instance.getPublicId(), instance.getDocumentType(),
                instance.getDocumentRef(), outcome, instance.getInitiatorUserId(), actor, blankToNull(reason)));
    }

    private WorkflowInstance lock(WorkflowInstance instance) {
        return instances.lockById(instance.getId()).orElseThrow();
    }

    static AccessGuard.Scope scope(WorkflowInstance instance) {
        return new AccessGuard.Scope(instance.getOrgUnitId(), instance.getFundCode());
    }

    private TaskView taskView(ApprovalTask t, WorkflowInstance i, Long onBehalfOf) {
        return new TaskView(t.getPublicId(), i.getPublicId(), i.getDocumentType(), i.getDocumentRef(), i.getSummary(),
                i.getAmount(), i.getCurrency(), i.getFundCode(), t.getStepNo(), t.getStepName(), i.planned().size(),
                t.getStatus().name(), t.getOpenedAt(), t.getDueAt(), t.getEscalatedAt() != null, name(i.getInitiatorUserId()),
                onBehalfOf == null ? null : name(onBehalfOf));
    }

    InstanceView view(WorkflowInstance i) {
        var history = tasks.findByInstanceIdOrderByStepNoAsc(i.getId()).stream()
                .map(t -> new HistoryEntry(t.getStepNo(), t.getStepName(), t.getStatus().name(),
                        t.getActedBy() == null ? null : name(t.getActedBy()),
                        t.getActedFor() == null ? null : name(t.getActedFor()), t.getActedAt(), t.getComment()))
                .toList();
        return new InstanceView(i.getPublicId(), i.getDocumentType(), i.getDocumentRef(), i.getSummary(),
                i.getStatus().name(), name(i.getInitiatorUserId()), i.getStartedAt(), i.getCompletedAt(),
                i.getOutcomeReason(), i.planned(), history);
    }

    private String name(long userId) {
        return users.find(userId).map(u -> u.displayName() == null ? "User " + userId : u.displayName()).orElse("User " + userId);
    }

    private static long actor() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String truncate(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max);
    }
}
