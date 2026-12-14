package ph.gov.pcso.fas.identity.internal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * FAS user records. Users are created on first Entra ID sign-in with no roles, so signing in grants nothing by
 * itself. Disabling a user also deletes their sessions so access stops immediately (MP §3.4 revocation).
 */
@Service
class UserService {

    static final String READ = "iam:user:read";
    static final String MANAGE = "iam:user:manage";

    private final FasUserRepository users;
    private final AccessGuard access;
    private final AccessControlService accessControl;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final OrgScopeResolver orgScopes;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;

    UserService(FasUserRepository users, AccessGuard access, AccessControlService accessControl, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, FindByIndexNameSessionRepository<? extends Session> sessions,
            OrgScopeResolver orgScopes) {
        this.orgScopes = orgScopes;
        this.users = users;
        this.access = access;
        this.accessControl = accessControl;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.sessions = sessions;
    }

    /**
     * The signed-in user. {@code headOffice}: at least one active grant covers every office. {@code offices}: the
     * distinct offices (and fund, if limited) of the user's office-scoped grants, so screens can show and default
     * to where the user works (Inc 167).
     */
    record Me(UUID id, String displayName, String upn, Set<String> permissions, boolean headOffice, List<Office> offices) {
    }

    /**
     * An office a scoped grant names; {@code fundCode} is null when the grant covers all funds, and
     * {@code includeDescendants} says whether the offices below it are covered too.
     */
    record Office(UUID id, String code, String name, String fundCode, boolean includeDescendants) {
    }

    @Transactional(readOnly = true)
    public Me me() {
        var user = users.findById(currentUser.requireId()).orElseThrow(() -> new Errors.NotFound("User"));
        // A disabled user holds nothing (AccessControlService.userScope), so they get no offices either.
        var effective = user.isActive() ? accessControl.effectiveGrants(user.getId()) : List.<RoleGrant>of();
        boolean headOffice = effective.stream().anyMatch(g -> g.getOrgUnitId() == null);
        var offices = new java.util.LinkedHashMap<String, Office>();
        effective.stream().filter(g -> g.getOrgUnitId() != null).forEach(g -> {
            var key = g.getOrgUnitId() + ":" + g.getFundCode();
            var seen = offices.get(key);
            if (seen != null) {
                if (g.isIncludeDescendants() && !seen.includeDescendants()) {
                    offices.put(key, new Office(seen.id(), seen.code(), seen.name(), seen.fundCode(), true));
                }
                return;
            }
            orgScopes.summaryOf(g.getOrgUnitId()).ifPresent(u -> offices.put(key,
                    new Office(u.publicId(), u.code(), u.name(), g.getFundCode(), g.isIncludeDescendants())));
        });
        var sorted = offices.values().stream()
                .sorted(java.util.Comparator.comparing(Office::name, String.CASE_INSENSITIVE_ORDER)).toList();
        return new Me(user.getPublicId(), user.getDisplayName(), user.getUpn(),
                accessControl.effectivePermissions(user.getId()), headOffice, sorted);
    }

    /** {@code mobileNumber} is always masked: it is personal data and the UI only needs to know it exists. */
    record UserView(UUID id, UUID entraOid, String upn, String displayName, String email, String mobileNumber,
            String status, Instant lastLoginAt, String accountType) {
        static UserView of(FasUser u) {
            return new UserView(u.getPublicId(), u.getEntraOid(), u.getUpn(), u.getDisplayName(), u.getEmail(),
                    mask(u.getMobileNumber()), u.getStatus().name(), u.getLastLoginAt(), u.getAccountType().name());
        }

        static String mask(String mobile) {
            return mobile == null ? null : "*".repeat(Math.max(0, mobile.length() - 3)) + mobile.substring(Math.max(0, mobile.length() - 3));
        }
    }

    private static final java.util.regex.Pattern MOBILE = java.util.regex.Pattern.compile("\\+?[0-9]{10,15}");

    /** Sets or clears the SMS number (E.164 digits, e.g. +639171234567). */
    @Transactional
    public UserView setMobile(UUID userId, String mobile, String reason) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var value = mobile == null || mobile.isBlank() ? null : mobile.replaceAll("[\\s-]", "");
        if (value != null && !MOBILE.matcher(value).matches()) {
            throw new Errors.RuleViolation("INVALID_MOBILE", "Use the international format, e.g. +639171234567");
        }
        var user = users.findByPublicId(userId).orElseThrow(() -> new Errors.NotFound("User"));
        var before = UserView.of(user);
        user.setMobileNumber(value);
        audit.record(AuditEntry.of("identity", "users", "USER_MOBILE_CHANGED").object("FasUser", user.getPublicId())
                .reason(reason).before(before).after(UserView.of(user)).build());
        return UserView.of(user);
    }

    /** Called on successful Entra sign-in. Returns the internal user ID; audits first sign-in and every sign-in. */
    @Transactional
    public FasUser recordSignIn(UUID oid, String upn, String displayName, String email) {
        var now = clock.now();
        var existing = users.findByEntraOid(oid);
        var user = existing.orElseGet(() -> users.save(new FasUser(oid, upn, displayName, email, now)));
        if (existing.isEmpty()) {
            audit.record(AuditEntry.of("identity", "users", "USER_PROVISIONED").object("FasUser", user.getPublicId())
                    .after(UserView.of(user)).build());
        }
        user.refreshProfile(upn, displayName, email, now);
        audit.record(AuditEntry.of("identity", "authentication", user.isActive() ? "SIGN_IN" : "SIGN_IN_DISABLED_USER")
                .object("FasUser", user.getPublicId())
                .outcome(user.isActive() ? AuditEntry.Outcome.SUCCESS : AuditEntry.Outcome.DENIED)
                .severity(user.isActive() ? AuditEntry.Severity.INFO : AuditEntry.Severity.MEDIUM).build());
        return user;
    }

    @Transactional(readOnly = true)
    public Optional<FasUser> byOid(UUID oid) {
        return users.findByEntraOid(oid);
    }

    @Transactional(readOnly = true)
    public List<UserView> list() {
        access.require(READ);
        return users.findAllByOrderByDisplayNameAsc().stream().map(UserView::of).toList();
    }

    /** Pre-registers an Entra ID user (by object ID) so access can be requested before their first sign-in. */
    @Transactional
    public UserView register(UUID oid, String upn, String displayName, String email) {
        access.require(MANAGE);
        if (users.findByEntraOid(oid).isPresent()) {
            throw new Errors.Conflict("USER_EXISTS", "A user with this Entra object ID already exists");
        }
        var user = users.save(new FasUser(oid, upn, displayName, email, clock.now()));
        audit.record(AuditEntry.of("identity", "users", "USER_REGISTERED").object("FasUser", user.getPublicId())
                .after(UserView.of(user)).build());
        return UserView.of(user);
    }

    @Transactional
    public UserView setEnabled(UUID userId, boolean enabled, String reason) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var user = users.findByPublicId(userId).orElseThrow(() -> new Errors.NotFound("User"));
        var before = UserView.of(user);
        if (enabled) {
            user.enable();
        } else {
            user.disable();
            // Spring Session indexes sessions by principal name, which is the Entra oid (see SecurityConfig).
            sessions.findByPrincipalName(user.getEntraOid().toString()).keySet().forEach(sessions::deleteById);
        }
        audit.record(AuditEntry.of("identity", "users", enabled ? "USER_ENABLED" : "USER_DISABLED")
                .object("FasUser", user.getPublicId()).severity(AuditEntry.Severity.MEDIUM).reason(reason)
                .before(before).after(UserView.of(user)).build());
        return UserView.of(user);
    }
}
