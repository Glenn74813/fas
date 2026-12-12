package ph.gov.pcso.fas.workflow.internal;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * SLA tracking (TOR 1.17). Three things happen to an open task as working time passes (business calendar: office hours,
 * no weekends or proclaimed holidays):
 * <ol>
 * <li>a reminder to its approvers when the step's share of the SLA has passed (e.g. 75%);</li>
 * <li>at the due time, escalation once: holders of the step's escalation permission may act too, and are notified;</li>
 * <li>the step's escalation tiers, each after its own number of working hours: notify a permission's holders or one
 * person, or reassign the task to them; a notifying tier may repeat.</li>
 * </ol>
 * Each firing is claimed once (a conditional update, or a row in {@code wf.task_escalation} under a unique key), so
 * several application nodes never fire it twice; each is audited and notified.
 */
@Component
class EscalationJob {

    private static final Logger log = LoggerFactory.getLogger(EscalationJob.class);

    private final ApprovalTaskRepository tasks;
    private final WorkflowInstanceRepository instances;
    private final WorkflowStepRepository steps;
    private final WorkflowEscalationTierRepository tiers;
    private final WorkflowEngine engine;
    private final BusinessCalendar calendar;
    private final ApplicationEventPublisher events;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final boolean enabled;

    EscalationJob(ApprovalTaskRepository tasks, WorkflowInstanceRepository instances, WorkflowStepRepository steps,
            WorkflowEscalationTierRepository tiers, WorkflowEngine engine, BusinessCalendar calendar, ApplicationEventPublisher events,
            BusinessClock clock, AuditTrail audit, JdbcClient jdbc, PlatformTransactionManager txManager,
            @org.springframework.beans.factory.annotation.Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.tasks = tasks;
        this.instances = instances;
        this.steps = steps;
        this.tiers = tiers;
        this.engine = engine;
        this.calendar = calendar;
        this.events = events;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${fas.workflow.escalation-interval:PT5M}")
    void scheduled() {
        if (!enabled) {
            return; // other libraries may enable scheduling; this switch is ours
        }
        RequestContext.set(RequestContext.system("workflow-escalation"));
        try {
            // each in its own transaction (a call within this class does not pass through the transactional proxy)
            int reminded = tx.execute(s -> remind());
            int escalated = tx.execute(s -> escalateOverdue());
            int tiered = tx.execute(s -> fireTiers());
            if (reminded + escalated + tiered > 0) {
                log.info("Approval SLA: {} reminder(s), {} escalation(s), {} tier firing(s)", reminded, escalated, tiered);
            }
        } finally {
            RequestContext.clear();
        }
    }

    /** All three in turn, as the schedule runs them; returns the total fired. */
    public int runAll() {
        return tx.execute(s -> remind()) + tx.execute(s -> escalateOverdue()) + tx.execute(s -> fireTiers());
    }

    /** Reminders before the due time. */
    @Transactional
    public int remind() {
        var now = clock.now();
        int count = 0;
        for (var task : tasks.findReminderDue(now)) {
            if (tasks.claimReminder(task.getId(), now) != 1) {
                continue;
            }
            var instance = instances.findById(task.getInstanceId()).orElseThrow();
            record(task.getId(), "REMINDER", 0, 1, "REMIND", task.getApproverPermission(), task.getAssignedUserId(), "Reminder sent", now);
            audit.record(AuditEntry.of("workflow", "tasks", "TASK_REMINDER_SENT").object("ApprovalTask", task.getPublicId())
                    .transactionRef(instance.getDocumentType() + ":" + instance.getDocumentRef())
                    .after(Map.of("dueAt", String.valueOf(task.getDueAt()))).build());
            events.publishEvent(new WorkflowEvents.TaskReminded(task.getPublicId(), instance.getPublicId(), instance.getDocumentType(),
                    instance.getDocumentRef(), instance.getSummary(), task.getStepName(),
                    task.getReassignedPermission() != null ? task.getReassignedPermission() : task.getApproverPermission(),
                    instance.getOrgUnitId(), instance.getFundCode(), task.getAssignedUserId(), task.getDueAt(), engine.ineligible(instance)));
            count++;
        }
        return count;
    }

    @Transactional
    public int escalateOverdue() {
        var now = clock.now();
        int count = 0;
        for (var task : tasks.findOverdue(now)) {
            if (tasks.claimEscalation(task.getId(), now) != 1) {
                continue; // another node got it
            }
            var instance = instances.findById(task.getInstanceId()).orElseThrow();
            var permission = task.getEscalationPermission() != null ? task.getEscalationPermission() : task.getApproverPermission();
            record(task.getId(), "DUE", 0, 1, "ESCALATE", permission, null, "Escalated at the due time", now);
            audit.record(AuditEntry.of("workflow", "tasks", "TASK_ESCALATED").object("ApprovalTask", task.getPublicId())
                    .severity(AuditEntry.Severity.MEDIUM).transactionRef(instance.getDocumentType() + ":" + instance.getDocumentRef())
                    .after(Map.of("dueAt", String.valueOf(task.getDueAt()), "escalatedTo", permission)).build());
            events.publishEvent(new WorkflowEvents.TaskEscalated(task.getPublicId(), instance.getPublicId(),
                    instance.getDocumentType(), instance.getDocumentRef(), instance.getSummary(), task.getStepName(),
                    permission, instance.getOrgUnitId(), instance.getFundCode(), task.getDueAt(), engine.ineligible(instance)));
            count++;
        }
        return count;
    }

    /** The escalation tiers of the open tasks' steps that are due by now (only the latest repeat of each is fired). */
    @Transactional
    public int fireTiers() {
        var now = clock.now();
        var cal = calendar.current();
        var stepsByVersion = new HashMap<Long, List<WorkflowStep>>();
        int count = 0;
        for (var task : tasks.findByStatusOrderByOpenedAtAsc(ApprovalTask.Status.OPEN)) {
            var instance = instances.findById(task.getInstanceId()).orElseThrow();
            var step = stepsByVersion.computeIfAbsent(instance.getVersionId(), steps::findByVersionIdOrderByStepNoAsc).stream()
                    .filter(s -> s.getStepNo() == task.getStepNo()).findFirst().orElse(null);
            if (step == null) {
                continue;
            }
            var stepTiers = tiers.findByStepIdOrderByTierNoAsc(step.getId());
            if (stepTiers.isEmpty()) {
                continue;
            }
            long elapsed = cal.minutesBetween(task.getOpenedAt(), now);
            for (var tier : stepTiers) {
                int fire = tier.firingsDue(elapsed);
                if (fire == 0 || !record(task.getId(), "TIER", tier.getTierNo(), fire, tier.getAction().name(), tier.getTargetPermission(),
                        tier.getTargetUserId(), null, now)) {
                    continue;
                }
                var outcome = tier.getAction() == WorkflowEscalationTier.Action.REASSIGN && task.getStatus() == ApprovalTask.Status.OPEN
                        ? engine.reassignByTier(task, instance, tier.getTargetUserId(), tier.getTargetPermission())
                        : "Notified";
                jdbc.sql("UPDATE wf.task_escalation SET outcome = :o WHERE task_id = :t AND kind = 'TIER' AND tier_no = :n AND fire_no = :f")
                        .param("o", outcome).param("t", task.getId()).param("n", tier.getTierNo()).param("f", fire).update();
                audit.record(AuditEntry.of("workflow", "tasks", "TASK_ESCALATION_TIER").object("ApprovalTask", task.getPublicId())
                        .severity(AuditEntry.Severity.MEDIUM).transactionRef(instance.getDocumentType() + ":" + instance.getDocumentRef())
                        .after(Map.of("tier", tier.getTierNo(), "repeat", fire, "action", tier.getAction().name(),
                                "target", tier.getTargetPermission() != null ? tier.getTargetPermission() : "user " + tier.getTargetUserId(),
                                "outcome", outcome))
                        .build());
                events.publishEvent(new WorkflowEvents.TaskTierFired(task.getPublicId(), instance.getPublicId(), instance.getDocumentType(),
                        instance.getDocumentRef(), instance.getSummary(), task.getStepName(), tier.getTierNo(), fire, tier.getAction().name(),
                        tier.getTargetPermission(), tier.getTargetUserId(), instance.getOrgUnitId(), instance.getFundCode(), task.getOpenedAt(),
                        task.getDueAt(), engine.ineligible(instance)));
                count++;
            }
        }
        return count;
    }

    /** Records one firing; false if it was already recorded (by this node or another). */
    private boolean record(long taskId, String kind, int tier, int fire, String action, String permission, Long user, String outcome, Instant now) {
        try {
            return jdbc.sql("""
                    INSERT INTO wf.task_escalation (task_id, kind, tier_no, fire_no, action, target_permission, target_user_id, outcome, fired_at)
                    SELECT :t, :k, :n, :f, :a, :p, :u, :o, :at
                    WHERE NOT EXISTS (SELECT 1 FROM wf.task_escalation WITH (UPDLOCK, HOLDLOCK)
                                      WHERE task_id = :t AND kind = :k AND tier_no = :n AND fire_no = :f)""")
                    .param("t", taskId).param("k", kind).param("n", tier).param("f", fire).param("a", action).param("p", permission)
                    .param("u", user).param("o", outcome).param("at", BusinessCalendar.utc(now)).update() == 1;
        } catch (DuplicateKeyException raced) {
            return false;
        }
    }
}
