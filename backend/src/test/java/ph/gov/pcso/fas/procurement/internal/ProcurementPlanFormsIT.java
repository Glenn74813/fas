package ph.gov.pcso.fas.procurement.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.documents.internal.DocumentPrinting;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 180 (TOR 24.2.13, 24.3): the PPMP per office and fund and the consolidated APP as of a date, in the GPPB
 * columns, with amendments and supplemental items taking effect from their approval, uploads without the new columns
 * still valid, the reader's offices only (Inc 166), and the placeholder print. Offices, items and amounts are synthetic.
 */
@Tag("TOR-24.2.13")
@Tag("TOR-24.3")
class ProcurementPlanFormsIT extends SqlServerIntegrationTest {

    private static final String OLD_HEADER = "year,fund_code,org_unit_code,item_code,description,account_code,unit,quantity,estimated_cost,mode,schedule\n";
    private static final String GPPB_HEADER = "year,fund_code,org_unit_code,item_code,description,account_code,unit,quantity,estimated_cost,mode,schedule,"
            + "plan_kind,pap_code,project_type,expense_class,early_procurement,pre_procurement_conference,procurement_start,procurement_end,delivery_period,"
            + "posting_schedule,bid_opening_schedule,award_schedule,contract_schedule,supporting_documents,remarks\n";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ProcurementPlanForms forms;
    @Autowired
    AnnualProcurementPlan app;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    BusinessClock clock;

    long reader, budgetOfficer, budgetApprover;
    String sfx, a, b;
    UUID officeA;
    int year;
    LocalDate today;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        reader = user(fx, "Plan Reader", "PROCUREMENT_OFFICER");
        budgetOfficer = user(fx, "Plan Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Plan Budget Approver", "BUDGET_APPROVER");
        var chief = user(fx, "Plan Chief Accountant", "CHIEF_ACCOUNTANT");
        today = clock.today();
        // a later year than any other test's plan, so the consolidated totals are this test's own
        year = today.getYear() + 1 + (int) (System.nanoTime() % 50);
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        a = "QA" + sfx;
        b = "QB" + sfx;
        var org = new OrgFixtures(ctx);
        officeA = org.unit(chief, a, AccountingFixtures.EPOCH);
        org.unit(chief, b, AccountingFixtures.EPOCH);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private ImportTestSupport.Job upload(String csv) {
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "APP_ITEMS", "app" + sfx + "-" + System.nanoTime() + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        if (job.invalidRows() == 0 && job.validRows() > 0) {
            Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
            new WorkflowFixtures(ctx).approve("IMPORT_APP_ITEMS", job.id(), budgetApprover);
        }
        return job;
    }

    /** Moves an upload's approval back, as if it was approved that many days ago. */
    private void approvedDaysAgo(UUID job, int days) {
        jdbc.sql("UPDATE procurement.app_item SET created_at = DATEADD(day, -:d, created_at) WHERE import_job_id = :j").param("d", days).param("j", job).update();
    }

