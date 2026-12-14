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
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Branch-scoped access, core (Inc 162; TOR 1.6, 11.9, 27.2.10; F-security-model section 1, tests SEC-XBRANCH-CORE-*):
 * head office holds permissions for every office, a region head for the region's units, a branch user for the branch
 * and its satellite office only; SYSTEM permissions stay head office, SHARED reference data is open to every grant.
 *
 * <p>Structure: Head Office; Visayas region with Cebu branch (and its satellite) and Iloilo branch; Davao branch elsewhere.
 * Role ACCOUNTANT holds acct:report:read (OFFICE), acct:coa:read (SHARED) and acct:coa:manage (SYSTEM).
 */
@Tag("TOR-27.2.10")
@Tag("TOR-1.6")
class BranchScopeIT extends SqlServerIntegrationTest {

    static final String OFFICE = "acct:report:read", SHARED = "acct:coa:read", SYSTEM = "acct:coa:manage";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    OrgService org;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    AccessGuard access;
    @Autowired
    JdbcClient jdbc;

    final LocalDate today = LocalDate.now();
    final String suffix = Long.toString(System.nanoTime() % 100000);
    long admin, headOffice, regionHead, cebuUser, cebuPrizeUser, nobody;
    long ho, visayas, cebu, cebuSatellite, iloilo, davao;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var hoId = create("HO", "HEAD_OFFICE", null);
        var visId = create("VIS", "REGION", hoId);
        var cebuId = create("CEBU", "BRANCH", visId);
        var satId = create("CEBUSAT", "SATELLITE_OFFICE", cebuId);
        var iloId = create("ILO", "BRANCH", visId);
        var davId = create("DAV", "BRANCH", hoId);
        ho = id(hoId);
        visayas = id(visId);
        cebu = id(cebuId);
        cebuSatellite = id(satId);
        iloilo = id(iloId);
        davao = id(davId);

