package ph.gov.pcso.fas.identity.internal;

import org.springframework.beans.factory.ObjectProvider;
import ph.gov.pcso.fas.shared.security.SecurityEvents;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Server-side authorization (F §2). A permission is held for a scope when an ACTIVE grant effective today, of a
 * role containing the permission, covers that scope:
 * <ul>
 *   <li>org: the grant is unscoped, or the target unit is the grant's unit (or below it, if descendants are included);
 *   <li>fund: the grant has no fund restriction, or it names the target fund.
 * </ul>
 * A scope of {@link AccessGuard.Scope#ANY} (system-wide action) is satisfied only by grants with no org or fund
 * restriction. Denials are audited in their own transaction so they survive the caller's rollback.
 */
@Service
class AccessControlService implements AccessGuard {

    private final RoleGrantRepository grants;
    private final RoleRepository roles;
    private final FasUserRepository users;
    private final OrgScopeResolver orgScopes;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectProvider<SecurityEvents> security;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    AccessControlService(RoleGrantRepository grants, RoleRepository roles, FasUserRepository users,
            OrgScopeResolver orgScopes, BusinessClock clock, AuditTrail audit, ObjectProvider<SecurityEvents> security,
            org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.security = security;
        this.jdbc = jdbc;
        this.grants = grants;
        this.roles = roles;
        this.users = users;
        this.orgScopes = orgScopes;
        this.clock = clock;
        this.audit = audit;
    }

    @Override
    public void require(String permission, Scope scope) {
        if (!can(permission, scope)) {
            audit.recordIndependently(AuditEntry.of("identity", "authorization", "ACCESS_DENIED")
                    .outcome(AuditEntry.Outcome.DENIED).severity(AuditEntry.Severity.MEDIUM)
                    .reason(permission).after(Map.of("permission", permission, "scope", String.valueOf(scope)))
                    .build());
            security.getIfAvailable(() -> SecurityEvents.NONE).signal(SecurityEvents.Kind.ACCESS_DENIED, permission);
            throw new Errors.Forbidden(permission, describe(permission));
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, String> descriptions = new java.util.concurrent.ConcurrentHashMap<>();

    /** The permission's description from the catalogue, for the refusal message (cached; the catalogue changes only by migration). */
    private String describe(String permission) {
        try {
            return descriptions.computeIfAbsent(permission, p -> jdbc.sql("SELECT description FROM iam.permission WHERE code = :c")
                    .param("c", p).query(String.class).optional().orElse(""));
        } catch (RuntimeException e) {
            return "";
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean can(String permission, Scope scope) {
        var userId = RequestContext.current().actorUserId();
        return userId != null && userCan(userId, permission, scope);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean userCan(long userId, String permission, Scope scope) {
        // A disabled user holds nothing, including authority someone else would exercise on their behalf.
        if (!users.findById(userId).map(FasUser::isActive).orElse(false)) {
            return false;
        }
        var today = clock.today();
        var effective = grants.findEffective(userId, today);
        if (effective.isEmpty()) {
            return false;
        }
        var roleById = rolesById(effective);
        for (var g : effective) {
            var role = roleById.get(g.getRoleId());
            if (role == null || !role.isActive() || !role.getPermissions().contains(permission)) {
                continue;
            }
            if (covers(g, scope, today)) {
                return true;
            }
        }
        return false;
    }

    /** Permissions the current user holds today, regardless of scope (for presentation only, MP §3.2). */
    @Transactional(readOnly = true)
    public Set<String> effectivePermissions(long userId) {
        var effective = grants.findEffective(userId, clock.today());
        return rolesById(effective).values().stream().filter(Role::isActive)
                .flatMap(r -> r.getPermissions().stream()).collect(Collectors.toCollection(java.util.TreeSet::new));
    }

    boolean covers(RoleGrant g, Scope scope, java.time.LocalDate today) {
        boolean fundOk = g.getFundCode() == null || g.getFundCode().equals(scope.fundCode());
        if (!fundOk) {
            return false;
        }
        if (g.getOrgUnitId() == null) {
            return true;
        }
        return scope.orgUnitId() != null
                && orgScopes.covers(g.getOrgUnitId(), g.isIncludeDescendants(), scope.orgUnitId(), today);
    }

    private Map<Long, Role> rolesById(List<RoleGrant> effective) {
        var ids = effective.stream().map(RoleGrant::getRoleId).collect(Collectors.toSet());
        return roles.findAllById(ids).stream().collect(Collectors.toMap(Role::getId, Function.identity()));
    }
}
