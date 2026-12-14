package ph.gov.pcso.fas.identity.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Test data for integration tests in any module: users and directly-activated grants. Lives in the identity
 * package so it can use the package-private entities; never part of production code.
 */
public final class IdentityFixtures {

    private final FasUserRepository users;
    private final RoleRepository roles;
    private final RoleGrantRepository grants;
    private final TransactionTemplate tx;

    public IdentityFixtures(ApplicationContext ctx) {
        this.users = ctx.getBean(FasUserRepository.class);
        this.roles = ctx.getBean(RoleRepository.class);
        this.grants = ctx.getBean(RoleGrantRepository.class);
        this.tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    }

    /** Creates an active user (synthetic test data) and returns its internal ID. */
    public long user(String name) {
        var address = name.toLowerCase().replace(' ', '.') + "@test.invalid";
        return tx.execute(s -> users.save(new FasUser(UUID.randomUUID(), address, name, address, Instant.now())).getId());
    }

    public UUID publicId(long userId) {
        return tx.execute(s -> users.findById(userId).orElseThrow().getPublicId());
    }

    /** An unscoped grant that is active from today, created without the approval flow (test setup only). */
    public void activeGrant(long userId, String roleCode) {
        activeGrant(userId, roleCode, null, false);
    }

    public void activeGrant(long userId, String roleCode, Long orgUnitId, boolean includeDescendants) {
        activeGrant(userId, roleCode, orgUnitId, includeDescendants, null);
    }

    /** A grant limited to an office (with or without the units below it) and/or a fund, active from today. */
    public void activeGrant(long userId, String roleCode, Long orgUnitId, boolean includeDescendants, String fundCode) {
        tx.executeWithoutResult(s -> {
            var role = roles.findByCode(roleCode).orElseThrow();
            var g = RoleGrant.bootstrap(userId, role.getId(), LocalDate.now().minusDays(1), Instant.now());
            if (orgUnitId != null || fundCode != null) {
                g = new RoleGrant(userId, role.getId(), orgUnitId, includeDescendants, fundCode,
                        ph.gov.pcso.fas.shared.time.EffectivePeriod.openFrom(LocalDate.now().minusDays(1)), null,
                        Instant.now(), "test fixture");
                g.approve(user("Fixture Approver " + UUID.randomUUID()), Instant.now(), "test fixture");
            }
            grants.save(g);
        });
    }
}
