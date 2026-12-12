package ph.gov.pcso.fas.workflow.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reference.ReferenceData;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.PermissionCatalog;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Workflow definitions and their versions (TOR 1.18 configurable routing, 27.5.10 workflow definition page).
 * A new routing takes effect only after someone other than its proposer approves it (SOD-06), from a stated date;
 * running instances keep the version they started with. Document types themselves are introduced by the
 * migrations of the module that owns the document.
 */
@Service
class DefinitionService {

    static final String READ = "wf:definition:read";
    static final String MANAGE = "wf:definition:manage";
    static final String APPROVE = "wf:definition:approve";
    static final int MAX_STEPS = 10;

    private final WorkflowDefinitionRepository definitions;
    private final WorkflowVersionRepository versions;
    private final WorkflowStepRepository steps;
    private final PermissionCatalog permissions;
    private final ReferenceData reference;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    private final WorkflowEscalationTierRepository tiers;
    private final ph.gov.pcso.fas.shared.security.UserDirectory users;

    DefinitionService(WorkflowDefinitionRepository definitions, WorkflowVersionRepository versions,
            WorkflowStepRepository steps, PermissionCatalog permissions, ReferenceData reference, AccessGuard access,
            BusinessClock clock, AuditTrail audit, WorkflowEscalationTierRepository tiers,
            ph.gov.pcso.fas.shared.security.UserDirectory users) {
        this.tiers = tiers;
        this.users = users;
        this.definitions = definitions;
        this.versions = versions;
        this.steps = steps;
        this.permissions = permissions;
        this.reference = reference;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    /**
     * One level: who approves, from what amount, for which fund, the SLA in working hours, who it escalates to at the due
     * time, when the approvers are reminded (a share of the SLA) and the escalation tiers after that.
     */
    record StepSpec(int stepNo, String name, String approverPermission, BigDecimal minAmount, String fundCode,
            Integer slaHours, String escalationPermission, Integer reminderPercent, List<TierSpec> tiers) {

        StepSpec(int stepNo, String name, String approverPermission, BigDecimal minAmount, String fundCode, Integer slaHours,
                String escalationPermission) {
            this(stepNo, name, approverPermission, minAmount, fundCode, slaHours, escalationPermission, null, List.of());
        }

        List<TierSpec> tierList() {
            return tiers == null ? List.of() : tiers;
        }
    }

    /**
     * An escalation tier: after {@code afterHours} working hours from the task's opening, {@code NOTIFY} or
     * {@code REASSIGN} to the holders of {@code targetPermission} or to the person {@code targetUserId}; a notification may
     * repeat every {@code repeatHours}. {@code targetUserName} is filled on reading.
     */
    record TierSpec(int tierNo, int afterHours, String action, String targetPermission, UUID targetUserId, Integer repeatHours,
            String targetUserName) {
    }

    record VersionView(UUID id, int versionNo, LocalDate effectiveFrom, String status, boolean inForce,
            String proposalReason, String decisionReason, Long proposedBy, Long decidedBy, List<StepSpec> steps) {
    }

    record DefinitionView(String documentType, String name, String description, List<VersionView> versions) {
    }

    /** The permissions a level can name, for the routing form to list. */
    @Transactional(readOnly = true)
    public List<PermissionCatalog.Entry> permissions() {
        access.require(READ);
        return permissions.all();
    }

    @Transactional(readOnly = true)
    public List<DefinitionView> list() {
        access.require(READ);
        var today = clock.today();
        return definitions.findAllByOrderByDocumentTypeAsc().stream().map(d -> {
            var inForce = versions.findInForce(d.getId(), today).stream().findFirst().map(WorkflowVersion::getId).orElse(null);
            var vs = versions.findByDefinitionIdOrderByVersionNoDesc(d.getId()).stream()
                    .map(v -> view(v, v.getId().equals(inForce))).toList();
            return new DefinitionView(d.getDocumentType(), d.getName(), d.getDescription(), vs);
        }).toList();
    }

    /** Tells approvers and proposers about routing changes (TOR 8.1). */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;

    private void publish(Object event) {
        if (events != null) {
            events.publishEvent(event);
        }
    }

    @Transactional
    public VersionView propose(String documentType, LocalDate effectiveFrom, String reason, List<StepSpec> specs) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason and authority for the routing change");
        }
        var definition = definitions.findByDocumentType(documentType).orElseThrow(() -> new Errors.NotFound("Workflow " + documentType));
        var from = effectiveFrom == null ? clock.today() : effectiveFrom;
        if (from.isBefore(clock.today())) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_IN_PAST", "Routing changes cannot take effect in the past");
        }
        var problems = validate(specs);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_STEPS", "The steps are not valid", problems);
        }
        var version = versions.save(new WorkflowVersion(definition.getId(), versions.maxVersionNo(definition.getId()) + 1,
                from, actor(), clock.now(), reason.trim()));
        for (var s : specs) {
            var step = steps.save(new WorkflowStep(version.getId(), s.stepNo(), s.name().trim(), s.approverPermission(),
                    s.minAmount(), blankToNull(s.fundCode()), s.slaHours(), blankToNull(s.escalationPermission()), s.reminderPercent()));
            for (var t : s.tierList()) {
                Long user = t.targetUserId() == null ? null : users.findByPublicId(t.targetUserId()).orElseThrow().id();
                tiers.save(new WorkflowEscalationTier(step.getId(), t.tierNo(), t.afterHours(), WorkflowEscalationTier.Action.valueOf(t.action()),
                        user == null ? blankToNull(t.targetPermission()) : null, user, t.repeatHours()));
            }
        }
        var view = view(version, false);
        audit.record(AuditEntry.of("workflow", "definitions", "WF_VERSION_PROPOSED").object("WorkflowVersion", version.getPublicId())
                .reason(reason).after(Map.of("documentType", documentType, "version", view)).build());
        publish(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Awaiting("Approval routing of " + definition.getName() + ", version "
                + version.getVersionNo() + " from " + from, APPROVE, ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY, actor(), "/workflow"));
        return view;
    }

    @Transactional
    public VersionView decide(UUID versionId, boolean approve, String reason) {
        access.require(APPROVE);
        var version = versions.findByPublicId(versionId).orElseThrow(() -> new Errors.NotFound("Workflow version"));
        long actor = actor();
        if (version.getProposedBy() != null && version.getProposedBy() == actor) {
            audit.recordIndependently(AuditEntry.of("workflow", "definitions", "WF_VERSION_APPROVAL_BLOCKED")
                    .object("WorkflowVersion", versionId).outcome(AuditEntry.Outcome.DENIED)
                    .severity(AuditEntry.Severity.HIGH).reason("SOD-06").alert().build());
            throw new Errors.SodViolation("SOD-06", "The proposer of a routing change cannot approve it");
        }
        if (!approve && (reason == null || reason.isBlank())) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required to reject");
        }
        version.decide(approve, actor, clock.now(), reason == null ? null : reason.trim());
        var view = view(version, false);
        audit.record(AuditEntry.of("workflow", "definitions", approve ? "WF_VERSION_APPROVED" : "WF_VERSION_REJECTED")
                .object("WorkflowVersion", versionId).severity(AuditEntry.Severity.MEDIUM).reason(reason).after(view).build());
        if (version.getProposedBy() != null) {
            var name = definitions.findById(version.getDefinitionId()).map(WorkflowDefinition::getName).orElse("a document");
            publish(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided("Approval routing of " + name + ", version " + version.getVersionNo(),
                    approve, reason == null || reason.isBlank() ? null : reason.trim(), version.getProposedBy(), actor, "/workflow"));
        }
        return view;
    }

    List<DomainException.Violation> validate(List<StepSpec> specs) {
        var problems = new ArrayList<DomainException.Violation>();
        if (specs == null || specs.isEmpty() || specs.size() > MAX_STEPS) {
            problems.add(new DomainException.Violation("steps", "COUNT", "Between 1 and " + MAX_STEPS + " steps are required"));
            return problems;
        }
        for (int i = 0; i < specs.size(); i++) {
            var s = specs.get(i);
            var at = "steps[" + i + "]";
            if (s.stepNo() != i + 1) {
                problems.add(new DomainException.Violation(at + ".stepNo", "ORDER", "Steps must be numbered 1, 2, 3 … in order"));
            }
            if (s.name() == null || s.name().isBlank() || s.name().length() > 200) {
                problems.add(new DomainException.Violation(at + ".name", "REQUIRED", "Each step needs a name"));
            }
            if (!permissions.exists(s.approverPermission())) {
                problems.add(new DomainException.Violation(at + ".approverPermission", "UNKNOWN", "Unknown permission " + s.approverPermission()));
            }
            if (s.escalationPermission() != null && !s.escalationPermission().isBlank() && !permissions.exists(s.escalationPermission())) {
                problems.add(new DomainException.Violation(at + ".escalationPermission", "UNKNOWN", "Unknown permission " + s.escalationPermission()));
            }
            if (s.minAmount() != null && s.minAmount().signum() < 0) {
                problems.add(new DomainException.Violation(at + ".minAmount", "NEGATIVE", "Minimum amount cannot be negative"));
            }
            if (s.fundCode() != null && !s.fundCode().isBlank() && !reference.fundIsActive(s.fundCode())) {
                problems.add(new DomainException.Violation(at + ".fundCode", "UNKNOWN", "Unknown fund " + s.fundCode()));
            }
            if (s.slaHours() != null && (s.slaHours() < 1 || s.slaHours() > 24 * 90)) {
                problems.add(new DomainException.Violation(at + ".slaHours", "RANGE", "SLA must be between 1 hour and 90 days"));
            }
            if (s.reminderPercent() != null && (s.slaHours() == null || s.reminderPercent() < 10 || s.reminderPercent() > 99)) {
                problems.add(new DomainException.Violation(at + ".reminderPercent", "RANGE",
                        "A reminder is sent at 10% to 99% of the SLA, so the level needs an SLA"));
            }
            validateTiers(s.tierList(), at, problems);
        }
        if (specs.stream().noneMatch(s -> s.minAmount() == null && (s.fundCode() == null || s.fundCode().isBlank()))) {
            problems.add(new DomainException.Violation("steps", "NO_BASE_STEP",
                    "At least one step must apply to every document (no minimum amount and no fund filter)"));
        }
        return problems;
    }

    private void validateTiers(List<TierSpec> list, String at, List<DomainException.Violation> problems) {
        if (list.size() > 5) {
            problems.add(new DomainException.Violation(at + ".tiers", "COUNT", "At most five escalation tiers per level"));
            return;
        }
        for (int j = 0; j < list.size(); j++) {
            var t = list.get(j);
            var tat = at + ".tiers[" + j + "]";
            if (t.tierNo() != j + 1) {
                problems.add(new DomainException.Violation(tat + ".tierNo", "ORDER", "Tiers are numbered 1, 2, 3 … in order"));
            }
            if (t.afterHours() < 1 || t.afterHours() > 2160) {
                problems.add(new DomainException.Violation(tat + ".afterHours", "RANGE", "A tier fires after 1 to 2,160 working hours"));
            }
            if (!"NOTIFY".equals(t.action()) && !"REASSIGN".equals(t.action())) {
                problems.add(new DomainException.Violation(tat + ".action", "UNKNOWN", "A tier notifies or reassigns"));
            }
            boolean perm = t.targetPermission() != null && !t.targetPermission().isBlank();
            if (perm == (t.targetUserId() != null)) {
                problems.add(new DomainException.Violation(tat + ".target", "REQUIRED", "A tier goes to either the holders of a permission or one person"));
            } else if (perm && !permissions.exists(t.targetPermission())) {
                problems.add(new DomainException.Violation(tat + ".targetPermission", "UNKNOWN", "Unknown permission " + t.targetPermission()));
            } else if (!perm && users.findByPublicId(t.targetUserId()).filter(ph.gov.pcso.fas.shared.security.UserDirectory.UserRef::active).isEmpty()) {
                problems.add(new DomainException.Violation(tat + ".targetUserId", "UNKNOWN", "Choose an active user"));
            }
            if (t.repeatHours() != null && (t.repeatHours() < 1 || t.repeatHours() > 720 || !"NOTIFY".equals(t.action()))) {
                problems.add(new DomainException.Violation(tat + ".repeatHours", "RANGE", "Only a notification repeats, every 1 to 720 working hours"));
            }
            if (j > 0 && t.afterHours() <= list.get(j - 1).afterHours()) {
                problems.add(new DomainException.Violation(tat + ".afterHours", "ORDER", "Each tier fires later than the one before"));
            }
        }
    }

    private VersionView view(WorkflowVersion v, boolean inForce) {
        var specs = steps.findByVersionIdOrderByStepNoAsc(v.getId()).stream()
                .map(s -> new StepSpec(s.getStepNo(), s.getName(), s.getApproverPermission(), s.getMinAmount(),
                        s.getFundCode(), s.getSlaHours(), s.getEscalationPermission(), s.getReminderPercent(),
                        tiers.findByStepIdOrderByTierNoAsc(s.getId()).stream().map(t -> {
                            var u = t.getTargetUserId() == null ? null : users.find(t.getTargetUserId()).orElse(null);
                            return new TierSpec(t.getTierNo(), t.getAfterHours(), t.getAction().name(), t.getTargetPermission(),
                                    u == null ? null : u.publicId(), t.getRepeatHours(), u == null ? null : u.displayName());
                        }).toList()))
                .toList();
        return new VersionView(v.getPublicId(), v.getVersionNo(), v.getEffectiveFrom(), v.getStatus().name(), inForce,
                v.getProposalReason(), v.getDecisionReason(), v.getProposedBy(), v.getDecidedBy(), specs);
    }

    private static long actor() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