    @Test
    void ppmpAndAppAsOfADateTakeAmendmentsAndSupplementalsFromTheirApproval() {
        // the original plan, uploaded in the old format (no GPPB columns): still valid
        var original = upload(OLD_HEADER
                + year + ",OPERATING," + a + ",LAPTOP,Laptop computers,10605030,unit,2,130000.00,Public bidding,Q2\n"
                + year + ",OPERATING," + a + ",BOND,Bond paper,50203010,ream,500,125000.00,Shopping,Q1\n"
                + year + ",OPERATING," + b + ",TONER,Toner cartridges,50203010,pc,24,76800.00,Small value procurement,Q3\n");
        assertThat(original.validRows()).isEqualTo(3);
        approvedDaysAgo(original.id(), 30);
        // later: the laptops amended (more units, GPPB columns filled) and a consulting service added
        var changes = upload(GPPB_HEADER
                + year + ",OPERATING," + a + ",LAPTOP,Laptop computers,10605030,unit,20,2600000.00,Public bidding,Q2,AMENDMENT,100000100001000,GOODS,CO,No,Yes,"
                + year + "-03," + year + "-05,30 days after contract," + year + "-03," + year + "-04," + year + "-04," + year
                + "-05,Technical specifications; market study,Quantity raised for the branches\n"
                + year + ",OPERATING," + a + ",AUDIT,Systems audit consultant,50299150,lot,1,900000.00,Negotiated procurement,Q3,SUPPLEMENTAL,"
                + "100000100002000,CONSULTING,,,,,,,,,,,Terms of reference,\n");
        assertThat(changes.validRows()).isEqualTo(2);
        approvedDaysAgo(changes.id(), 10);

        // as it stood 20 days ago: the original plan only
        var before = Actors.as(reader, () -> forms.ppmp(year, today.minusDays(20), a, "OPERATING"));
        assertThat(before.plans()).hasSize(1);
        assertThat(before.plans().get(0).rows()).extracting(r -> r.itemCode() + "|" + r.estimatedBudget().toPlainString() + "|" + r.planKind())
                .containsExactly("BOND|125000.00|ORIGINAL", "LAPTOP|130000.00|ORIGINAL");
        assertThat(before.status()).isEqualTo("INDICATIVE");
        assertThat(before.amendments()).isZero();

        // today: the amended laptops, the supplemental consultant and the GPPB columns with their placeholder defaults
        var now = Actors.as(reader, () -> forms.ppmp(year, today, a, null));
        var rows = now.plans().get(0).rows();
        assertThat(rows).extracting(r -> r.itemCode() + "|" + r.estimatedBudget().toPlainString() + "|" + r.planKind() + "|" + r.revisionNo())
                .containsExactly("AUDIT|900000.00|SUPPLEMENTAL|0", "BOND|125000.00|ORIGINAL|0", "LAPTOP|2600000.00|AMENDMENT|1");
        var laptop = rows.get(2);
        assertThat(laptop.preProcurementConference()).isTrue();
        assertThat(laptop.expenseClass()).isEqualTo("CO");
        assertThat(laptop.quantitySize()).isEqualTo("20 unit");
        assertThat(laptop.contractSchedule()).isEqualTo(year + "-05");
        assertThat(ProcurementPlanDocuments.remarks(laptop)).startsWith("Amendment 1, ").endsWith("Quantity raised for the branches");
        var bond = rows.get(1);
        assertThat(bond.projectType()).isEqualTo("GOODS");
        assertThat(bond.expenseClass()).isEqualTo("MOOE");
        assertThat(bond.procurementStart()).isEqualTo("Q1");
        assertThat(bond.preProcurementConference()).isFalse();
        assertThat(rows.get(0).projectType()).isEqualTo("CONSULTING");
        assertThat(now.plans().get(0).total()).isEqualByComparingTo("3625000.00");
        assertThat(now.amendments()).isEqualTo(1);
        assertThat(now.supplementals()).isEqualTo(1);

        // the APP consolidates both offices, split into MOOE and CO
        var plan = Actors.as(reader, () -> forms.app(year, today, null, "OPERATING"));
        var mine = plan.rows().stream().filter(r -> r.officeCode().equals(a) || r.officeCode().equals(b)).toList();
        assertThat(mine).hasSize(4);
        assertThat(mine.stream().map(ProcurementPlanForms.PlanRow::co).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add))
                .isEqualByComparingTo("2600000.00");
        assertThat(mine.stream().map(ProcurementPlanForms.PlanRow::mooe).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add))
                .isEqualByComparingTo("1101800.00");

        // the TOR 21.3 comparison uses the amended plan
        assertThat(Actors.as(reader, () -> app.compare(year, "OPERATING")).planned()).filteredOn(r -> r.orgUnitCode().equals(a) && r.itemCode().equals("LAPTOP"))
                .extracting(r -> r.plannedCost().toPlainString()).containsExactly("2600000.00");

        // the printed forms, in their placeholder GPPB layout
        var ppmpHtml = Actors.as(reader, () -> DocumentPrinting.print(ctx, ProcurementPlanDocuments.PPMP, today.toString(), Map.of("year", String.valueOf(year),
                "office", a)));
        assertThat(ppmpHtml).contains("PROJECT PROCUREMENT MANAGEMENT PLAN").contains("Systems audit consultant").contains("Pre-procurement conference")
                .contains("replace with the approved GPPB template").doesNotContain("{{");
        var appHtml = Actors.as(reader, () -> DocumentPrinting.print(ctx, ProcurementPlanDocuments.APP, today.toString(), Map.of("year", String.valueOf(year),
                "office", a)));
        assertThat(appHtml).contains("ANNUAL PROCUREMENT PLAN").contains("100000100001000").contains("Contract signing").contains("2,600,000.00");
    }

    @Test
    void anAmendmentNeedsAPlannedItemAndIsNotCommittedTwice() {
        var bad = upload(GPPB_HEADER + year + ",OPERATING," + a + ",NEWITEM,New item,50203010,pc,1,100.00,Shopping,Q1,AMENDMENT,,,,,,,,,,,,,,\n");
        assertThat(bad.invalidRows()).isEqualTo(1);
        assertThat(Actors.as(budgetOfficer, () -> ImportTestSupport.errors(ctx, bad.id()))).contains("SUPPLEMENTAL");
        upload(OLD_HEADER + year + ",OPERATING," + a + ",PEN,Ballpens,50203010,box,10,900.00,Shopping,Q1\n");
        var amendment = GPPB_HEADER + year + ",OPERATING," + a + ",PEN,Ballpens,50203010,box,20,1800.00,Shopping,Q1,AMENDMENT,,,,,,,,,,,,,,\n";
        assertThat(upload(amendment).validRows()).isEqualTo(1);
        // the same amendment again (another file: its remarks differ) is a duplicate, not a second revision
        assertThat(upload(amendment.replace(",,\n", ",again\n")).duplicateRows()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM procurement.app_item a JOIN org.org_unit u ON u.id = a.org_unit_id WHERE u.code = :c AND a.item_code = 'PEN'")
                .param("c", a).query(Long.class).single()).isEqualTo(2);
    }

    /** SEC-XBRANCH-PROC-02 (Inc 166, TOR 1.6): a branch reader's PPMP and APP hold only its own office's plan. */
    @Test
    @Tag("TOR-1.6")
    void aBranchReaderSeesOnlyItsOwnOfficesPlan() {
        upload(OLD_HEADER + year + ",OPERATING," + a + ",CHAIR,Office chairs,50203010,pc,5,25000.00,Shopping,Q2\n"
                + year + ",OPERATING," + b + ",DESK,Office desks,50203010,pc,5,40000.00,Shopping,Q2\n");
        var fx = new IdentityFixtures(ctx);
        var branch = fx.user("Office A Requisitioner " + sfx);
        fx.activeGrant(branch, "REQUISITIONER", ctx.getBean(OrgScopeResolver.class).idOf(officeA).orElseThrow(), true);
        var theirs = Actors.as(branch, () -> forms.app(year, today, null, null));
        assertThat(theirs.rows()).extracting(ProcurementPlanForms.PlanRow::itemCode).containsExactly("CHAIR");
        assertThat(Actors.as(branch, () -> forms.ppmp(year, today, b, null)).plans()).isEmpty();
        assertThat(Actors.as(reader, () -> forms.app(year, today, null, null)).rows()).extracting(ProcurementPlanForms.PlanRow::itemCode)
                .contains("CHAIR", "DESK");
        assertThat(List.of(Actors.as(branch, () -> DocumentPrinting.print(ctx, ProcurementPlanDocuments.APP, "today", Map.of("year", String.valueOf(year))))))
                .allSatisfy(html -> assertThat(html).contains("Office chairs").doesNotContain("Office desks"));
    }
}
