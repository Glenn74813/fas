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

    DefinitionService(WorkflowDefinitionRepository definitions, WorkflowVersionRepository versions,
            WorkflowStepRepository steps, PermissionCatalog permissions, ReferenceData reference, AccessGuard access,
            BusinessClock clock, AuditTrail audit) {
        this.definitions = definitions;
        this.versions = versions;
        this.steps = steps;
        this.permissions = permissions;
        this.reference = reference;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    record StepSpec(int stepNo, String name, String approverPermission, BigDecimal minAmount, String fundCode,
            Integer slaHours, String escalationPermission) {
    }

    record VersionView(UUID id, int versionNo, LocalDate effectiveFrom, String status, boolean inForce,
            String proposalReason, String decisionReason, Long proposedBy, Long decidedBy, List<StepSpec> steps) {
    }

    record DefinitionView(String documentType, String name, String description, List<VersionView> versions) {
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
            steps.save(new WorkflowStep(version.getId(), s.stepNo(), s.name().trim(), s.approverPermission(),
                    s.minAmount(), blankToNull(s.fundCode()), s.slaHours(), blankToNull(s.escalationPermission())));
        }
        var view = view(version, false);
        audit.record(AuditEntry.of("workflow", "definitions", "WF_VERSION_PROPOSED").object("WorkflowVersion", version.getPublicId())
                .reason(reason).after(Map.of("documentType", documentType, "version", view)).build());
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
        }
        if (specs.stream().noneMatch(s -> s.minAmount() == null && (s.fundCode() == null || s.fundCode().isBlank()))) {
            problems.add(new DomainException.Violation("steps", "NO_BASE_STEP",
                    "At least one step must apply to every document (no minimum amount and no fund filter)"));
        }
        return problems;
    }

    private VersionView view(WorkflowVersion v, boolean inForce) {
        var specs = steps.findByVersionIdOrderByStepNoAsc(v.getId()).stream()
                .map(s -> new StepSpec(s.getStepNo(), s.getName(), s.getApproverPermission(), s.getMinAmount(),
                        s.getFundCode(), s.getSlaHours(), s.getEscalationPermission()))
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
