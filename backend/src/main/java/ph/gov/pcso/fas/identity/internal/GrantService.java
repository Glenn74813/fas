package ph.gov.pcso.fas.identity.internal;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.shared.time.EffectivePeriod;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Role grant lifecycle (MP §16, F §2): a request starts the {@value #WORKFLOW} approval workflow, with the grantee
 * excluded from acting (SOD-08) and the requester barred as initiator (SOD-01). When the workflow approves, the
 * grant is activated here after the toxic-combination check (SOD-10); a breach rolls the approval back.
 */
@Service
class GrantService {

    static final String REQUEST = "iam:grant:request";
    static final String APPROVE = "iam:grant:approve";
    static final String REVOKE = "iam:grant:revoke";
    static final String READ = "iam:grant:read";
    static final String WORKFLOW = "IAM_ROLE_GRANT";

    private final RoleGrantRepository grants;
    private final RoleRepository roles;
    private final FasUserRepository users;
    private final SodConflictRepository conflicts;
    private final OrgScopeResolver orgScopes;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final WorkflowApi workflow;

    GrantService(RoleGrantRepository grants, RoleRepository roles, FasUserRepository users,
            SodConflictRepository conflicts, OrgScopeResolver orgScopes, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, WorkflowApi workflow) {
        this.grants = grants;
        this.roles = roles;
        this.users = users;
        this.conflicts = conflicts;
        this.orgScopes = orgScopes;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.workflow = workflow;
    }

    record GrantRequest(UUID userId, String roleCode, UUID orgUnitId, boolean includeDescendants, String fundCode,
            LocalDate validFrom, LocalDate validTo, String reason) {
    }

    /** Snapshot used for audit before/after images and API responses. */
    record GrantSnapshot(UUID id, UUID userId, String roleCode, Long orgUnitId, boolean includeDescendants,
            String fundCode, LocalDate validFrom, LocalDate validTo, String status, Long requestedBy, Long decidedBy,
            String requestReason, String decisionReason) {
    }

    @Transactional
    public GrantSnapshot request(GrantRequest req) {
        access.require(REQUEST);
        if (req.reason() == null || req.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required for every access request");
        }
        var grantee = users.findByPublicId(req.userId()).orElseThrow(() -> new Errors.NotFound("User"));
        if (!grantee.isActive()) {
            throw new Errors.RuleViolation("USER_DISABLED", "Access cannot be requested for a disabled user");
        }
        var role = roles.findByCode(req.roleCode()).filter(Role::isActive)
                .orElseThrow(() -> new Errors.NotFound("Role " + req.roleCode()));
        Long orgUnitId = null;
        if (req.orgUnitId() != null) {
            orgUnitId = orgScopes.idOf(req.orgUnitId()).orElseThrow(() -> new Errors.NotFound("Org unit"));
        }
        var from = req.validFrom() == null ? clock.today() : req.validFrom();
        EffectivePeriod period;
        try {
            period = new EffectivePeriod(from, req.validTo());
        } catch (IllegalArgumentException ex) {
            throw new Errors.RuleViolation("INVALID_PERIOD", ex.getMessage());
        }
        if (req.validTo() != null && req.validTo().isBefore(clock.today())) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "The grant would already have expired");
        }
        var grant = grants.save(new RoleGrant(grantee.getId(), role.getId(), orgUnitId, req.includeDescendants(),
                blankToNull(req.fundCode()), period, currentUser.requireId(), clock.now(), req.reason().trim()));
        var snap = snapshot(grant, grantee, role);
        audit.record(AuditEntry.of("identity", "grants", "GRANT_REQUESTED").object("RoleGrant", grant.getPublicId())
                .reason(req.reason()).after(snap).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, grant.getPublicId().toString(),
                "Grant " + role.getName() + " to " + (grantee.getDisplayName() == null ? "user" : grantee.getDisplayName())
                        + (orgUnitId == null ? "" : " (scoped)"),
                null, null, null, null, Set.of(grantee.getId())));
        return snap;
    }

    /** Applies the workflow outcome to the grant. Runs inside the final approver's transaction. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var grant = grants.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow(() -> new Errors.NotFound("Grant"));
        var before = snapshot(grant);
        switch (e.outcome()) {
            case APPROVED -> {
                long approverId = e.actorUserId();
                var held = grants.findByUserIdAndStatusIn(grant.getUserId(), EnumSet.of(RoleGrant.Status.ACTIVE)).stream()
                        .filter(g -> !g.getId().equals(grant.getId()))
                        .map(g -> new GrantPolicy.HeldGrant(g.getRoleId(), roleCode(g.getRoleId()), g.period()))
                        .toList();
                var breaches = GrantPolicy.checkApproval(approverId,
                        grant.getRequestedBy() == null ? -1 : grant.getRequestedBy(), grant.getUserId(), grant.getRoleId(),
                        grant.period(), held, conflicts.findAll().stream().map(SodConflict::toPolicy).toList());
                if (!breaches.isEmpty()) {
                    var first = breaches.get(0);
                    audit.recordIndependently(AuditEntry.of("identity", "grants", "GRANT_APPROVAL_BLOCKED")
                            .object("RoleGrant", grant.getPublicId()).outcome(AuditEntry.Outcome.DENIED)
                            .severity(AuditEntry.Severity.HIGH).reason(first.rule() + ": " + first.message())
                            .after(breaches).alert().build());
                    throw new Errors.SodViolation(first.rule(), first.message() + ". Reject the request instead.");
                }
                grant.approve(approverId, clock.now(), e.reason());
            }
            case REJECTED -> grant.reject(e.actorUserId(), clock.now(), e.reason());
            case RETURNED -> grant.reject(e.actorUserId(), clock.now(), "Returned for correction: " + e.reason());
            case CANCELLED -> grant.withdraw(clock.now(), e.reason());
        }
        audit.record(AuditEntry.of("identity", "grants", "GRANT_" + grant.getStatus().name())
                .object("RoleGrant", grant.getPublicId()).severity(AuditEntry.Severity.MEDIUM).reason(e.reason())
                .before(before).after(snapshot(grant)).build());
    }

    @Transactional
    public GrantSnapshot revoke(UUID grantId, String reason) {
        access.require(REVOKE);
        requireReason(reason);
        var grant = grants.lockByPublicId(grantId).orElseThrow(() -> new Errors.NotFound("Grant"));
        var before = snapshot(grant);
        grant.revoke(clock.today().minusDays(1), reason.trim());
        var after = snapshot(grant);
        audit.record(AuditEntry.of("identity", "grants", "GRANT_REVOKED").object("RoleGrant", grantId)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).before(before).after(after).build());
        return after;
    }

    record RoleView(String code, String name, String description, boolean active, java.util.Set<String> permissions) {
    }

    @Transactional(readOnly = true)
    public List<RoleView> roles() {
        access.require("iam:role:read");
        return roles.findAllByOrderByCodeAsc().stream()
                .map(r -> new RoleView(r.getCode(), r.getName(), r.getDescription(), r.isActive(), r.getPermissions()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<GrantSnapshot> pending() {
        access.require(READ);
        return grants.findByStatusOrderByRequestedAtAsc(RoleGrant.Status.PENDING_APPROVAL).stream()
                .map(this::snapshot).toList();
    }

    @Transactional(readOnly = true)
    public List<GrantSnapshot> forUser(UUID userId) {
        access.require(READ);
        var user = users.findByPublicId(userId).orElseThrow(() -> new Errors.NotFound("User"));
        return grants.findByUserIdOrderByRequestedAtDesc(user.getId()).stream().map(this::snapshot).toList();
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required",
                    List.of(new DomainException.Violation("reason", "REQUIRED", "Enter a reason")));
        }
    }

    private String roleCode(long roleId) {
        return roles.findById(roleId).map(Role::getCode).orElse("?");
    }

    private GrantSnapshot snapshot(RoleGrant g) {
        return snapshot(g, users.findById(g.getUserId()).orElseThrow(), roles.findById(g.getRoleId()).orElseThrow());
    }

    private static GrantSnapshot snapshot(RoleGrant g, FasUser user, Role role) {
        return new GrantSnapshot(g.getPublicId(), user.getPublicId(), role.getCode(), g.getOrgUnitId(),
                g.isIncludeDescendants(), g.getFundCode(), g.period().from(), g.period().to(), g.getStatus().name(),
                g.getRequestedBy(), g.getDecidedBy(), g.getRequestReason(), g.getDecisionReason());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
