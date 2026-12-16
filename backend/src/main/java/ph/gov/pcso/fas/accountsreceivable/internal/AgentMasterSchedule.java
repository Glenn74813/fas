package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Applies the agent master changes whose effective date has come (TOR 25.1.2, increment 181): each in its own
 * transaction, so one that can no longer be applied (its branch closed since, say) is marked FAILED with the reason and
 * the others still apply.
 */
@Component
class AgentMasterSchedule {

    private final AgentService agents;
    private final AgentMasterHistory history;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate tx;

    AgentMasterSchedule(AgentService agents, AgentMasterHistory history, BusinessClock clock, AuditTrail audit, PlatformTransactionManager txManager) {
        this.agents = agents;
        this.history = history;
        this.clock = clock;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
    }

    record Run(int applied, int failed) {
    }

    Run applyDue() {
        int applied = 0;
        int failed = 0;
        for (var c : history.due(clock.today())) {
            try {
                tx.executeWithoutResult(s -> {
                    var before = agents.templateValues(c.agencyCode()).orElse(null);
                    agents.upsert(AgentMasterImport.input(c.values()), c.importJob());
                    history.applied(c.id(), before, agents.templateValues(c.agencyCode()).orElseThrow());
                });
                applied++;
            } catch (RuntimeException e) {
                var reason = e instanceof DomainException d && !d.violations().isEmpty()
                        ? String.join("; ", d.violations().stream().map(DomainException.Violation::message).toList()) : e.getMessage();
                tx.executeWithoutResult(s -> history.failed(c.id(), reason));
                failed++;
            }
        }
        if (applied + failed > 0) {
            int a = applied;
            int f = failed;
            tx.executeWithoutResult(s -> audit.record(AuditEntry.of(AgentService.MODULE, "agents", "AGENT_MASTER_SCHEDULE_RUN")
                    .severity(AuditEntry.Severity.MEDIUM).after(Map.of("applied", a, "failed", f, "date", clock.today().toString())).build()));
        }
        return new Run(applied, failed);
    }
}

/** Runs {@link AgentMasterSchedule} shortly after midnight, Manila time. */
@Component
class AgentMasterScheduleJob {

    private static final Logger log = LoggerFactory.getLogger(AgentMasterScheduleJob.class);

    private final AgentMasterSchedule schedule;
    private final boolean enabled;

