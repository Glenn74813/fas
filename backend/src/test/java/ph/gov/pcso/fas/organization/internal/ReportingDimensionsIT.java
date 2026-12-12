package ph.gov.pcso.fas.organization.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** Offices classified by sector, department, region and branch for reporting (TOR 1.2). The structure is synthetic. */
class ReportingDimensionsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ReportingDimensionService dims;
    @Autowired
    JdbcClient jdbc;

    @Test
    void officesTakeTheirDimensionsFromTheStructureOrAnAssignment() {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var org = new OrgFixtures(ctx);
        var from = LocalDate.of(2020, 1, 1);
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var sector = org.typed(admin, "SEC" + sfx, "SECTOR", null, from);
        var dept = org.typed(admin, "DEP" + sfx, "DEPARTMENT", sector, from);
        var branch = org.typed(admin, "BR" + sfx, "BRANCH", dept, from);
        var desk = org.typed(admin, "DSK" + sfx, "UNIT", branch, from);
        var region = org.typed(admin, "REG" + sfx, "REGION", null, from);

        // from the structure: the desk falls under the branch, the department and the sector
        var bySector = dims.filter(sector);
        assertThat(bySector.dimension()).isEqualTo("SECTOR");
        assertThat(bySector.unitIds()).contains(id(sector), id(dept), id(branch), id(desk)).doesNotContain(id(region));
        assertThat(dims.filter(branch).unitIds()).containsExactlyInAnyOrder(id(branch), id(desk));
        assertThat(dims.filter(region).unitIds()).containsExactly(id(region));

        // an assignment across the structure: the branch (and the desk under it) placed in the region
        Actors.as(admin, () -> dims.assign(branch, "REGION", new ReportingDimensionService.AssignInput(region, "Office order 2026-01 (test)")));
        assertThat(dims.filter(region).unitIds()).contains(id(branch), id(desk));
        assertThat(dims.filter(sector).unitIds()).as("still in its sector").contains(id(desk));
        assertThat(jdbc.sql("SELECT region_name FROM org.v_unit WHERE id = :id").param("id", id(desk)).query(String.class).single())
                .isEqualTo(jdbc.sql("SELECT name FROM org.v_unit WHERE id = :id").param("id", id(region)).query(String.class).single());
        assertThat(Actors.as(admin, () -> dims.of(desk))).filteredOn(d -> d.dimension().equals("REGION")).singleElement()
                .satisfies(d -> assertThat(d.assigned()).isFalse()); // inherited from the branch's assignment
        assertThat(Actors.as(admin, () -> dims.of(branch))).filteredOn(d -> d.dimension().equals("REGION")).singleElement()
                .satisfies(d -> assertThat(d.assigned()).isTrue());

        // only a unit of the dimension's kind; a plain unit is not a dimension
        assertThatThrownBy(() -> Actors.as(admin, () -> dims.assign(branch, "REGION", new ReportingDimensionService.AssignInput(sector, "wrong"))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> dims.filter(desk)).isInstanceOf(Errors.RuleViolation.class);

        Actors.as(admin, () -> dims.clear(branch, "REGION"));
        assertThat(dims.filter(region).unitIds()).doesNotContain(id(desk));
    }

    @Autowired
    OrgService orgService;

    @Test
    void placementsAreEffectiveDatedAndReportsChooseTheStructureOfTheirDate() {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var org = new OrgFixtures(ctx);
        var from = LocalDate.of(2020, 1, 1);
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var sectorA = org.typed(admin, "SA" + sfx, "SECTOR", null, from);
        var sectorB = org.typed(admin, "SB" + sfx, "SECTOR", null, from);
        var office = org.typed(admin, "OF" + sfx, "UNIT", null, from);
        var mid2022 = LocalDate.of(2022, 6, 30);

        // TOR 1.3: placed in sector A from 2021, re-categorised to sector B from 2023; the first placement ends, it is not overwritten
        org.place(ctx, admin, office, "SECTOR", sectorA, "Office order 2021-01 (test)", LocalDate.of(2021, 1, 1));
        org.place(ctx, admin, office, "SECTOR", sectorB, "Office order 2023-01 (test)", LocalDate.of(2023, 1, 1));
        assertThat(dims.filter(sectorA, mid2022).unitIds()).contains(id(office));
        assertThat(dims.filter(sectorB, mid2022).unitIds()).doesNotContain(id(office));
        assertThat(dims.filter(sectorA).unitIds()).as("as it stands now").doesNotContain(id(office));
        assertThat(dims.filter(sectorB).unitIds()).contains(id(office));
        assertThat(dims.filter(sectorA, LocalDate.of(2020, 6, 30)).unitIds()).as("before any placement").doesNotContain(id(office));

        // TOR 1.4: a report after the re-categorisation chooses its basis
        var atReportDate = dims.filter(sectorA, "REPORT_DATE", mid2022);
        assertThat(atReportDate.unitIds()).contains(id(office));
        assertThat(atReportDate.label()).contains("June 30, 2022");
        var now = dims.filter(sectorA, "CURRENT", mid2022);
        assertThat(now.unitIds()).doesNotContain(id(office));
        assertThat(now.label()).contains("as the structure stands now");

        var history = Actors.as(admin, () -> dims.history(office));
        assertThat(history).hasSize(2);
        assertThat(history).filteredOn(h -> h.state().equals("ENDED")).singleElement()
                .satisfies(h -> assertThat(h.validTo()).isEqualTo(LocalDate.of(2022, 12, 31)));
        assertThat(history).filteredOn(h -> h.state().equals("IN_FORCE")).singleElement()
                .satisfies(h -> assertThat(h.validFrom()).isEqualTo(LocalDate.of(2023, 1, 1)));

        // history is not rewritten: not back into an ended placement, and the database refuses deletes and edits
        assertThatThrownBy(() -> org.place(ctx, admin, office, "SECTOR", sectorA, "late order", LocalDate.of(2022, 1, 1)))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM org.unit_dimension WHERE org_unit_id = :u").param("u", id(office)).update())
                .hasMessageContaining("never delete");
        assertThatThrownBy(() -> jdbc.sql("UPDATE org.unit_dimension SET value_unit_id = :v WHERE org_unit_id = :u").param("v", id(sectorA))
                .param("u", id(office)).update()).hasMessageContaining("not rewritten");

        // a placement still to come is not applied yet, and one superseded before it starts is kept as withdrawn
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));
        org.place(ctx, admin, office, "SECTOR", sectorA, "Office order for next month (test)", today.plusDays(30));
        assertThat(dims.filter(sectorA).unitIds()).doesNotContain(id(office));
        assertThat(dims.filter(sectorA, today.plusDays(31)).unitIds()).contains(id(office));
        assertThat(Actors.as(admin, () -> dims.history(office))).extracting(ReportingDimensionService.PlacementView::state).contains("FUTURE");
        Actors.as(admin, () -> dims.clear(office, "SECTOR", today.plusDays(30), "Order recalled (test)"));
        assertThat(Actors.as(admin, () -> dims.history(office))).extracting(ReportingDimensionService.PlacementView::state).contains("WITHDRAWN");
        assertThat(dims.filter(sectorA, today.plusDays(31)).unitIds()).doesNotContain(id(office));
        assertThat(dims.filter(sectorB, today.plusDays(15)).unitIds()).as("sector B until then").contains(id(office));
        assertThat(dims.filter(sectorB, today.plusDays(31)).unitIds()).as("from then the structure decides").doesNotContain(id(office));
    }

    @Test
    void theCurrentStructureIsTheOneInForceTodayAndClosedUnitsAreNotOffered() {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var org = new OrgFixtures(ctx);
        var from = LocalDate.of(2020, 1, 1);
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var r1 = org.typed(admin, "RA" + sfx, "REGION", null, from);
        var r2 = org.typed(admin, "RB" + sfx, "REGION", null, from);
        var r3 = org.typed(admin, "RC" + sfx, "REGION", null, from);
        var branch = org.typed(admin, "BB" + sfx, "BRANCH", r1, from);

        // a reorganisation effective in ten days does not yet drive the dimensions
        Actors.as(admin, () -> orgService.change(branch, new OrgService.UnitChange(null, null, r2, false, today.plusDays(10), "Reorganisation (test)")));
        assertThat(jdbc.sql("SELECT parent_unit_id FROM org.v_unit_current WHERE id = :id").param("id", id(branch)).query(Long.class).single())
                .isEqualTo(id(r1));
        assertThat(dims.filter(r1).unitIds()).contains(id(branch));
        assertThat(dims.filter(r2).unitIds()).doesNotContain(id(branch));
        assertThat(dims.filter(r2, today.plusDays(10)).unitIds()).contains(id(branch));
        assertThat(jdbc.sql("SELECT region_name FROM org.v_unit WHERE id = :id").param("id", id(branch)).query(String.class).single())
                .isEqualTo("RA" + sfx + " (test)");

        // a region closed yesterday is not offered for current reports, but still is for a report dated before it closed
        org.close(admin, r3, today.minusDays(1), "Merged (test)");
        assertThat(dims.values("REGION", null)).extracting(ReportingDimensionService.Value::code).contains("RA" + sfx).doesNotContain("RC" + sfx);
        assertThat(dims.values("REGION", LocalDate.of(2021, 1, 1))).extracting(ReportingDimensionService.Value::code).contains("RC" + sfx);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM org.v_unit_current WHERE id = :id").param("id", id(r3)).query(Integer.class).single()).isZero();
        assertThat(dims.filter(r3, LocalDate.of(2021, 1, 1)).unitIds()).containsExactly(id(r3));
    }

    private long id(java.util.UUID publicId) {
        return jdbc.sql("SELECT id FROM org.org_unit WHERE public_id = :id").param("id", publicId).query(Long.class).single();
    }
}
