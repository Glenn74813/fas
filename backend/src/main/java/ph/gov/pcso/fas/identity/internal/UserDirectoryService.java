package ph.gov.pcso.fas.identity.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.PermissionCatalog;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Identity's answers to {@link UserDirectory} and {@link PermissionCatalog} for lower modules. Internal port: no permission check. */
@Service
class UserDirectoryService implements UserDirectory, PermissionCatalog {

    private final FasUserRepository users;
    private final RoleRepository roles;
    private final RoleGrantRepository grants;
    private final PermissionRepository permissions;
    private final AccessControlService accessControl;
    private final BusinessClock clock;

    UserDirectoryService(FasUserRepository users, RoleRepository roles, RoleGrantRepository grants,
            PermissionRepository permissions, AccessControlService accessControl, BusinessClock clock) {
        this.users = users;
        this.roles = roles;
        this.grants = grants;
        this.permissions = permissions;
        this.accessControl = accessControl;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> rolesHolding(String permissionCode) {
        return roles.findAllByOrderByCodeAsc().stream().filter(r -> r.isActive() && r.getPermissions().contains(permissionCode))
                .map(Role::getName).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PermissionCatalog.Entry> all() {
        return permissions.findAll().stream().map(p -> new PermissionCatalog.Entry(p.getCode(), p.getModule(), p.getDescription()))
                .sorted(java.util.Comparator.comparing(PermissionCatalog.Entry::module).thenComparing(PermissionCatalog.Entry::code)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserRef> find(long userId) {
        return users.findById(userId).map(UserDirectoryService::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserRef> findByPublicId(UUID publicId) {
        return users.findByPublicId(publicId).map(UserDirectoryService::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserRef> findByUpn(String upn) {
        if (upn == null || upn.isBlank()) {
            return Optional.empty();
        }
        var active = users.findByUpnIgnoreCase(upn.trim()).stream().filter(FasUser::isActive).toList();
        return active.size() == 1 ? Optional.of(ref(active.getFirst())) : Optional.empty(); // never guess between two accounts
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserRef> holders(String permission, AccessGuard.Scope scope) {
        var roleIds = roles.findAll().stream().filter(r -> r.isActive() && r.getPermissions().contains(permission))
                .map(Role::getId).toList();
        if (roleIds.isEmpty()) {
            return List.of();
        }
        var today = clock.today();
        var userIds = grants.findEffectiveForRoles(roleIds, today).stream()
                .filter(g -> accessControl.covers(g, scope, today))
                .map(RoleGrant::getUserId).collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        var byId = new LinkedHashMap<Long, UserRef>();
        users.findAllById(userIds).stream().filter(FasUser::isActive).forEach(u -> byId.put(u.getId(), ref(u)));
        return List.copyOf(byId.values());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean exists(String permissionCode) {
        return permissionCode != null && permissions.existsById(permissionCode);
    }

    private static UserRef ref(FasUser u) {
        return new UserRef(u.getId(), u.getPublicId(), u.getDisplayName(), u.getEmail(), u.getMobileNumber(), u.isActive());
    }
}
