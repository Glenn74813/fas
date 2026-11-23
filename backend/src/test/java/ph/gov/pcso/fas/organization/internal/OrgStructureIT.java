package ph.gov.pcso.fas.organization.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** Effective-dated structure (TOR 1.2-1.4, 2.1.2-2.1.4, 10.1.2-10.1.4) and branch-scoped access. */
@Tag("TOR-1.3")
@Tag("MP-5.3-17")
class OrgStructureIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    OrgService org;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    AccessGuard access;

    long admin;
    final LocalDate today = LocalDate.now();
    final String suffix = Long.toString(System.nanoTime() % 100000);

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
    }

    private OrgService.UnitNode create(String code, String type, UUID parent) {
        return Actors.as(admin, () -> org.create(new OrgService.NewUnit(code + suffix, code + " name", type, parent,
                today.minusDays(30), "setup")));
    }

    @Test
    void reorganizationKeepsTheStructureAsItWasBefore() {
        var ho = create("HO", "HEAD_OFFICE", null);
        var vis = create("VIS", "DEPARTMENT", ho.id());
        var min = create("MIN", "DEPARTMENT", ho.id());
        var branch = create("CEBU", "BRANCH", vis.id());
        var moveDate = today.plusDays(10);

        Actors.as(admin, () -> org.change(branch.id(), new OrgService.UnitChange(null, null, min.id(), false, moveDate,
                "Reassigned by board resolution (test)")));

        var before = Actors.as(admin, () -> org.structure(moveDate.minusDays(1)));
        var after = Actors.as(admin, () -> org.structure(moveDate));
        assertThat(before).filteredOn(n -> n.id().equals(branch.id())).singleElement()
                .extracting(OrgService.UnitNode::parentId).isEqualTo(vis.id());
        assertThat(after).filteredOn(n -> n.id().equals(branch.id())).singleElement()
                .extracting(OrgService.UnitNode::parentId).isEqualTo(min.id());
        assertThat(Actors.as(admin, () -> org.history(branch.id()))).hasSize(2);
    }

    @Test
    void historyIsNeverRewritten() {
        var ho = create("HO2", "HEAD_OFFICE", null);
        assertThatThrownBy(() -> Actors.as(admin, () -> org.change(ho.id(), new OrgService.UnitChange("Renamed", null, null,
                false, today.minusDays(60), "backdated"))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "EFFECTIVE_DATE_TOO_EARLY");
    }

    @Test
    void aUnitCannotBeMovedUnderItsOwnDescendant() {
        var ho = create("HO3", "HEAD_OFFICE", null);
        var dept = create("D3", "DEPARTMENT", ho.id());
        assertThatThrownBy(() -> Actors.as(admin, () -> org.change(ho.id(), new OrgService.UnitChange(null, null, dept.id(),
                false, today.plusDays(1), "cycle"))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "ORG_CYCLE");
    }

    @Test
    void branchScopedGrantsCoverDescendantsOnlyWhenAsked() {
        var ho = create("HO4", "HEAD_OFFICE", null);
        var region = create("R4", "REGION", ho.id());
        var branch = create("B4", "BRANCH", region.id());
        var other = create("O4", "BRANCH", ho.id());
        long regionId = scopes.idOf(region.id()).orElseThrow();
        long branchId = scopes.idOf(branch.id()).orElseThrow();
        long otherId = scopes.idOf(other.id()).orElseThrow();

        var fx = new IdentityFixtures(ctx);
        var regional = fx.user("Regional Reader");
        fx.activeGrant(regional, "AUDITOR", regionId, true);
        var local = fx.user("Region Office Reader");
        fx.activeGrant(local, "AUDITOR", regionId, false);

        assertThat(Actors.as(regional, () -> access.can("aud:audit:read", AccessGuard.Scope.orgUnit(branchId)))).isTrue();
        assertThat(Actors.as(regional, () -> access.can("aud:audit:read", AccessGuard.Scope.orgUnit(otherId)))).isFalse();
        assertThat(Actors.as(local, () -> access.can("aud:audit:read", AccessGuard.Scope.orgUnit(regionId)))).isTrue();
        assertThat(Actors.as(local, () -> access.can("aud:audit:read", AccessGuard.Scope.orgUnit(branchId)))).isFalse();
        // A scoped grant never satisfies a system-wide action.
        assertThat(Actors.as(regional, () -> access.can("aud:audit:read", AccessGuard.Scope.ANY))).isFalse();
    }

    @Test
    void closingRequiresChildrenToBeMovedFirst() {
        var ho = create("HO5", "HEAD_OFFICE", null);
        create("C5", "BRANCH", ho.id());
        assertThatThrownBy(() -> Actors.as(admin, () -> org.close(ho.id(), today, "closing")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "UNIT_HAS_CHILDREN");
    }
}