    AgentMasterScheduleJob(AgentMasterSchedule schedule, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.schedule = schedule;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.ar.agent-master-cron:0 5 0 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("agent-master-schedule"));
        try {
            var run = schedule.applyDue();
            if (run.applied() + run.failed() > 0) {
                log.info("Agent master changes due: {} applied, {} failed", run.applied(), run.failed());
            }
        } catch (RuntimeException e) {
            log.warn("Agent master changes could not be applied: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }
}

/** The agent master file's history and the changes scheduled for later dates (TOR 25.1.2, increment 181). */
@RestController
@RequestMapping("/api/v1/ar")
class AgentMasterHistoryController {

    private static final Map<String, String> LABELS = Map.ofEntries(Map.entry("agency_name", "Agency name"),
            Map.entry("branch_code", "Branch"), Map.entry("agent_type", "Agent type"), Map.entry("bond_type", "Bond type"),
            Map.entry("bond_amount", "Bond amount"), Map.entry("bond_expiry", "Bond expiry"),
            Map.entry("insurance_claims_amount", "Insurance claims amount"), Map.entry("agreement_expiry", "Agreement expiry"),
            Map.entry("address", "Address"), Map.entry("email", "Email"), Map.entry("contact_no", "Contact number"), Map.entry("status", "Status"));

    private final AgentService agents;
    private final AgentMasterHistory history;
    private final AgentMasterSchedule schedule;
    private final AccessGuard access;
    private final OrgDirectory org;
    private final BusinessClock clock;

    AgentMasterHistoryController(AgentService agents, AgentMasterHistory history, AgentMasterSchedule schedule, AccessGuard access, OrgDirectory org,
            BusinessClock clock) {
        this.agents = agents;
        this.history = history;
        this.schedule = schedule;
        this.access = access;
        this.org = org;
        this.clock = clock;
    }

    /** One field changed: its label and the values before and after (a branch by its name). */
    record FieldChange(String field, String label, String before, String after) {
    }

    /**
     * {@code kind}: NEW, UPDATE, DEACTIVATE or REACTIVATE; {@code status}: APPLIED, SCHEDULED, SUPERSEDED or FAILED;
     * {@code source}: UPLOAD (the master file upload {@code importJobId}) or SCREEN.
     */
    record ChangeView(String agencyCode, String agencyName, String kind, LocalDate effectiveDate, String status, String source, UUID importJobId,
            List<FieldChange> changes, String problem, Instant recordedAt, Instant appliedAt) {
    }

    @GetMapping("/agents/{id}/history")
    public List<ChangeView> history(@PathVariable UUID id) {
        var agent = agents.get(id); // read permission and the agent's office are checked there
        return history.forAgency(agent.agencyCode()).stream().map(this::view).toList();
    }

    /** Changes waiting for their effective date, for the agents of the offices the user may see. */
    @GetMapping("/agent-master/scheduled")
    public List<ChangeView> scheduled() {
        var visible = access.requireAny(AgentService.READ);
        return history.scheduled().stream().filter(c -> {
            var unit = org.unitByCodeOn(c.values().getOrDefault("branch_code", ""), clock.today());
            return unit.isPresent() && visible.allowsUnit(unit.get().id());
        }).map(this::view).toList();
    }

    /** Applies the scheduled changes whose date has come now, instead of waiting for the nightly run. */
    @PostMapping("/agent-master/apply-due")
    public AgentMasterSchedule.Run applyDue() {
        access.require(AgentService.MANAGE);
        return schedule.applyDue();
    }

    private ChangeView view(AgentMasterHistory.Change c) {
        var changes = new ArrayList<FieldChange>();
        var before = c.before();
        for (var e : LABELS.entrySet().stream().sorted(Map.Entry.comparingByKey(fieldOrder())).toList()) {
            var after = c.values().getOrDefault(e.getKey(), "");
            var was = before == null ? "" : before.getOrDefault(e.getKey(), "");
            if (!same(was, after) && !(before != null && after.isEmpty())) {
                changes.add(new FieldChange(e.getKey(), e.getValue(), shown(e.getKey(), was), shown(e.getKey(), after)));
            }
        }
        UUID job = null;
        try {
            job = c.importJob() == null ? null : UUID.fromString(c.importJob());
        } catch (IllegalArgumentException e) {
            // an import job reference that is not a UUID is not linked
        }
        return new ChangeView(c.agencyCode(), c.values().getOrDefault("agency_name", ""), c.kind(), c.effectiveDate(), c.status(), c.source(), job,
                changes, c.problem(), c.recordedAt(), c.appliedAt());
    }

    private static java.util.Comparator<String> fieldOrder() {
        var order = List.of("agency_name", "branch_code", "agent_type", "bond_type", "bond_amount", "bond_expiry", "insurance_claims_amount",
                "agreement_expiry", "address", "email", "contact_no", "status");
        return java.util.Comparator.comparingInt(order::indexOf);
    }

    private static boolean same(String a, String b) {
        if (a.equalsIgnoreCase(b)) {
            return true;
        }
        try {
            return !a.isEmpty() && !b.isEmpty() && new BigDecimal(a).compareTo(new BigDecimal(b)) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String shown(String field, String value) {
        if (value.isEmpty()) {
            return "";
        }
        return switch (field) {
            case "branch_code" -> org.unitByCodeOn(value, clock.today()).map(OrgDirectory.UnitRef::name).orElse(value);
            case "status" -> "INACTIVE".equalsIgnoreCase(value) ? "Inactive" : "Active";
            case "bond_type" -> "SURETY".equalsIgnoreCase(value) ? "Surety bond" : "CASH".equalsIgnoreCase(value) ? "Cash bond" : value;
            default -> value;
        };
    }
}
