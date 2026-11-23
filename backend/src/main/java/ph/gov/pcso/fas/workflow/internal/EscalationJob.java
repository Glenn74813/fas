package ph.gov.pcso.fas.workflow.internal;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * SLA tracking (TOR 1.17): tasks past their due time are marked escalated once, which lets holders of the step's
 * escalation permission act too, and notifies them. Each task is claimed with a conditional update, so running
 * several application nodes never escalates a task twice. SLA hours are calendar hours until the business calendar
 * exists (CL-016).
 */
@Component
class EscalationJob {

    private static final Logger log = LoggerFactory.getLogger(EscalationJob.class);

    private final ApprovalTaskRepository tasks;
    private final WorkflowInstanceRepository instances;
    private final WorkflowEngine engine;
    private final ApplicationEventPublisher events;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final boolean enabled;

    EscalationJob(ApprovalTaskRepository tasks, WorkflowInstanceRepository instances, WorkflowEngine engine,
            ApplicationEventPublisher events, BusinessClock clock, AuditTrail audit,
            @org.springframework.beans.factory.annotation.Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.tasks = tasks;
        this.instances = instances;
        this.engine = engine;
        this.events = events;
        this.clock = clock;
        this.audit = audit;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${fas.workflow.escalation-interval:PT5M}")
    void scheduled() {
        if (!enabled) {
            return; // other libraries may enable scheduling; this switch is ours
        }
        RequestContext.set(RequestContext.system("workflow-escalation"));
        try {
            int n = escalateOverdue();
            if (n > 0) {
                log.info("Escalated {} overdue approval task(s)", n);
            }
        } finally {
            RequestContext.clear();
        }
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
}