        headOffice = fx.user("Head Office Accountant");
        fx.activeGrant(headOffice, "ACCOUNTANT");
        regionHead = fx.user("Visayas Region Accountant");
        fx.activeGrant(regionHead, "ACCOUNTANT", visayas, true);
        cebuUser = fx.user("Cebu Branch Accountant");
        fx.activeGrant(cebuUser, "ACCOUNTANT", cebu, true);
        cebuPrizeUser = fx.user("Cebu Prize Fund Accountant");
        fx.activeGrant(cebuPrizeUser, "ACCOUNTANT", cebu, false, "PRIZE");
        nobody = fx.user("No Grant");
    }

    private UUID create(String code, String type, UUID parent) {
        return Actors.as(admin, () -> org.create(new OrgService.NewUnit(code + suffix, code + " name", type, parent,
                today.minusDays(30), "setup"))).id();
    }

    private long id(UUID unit) {
        return scopes.idOf(unit).orElseThrow();
    }

    @Test
    void headOfficeReachesEveryOffice() {
        var s = Actors.as(headOffice, () -> access.scopeOf(OFFICE));
        assertThat(s.everything()).isTrue();
        assertThat(s.allows(davao, "CHARITY")).isTrue();
    }

    @Test
    void aBranchUserReachesTheBranchAndItsSatelliteOnly() {
        var s = Actors.as(cebuUser, () -> access.requireAny(OFFICE));
        assertThat(s.everything()).isFalse();
        assertThat(s.orgUnitIds()).containsExactlyInAnyOrder(cebu, cebuSatellite);
        assertThat(s.allows(iloilo, "OPERATING")).isFalse();
        assertThat(s.allows(davao, "OPERATING")).isFalse();
    }

    @Test
    void aRegionHeadReachesTheRegionsBranches() {
        var s = Actors.as(regionHead, () -> access.scopeOf(OFFICE));
        assertThat(s.orgUnitIds()).containsExactlyInAnyOrder(visayas, cebu, cebuSatellite, iloilo);
    }

    @Test
    void aFundLimitedGrantReachesItsFundOnly() {
        var s = Actors.as(cebuPrizeUser, () -> access.scopeOf(OFFICE));
        assertThat(s.allows(cebu, "PRIZE")).isTrue();
        assertThat(s.allows(cebu, "CHARITY")).isFalse();
        assertThat(s.allows(cebuSatellite, "PRIZE")).as("no descendants on this grant").isFalse();
    }

    @Test
    void anotherBranchsRecordIsNotFoundAndOwnRecordIsAllowed() {
        Actors.as(cebuUser, () -> access.requireRecord(OFFICE, cebuSatellite, "OPERATING", "Journal"));
        assertThatThrownBy(() -> Actors.as(cebuUser, () -> access.requireRecord(OFFICE, davao, "OPERATING", "Journal")))
                .isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(nobody, () -> access.requireRecord(OFFICE, cebu, "OPERATING", "Journal")))
                .isInstanceOf(Errors.Forbidden.class);
        Actors.as(headOffice, () -> access.requireRecord(OFFICE, davao, "OPERATING", "Journal"));
    }

    @Test
    void systemPermissionsStayWithHeadOfficeAndSharedReferenceDataIsOpenToBranches() {
        assertThat(Actors.as(cebuUser, () -> access.can(SYSTEM, AccessGuard.Scope.ANY))).isFalse();
        assertThat(Actors.as(cebuUser, () -> access.scopeOf(SYSTEM)).isEmpty()).isTrue();
        assertThat(Actors.as(headOffice, () -> access.can(SYSTEM, AccessGuard.Scope.ANY))).isTrue();
        assertThat(Actors.as(cebuUser, () -> access.can(SHARED, AccessGuard.Scope.ANY))).isTrue();
        assertThat(Actors.as(cebuUser, () -> access.scopeOf(SHARED)).everything()).isTrue();
        // Office data checked the old way (system-wide) stays closed to branch users until the module filters by office.
        assertThat(Actors.as(cebuUser, () -> access.can(OFFICE, AccessGuard.Scope.ANY))).isFalse();
        assertThatThrownBy(() -> Actors.as(nobody, () -> access.requireAny(OFFICE))).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void theFilterReturnsOnlyTheBranchsRowsFromSqlServer() {
        var mine = java.util.List.of(ho, visayas, cebu, cebuSatellite, iloilo, davao);
        var cebuRows = Actors.as(cebuUser, () -> {
            var f = OfficeFilter.of(access.requireAny(OFFICE), "u.id", "sc");
            return jdbc.sql("SELECT u.id FROM org.org_unit u WHERE u.id IN (:mine) AND " + f.sql())
                    .param("mine", mine).params(f.params()).query(Long.class).list();
        });
        assertThat(cebuRows).containsExactlyInAnyOrder(cebu, cebuSatellite);
        var hoRows = Actors.as(headOffice, () -> {
            var f = OfficeFilter.of(access.requireAny(OFFICE), "u.id", "sc");
            return jdbc.sql("SELECT u.id FROM org.org_unit u WHERE u.id IN (:mine) AND " + f.sql())
                    .param("mine", mine).params(f.params()).query(Long.class).list();
        });
        assertThat(hoRows).containsExactlyInAnyOrderElementsOf(mine);
    }

    @Test
    void everyPermissionHasAKind() {
        var kinds = jdbc.sql("SELECT scope_kind, COUNT(*) FROM iam.permission GROUP BY scope_kind")
                .query((rs, n) -> java.util.Map.entry(rs.getString(1), rs.getInt(2))).list();
        assertThat(kinds).extracting(java.util.Map.Entry::getKey).containsOnly("SYSTEM", "SHARED", "OFFICE");
        assertThat(jdbc.sql("SELECT scope_kind FROM iam.permission WHERE code = 'org:unit:manage'").query(String.class).single())
                .isEqualTo("SYSTEM");
    }
}
