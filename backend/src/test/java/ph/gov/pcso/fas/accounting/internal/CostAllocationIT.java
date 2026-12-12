package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Cost allocation (TOR 1.15, 2.1.15) on SQL Server: a standard ratio, variable figures (with the rounding difference on
 * the largest share) and a user-defined criterion (each target's salaries) each allocate a pool once per period, after
 * approval by someone else; approval is refused if the pool changed; a replacement rule supersedes the old one.
 * FY 2186 belongs to this test.
 */
@Tag("TOR-1.15")
@Tag("TOR-2.1.15")
class CostAllocationIT extends SqlServerIntegrationTest {

    static final int YEAR = 2186;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CostAllocationService allocation;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief;

    @Test
    void ratioVariableAndCriteriaRulesAllocateAPoolOncePerPeriodAfterApproval() {
        var fx = new IdentityFixtures(ctx);
        var accountant = fx.user("Accountant");
        fx.activeGrant(accountant, "ACCOUNTANT");
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var clerk = fx.user("AP Clerk");
        fx.activeGrant(clerk, "AP_CLERK");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (CostAllocationIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var orgFx = new OrgFixtures(ctx);
        var shared = orgFx.unit(chief, "CS" + sfx, AccountingFixtures.EPOCH);
        var a = orgFx.unit(chief, "CA" + sfx, AccountingFixtures.EPOCH);
        var b = orgFx.unit(chief, "CB" + sfx, AccountingFixtures.EPOCH);
        var c = orgFx.unit(chief, "CC" + sfx, AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1CA" + sfx, "ASSET", null, true, false, null);
        var rent = acct.account(controller, "5CR" + sfx, "EXPENSE", null, true, false, null);
        var it = acct.account(controller, "5CI" + sfx, "EXPENSE", null, true, false, null);
        var admin = acct.account(controller, "5CX" + sfx, "EXPENSE", null, true, false, null);
        var salaries = acct.account(controller, "5CS" + sfx, "EXPENSE", null, true, false, null);
        var allocated = acct.account(controller, "5CT" + sfx, "EXPENSE", null, true, false, null);
        var mar1 = LocalDate.of(YEAR, 3, 1);
        var mar31 = LocalDate.of(YEAR, 3, 31);
        expense(rent, shared, "10000.00", LocalDate.of(YEAR, 3, 5), cash);
        expense(it, shared, "100.00", LocalDate.of(YEAR, 3, 6), cash);
        expense(admin, shared, "1000.00", LocalDate.of(YEAR, 3, 7), cash);
        expense(salaries, a, "6000.00", LocalDate.of(YEAR, 3, 15), cash);
        expense(salaries, b, "3000.00", LocalDate.of(YEAR, 3, 15), cash);
        expense(salaries, c, "1000.00", LocalDate.of(YEAR, 3, 15), cash);
        var wf = new WorkflowFixtures(ctx);

        // standard ratio: the shares must add up to 100; an AP clerk cannot propose; the proposer cannot approve
        var code = "RENT" + sfx;
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.propose(ratio(code, rent, shared, allocated, a, b, c, "50", "30", "19"))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("99%");
        assertThatThrownBy(() -> Actors.as(clerk, () -> allocation.propose(ratio(code, rent, shared, allocated, a, b, c, "50", "30", "20"))))
                .isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.propose(new CostAllocationService.RuleInput(code, "x", "OPERATING", rent, shared,
                "RATIO", null, null, List.of(new CostAllocationService.TargetInput(shared, rent, new BigDecimal("100")))))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("cost pool itself");
        var rentRule = Actors.as(accountant, () -> allocation.propose(ratio(code, rent, shared, allocated, a, b, c, "50", "30", "20")));
        assertThat(rentRule.status()).isEqualTo("PENDING");
        var period = new CostAllocationService.RunInput(rentRule.id(), mar1, mar31, null);
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.preview(period))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> wf.approve(CostAllocationService.RULE_WORKFLOW, rentRule.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(CostAllocationService.RULE_WORKFLOW, rentRule.id(), chief);

        var preview = Actors.as(accountant, () -> allocation.preview(period));
        assertThat(preview.pool()).isEqualByComparingTo("10000.00");
        assertThat(preview.lines()).extracting(CostAllocationService.RunLine::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("5000.00"), new BigDecimal("3000.00"), new BigDecimal("2000.00"));
        var run = Actors.as(accountant, () -> allocation.submit(period));
        assertThat(run.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.submit(new CostAllocationService.RunInput(rentRule.id(), LocalDate.of(YEAR, 3, 15),
                LocalDate.of(YEAR, 4, 15), null)))).isInstanceOf(Errors.Conflict.class);
        wf.approve(CostAllocationService.RUN_WORKFLOW, run.id(), chief);
        var posted = Actors.as(accountant, () -> allocation.run(run.id()));
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(posted.journalNo()).isNotBlank();
        assertThat(net(rent, shared)).isEqualByComparingTo("0.00");
        assertThat(net(allocated, a)).isEqualByComparingTo("5000.00");
        assertThat(net(allocated, c)).isEqualByComparingTo("2000.00");
        // nothing left to allocate for March
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.preview(period))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("no debit balance");

        // variable figures: 100.00 over three equal headcounts; the extra centavo goes to the largest (first) share
        var itRule = approved(accountant, new CostAllocationService.RuleInput("IT" + sfx, "IT services by headcount", "OPERATING", it, shared, "VARIABLE",
                null, "Headcount", List.of(target(a, allocated, null), target(b, allocated, null), target(c, allocated, null))));
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.preview(new CostAllocationService.RunInput(itRule, mar1, mar31,
                List.of(BigDecimal.ONE))))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("3 targets");
        var itPreview = Actors.as(accountant, () -> allocation.preview(new CostAllocationService.RunInput(itRule, mar1, mar31,
                List.of(new BigDecimal("12"), new BigDecimal("12"), new BigDecimal("12")))));
        assertThat(itPreview.lines()).extracting(CostAllocationService.RunLine::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("33.34"), new BigDecimal("33.33"), new BigDecimal("33.33"));

        // user-defined criterion: admin costs by each unit's salaries (6,000 / 3,000 / 1,000)
        var adminRule = approved(accountant, new CostAllocationService.RuleInput("ADM" + sfx, "Administration by salaries", "OPERATING", admin, shared,
                "CRITERIA", salaries, null, List.of(target(a, allocated, null), target(b, allocated, null), target(c, allocated, null))));
        var adminRun = Actors.as(accountant, () -> allocation.submit(new CostAllocationService.RunInput(adminRule, mar1, mar31, null)));
        assertThat(adminRun.lines()).extracting(CostAllocationService.RunLine::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("600.00"), new BigDecimal("300.00"), new BigDecimal("100.00"));
        assertThat(adminRun.lines().get(0).sharePercent()).isEqualByComparingTo("60");
        // the pool changes before approval: approval is refused, the run can be rejected and prepared again
        expense(admin, shared, "50.00", LocalDate.of(YEAR, 3, 20), cash);
        assertThatThrownBy(() -> wf.approve(CostAllocationService.RUN_WORKFLOW, adminRun.id(), chief)).isInstanceOf(Errors.Conflict.class)
                .hasMessageContaining("1050.00");
        wf.reject(CostAllocationService.RUN_WORKFLOW, adminRun.id(), chief, "Pool changed");
        var again = Actors.as(accountant, () -> allocation.submit(new CostAllocationService.RunInput(adminRule, mar1, mar31, null)));
        assertThat(again.pool()).isEqualByComparingTo("1050.00");
        wf.approve(CostAllocationService.RUN_WORKFLOW, again.id(), chief);
        assertThat(net(admin, shared)).isEqualByComparingTo("0.00");
        assertThat(net(allocated, a)).isEqualByComparingTo("5630.00");

        // a replacement with the same code supersedes the approved rule; runs stay with the rule they used
        var replacement = Actors.as(accountant, () -> allocation.propose(ratio(code, rent, shared, allocated, a, b, c, "40", "40", "20")));
        assertThat(replacement.replacement()).isTrue();
        wf.approve(CostAllocationService.RULE_WORKFLOW, replacement.id(), chief);
        assertThat(Actors.as(accountant, () -> allocation.rule(rentRule.id())).status()).isEqualTo("SUPERSEDED");
        assertThat(Actors.as(accountant, () -> allocation.runs(replacement.id()))).extracting(CostAllocationService.RunView::id).contains(run.id());
        assertThatThrownBy(() -> Actors.as(clerk, () -> allocation.rules())).isInstanceOf(Errors.Forbidden.class);
    }

    @Autowired
    AllocationStatistics statistics;
    @Autowired
    CostAllocationJob job;

    /**
     * Increment 77: a statistic basis (figures entered and approved, and uploaded), weighted criteria, targets by
     * reporting dimension, a pool of several accounts allocated as a percentage, cross-fund allocation through the
     * inter-fund accounts, step-down sequence, reversal then re-run, the monthly schedule and the allocation report;
     * nobody approves their own statistic, figures, run or reversal.
     */
    @Test
    void statisticsWeightedCriteriaDimensionsStepDownCrossFundReversalAndSchedule() {
        var fx = new IdentityFixtures(ctx);
        var accountant = fx.user("Accountant 77");
        fx.activeGrant(accountant, "ACCOUNTANT");
        chief = fx.user("Chief Accountant 77");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller 77");
        fx.activeGrant(controller, "CONTROLLER");
        var orgAdmin = fx.user("Org Admin 77");
        fx.activeGrant(orgAdmin, "ORG_STRUCTURE_ADMIN");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (CostAllocationIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var orgFx = new OrgFixtures(ctx);
        var shared = orgFx.unit(chief, "XS" + sfx, AccountingFixtures.EPOCH);
        var adm = orgFx.unit(chief, "XD" + sfx, AccountingFixtures.EPOCH);
        var a = orgFx.typed(orgAdmin, "XA" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        var b = orgFx.typed(orgAdmin, "XB" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        var region = orgFx.typed(orgAdmin, "XR" + sfx, "REGION", null, AccountingFixtures.EPOCH);
        orgFx.place(ctx, orgAdmin, a, "REGION", region, "Office order (test)", AccountingFixtures.EPOCH);
        orgFx.place(ctx, orgAdmin, b, "REGION", region, "Office order (test)", AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1XC" + sfx, "ASSET", null, true, false, null);
        var dueFrom = acct.account(controller, "1XF" + sfx, "ASSET", null, true, false, null);
        var dueTo = acct.account(controller, "2XT" + sfx, "LIABILITY", null, true, false, null);
        var util = acct.account(controller, "5XU" + sfx, "EXPENSE", null, true, false, null);
        var util2 = acct.account(controller, "5XV" + sfx, "EXPENSE", null, true, false, null);
        var salaries = acct.account(controller, "5XS" + sfx, "EXPENSE", null, true, false, null);
        var allocated = acct.account(controller, "5XZ" + sfx, "EXPENSE", null, true, false, null);
        var itPool = acct.account(controller, "5XI" + sfx, "EXPENSE", null, true, false, null);
        var admPool = acct.account(controller, "5XM" + sfx, "EXPENSE", null, true, false, null);
        var wf = new WorkflowFixtures(ctx);

        // statistics master: proposed by the accountant, approved by the chief accountant (never by the proposer)
        var headcount = Actors.as(accountant, () -> statistics.propose(new AllocationStatistics.StatisticInput("HC" + sfx, "Headcount", "persons", null)));
        assertThat(headcount.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> wf.approve(AllocationStatistics.STAT_WORKFLOW, headcount.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(AllocationStatistics.STAT_WORKFLOW, headcount.id(), chief);
        var floor = Actors.as(accountant, () -> statistics.propose(new AllocationStatistics.StatisticInput("FA" + sfx, "Floor area", "square metres", null)));
        wf.approve(AllocationStatistics.STAT_WORKFLOW, floor.id(), chief);
        // headcount for April, entered and approved by another person: 30 at A, 10 at B
        var april = LocalDate.of(YEAR, 4, 1);
        var figures = Actors.as(accountant, () -> statistics.submitFigures(headcount.id(), new AllocationStatistics.FiguresInput(april, "HR plantilla (test)",
                List.of(new AllocationStatistics.FigureInput(a, new BigDecimal("30")), new AllocationStatistics.FigureInput(b, new BigDecimal("10"))))));
        assertThatThrownBy(() -> wf.approve(AllocationStatistics.FIGURES_WORKFLOW, figures.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(AllocationStatistics.FIGURES_WORKFLOW, figures.id(), chief);
        // floor area uploaded through the import pipeline and approved: 100 at A, 300 at B
        var csv = "statistic,office,month,value,note\nFA" + sfx + ",XA" + sfx + "," + april + ",100,Floor plan (test)\nFA" + sfx + ",XB" + sfx + ","
                + april + ",300,Floor plan (test)\n";
        var upload = Actors.as(accountant, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "ALLOC_STATISTICS", "floor.csv",
                new java.io.ByteArrayInputStream(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        assertThat(upload.validRows()).isEqualTo(2);
        Actors.as(accountant, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, upload.id()));
        assertThatThrownBy(() -> wf.approve("IMPORT_ALLOC_STATISTICS", upload.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve("IMPORT_ALLOC_STATISTICS", upload.id(), chief);
        assertThat(Actors.as(accountant, () -> statistics.figures(floor.id(), LocalDate.of(YEAR, 5, 31))))
                .extracting(AllocationStatistics.FigureView::value).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyInAnyOrder(new BigDecimal("100"), new BigDecimal("300"));

        // a statistic basis over a region's offices; the pool is two accounts, 80% of it allocated
        var may1 = LocalDate.of(YEAR, 5, 1);
        var may31 = LocalDate.of(YEAR, 5, 31);
        expense(util, shared, "700.00", LocalDate.of(YEAR, 5, 3), cash);
        expense(util2, shared, "300.00", LocalDate.of(YEAR, 5, 4), cash);
        var statRule = approved(accountant, rule("ST" + sfx, "Utilities by headcount", "OPERATING", List.of(util, util2), shared, "STATISTIC", headcount.id(),
                null, List.of(new CostAllocationService.TargetInput(null, allocated, null, region, null)), "PERCENT", "80", null, null, null, null, null));
        var statPreview = Actors.as(accountant, () -> allocation.preview(new CostAllocationService.RunInput(statRule, may1, may31, null)));
        assertThat(statPreview.poolBalance()).isEqualByComparingTo("1000.00");
        assertThat(statPreview.pool()).isEqualByComparingTo("800.00");
        assertThat(statPreview.sources()).extracting(CostAllocationService.SourceLine::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("560.00"), new BigDecimal("240.00"));
        assertThat(statPreview.lines()).extracting(CostAllocationService.RunLine::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("600.00"), new BigDecimal("200.00"));
        assertThat(statPreview.lines().getFirst().orgUnitName()).isEqualTo("XA" + sfx + " (test)");
        assertThat(statPreview.lines().getFirst().dimensionName()).isEqualTo("XR" + sfx + " (test)");
        var statRun = Actors.as(accountant, () -> allocation.submit(new CostAllocationService.RunInput(statRule, may1, may31, null)));
        assertThatThrownBy(() -> wf.approve(CostAllocationService.RUN_WORKFLOW, statRun.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(CostAllocationService.RUN_WORKFLOW, statRun.id(), chief);
        assertThat(net(util, shared)).isEqualByComparingTo("140.00");
        assertThat(net(allocated, a)).isEqualByComparingTo("600.00");

        // reversal: approved by someone else; the run becomes REVERSED, the pool is restored and the period can be run again
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.submit(new CostAllocationService.RunInput(statRule, may1, may31, null))))
                .isInstanceOf(Errors.Conflict.class);
        Actors.as(accountant, () -> allocation.requestReversal(statRun.id(), new CostAllocationService.ReversalInput(may31, "Wrong headcount month (test)")));
        assertThat(Actors.as(accountant, () -> allocation.run(statRun.id())).reversalPending()).isTrue();
        assertThatThrownBy(() -> wf.approve(CostAllocationService.REVERSE_WORKFLOW, statRun.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(CostAllocationService.REVERSE_WORKFLOW, statRun.id(), chief);
        var reversed = Actors.as(accountant, () -> allocation.run(statRun.id()));
        assertThat(reversed.status()).isEqualTo("REVERSED");
        assertThat(reversed.reversalJournalNo()).isNotBlank();
        assertThat(net(util, shared)).isEqualByComparingTo("700.00");
        assertThat(net(allocated, a)).isEqualByComparingTo("0.00");
        var rerun = Actors.as(accountant, () -> allocation.submit(new CostAllocationService.RunInput(statRule, may1, may31, null)));
        assertThat(rerun.pool()).isEqualByComparingTo("800.00");
        wf.approve(CostAllocationService.RUN_WORKFLOW, rerun.id(), chief);
        assertThat(net(allocated, b)).isEqualByComparingTo("200.00");

        // weighted criteria: 60% headcount (30/10) and 40% salaries (1,000/3,000): A 55%, B 45% of 2,000
        var jun1 = LocalDate.of(YEAR, 6, 1);
        var jun30 = LocalDate.of(YEAR, 6, 30);
        expense(salaries, a, "1000.00", LocalDate.of(YEAR, 6, 10), cash);
        expense(salaries, b, "3000.00", LocalDate.of(YEAR, 6, 10), cash);
        expense(util, shared, "2000.00", LocalDate.of(YEAR, 6, 5), cash);
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.propose(rule("WX" + sfx, "x", "OPERATING", List.of(util), shared, "WEIGHTED", null,
                List.of(new CostAllocationService.CriterionInput("STATISTIC", headcount.id(), null, null, new BigDecimal("60")),
                        new CostAllocationService.CriterionInput("ACCOUNT", null, salaries, null, new BigDecimal("30"))),
                List.of(target(a, allocated, null), target(b, allocated, null)), null, null, null, null, null, null, null))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("90%");
        var weighted = approved(accountant, rule("WT" + sfx, "Utilities by headcount and salaries", "OPERATING", List.of(util), shared, "WEIGHTED", null,
                List.of(new CostAllocationService.CriterionInput("STATISTIC", headcount.id(), null, null, new BigDecimal("60")),
                        new CostAllocationService.CriterionInput("ACCOUNT", null, salaries, null, new BigDecimal("40"))),
                List.of(target(a, allocated, null), target(b, allocated, null)), null, null, null, null, null, null, null));
        var wPreview = Actors.as(accountant, () -> allocation.preview(new CostAllocationService.RunInput(weighted, jun1, jun30, null)));
        assertThat(wPreview.lines()).extracting(CostAllocationService.RunLine::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("1100.00"), new BigDecimal("900.00"));
        assertThat(wPreview.lines().getFirst().basisDetail()).contains("Headcount 30 of 40");

        // cross-fund: half charged to the Charity Fund through the inter-fund accounts; each fund balances
        var jul1 = LocalDate.of(YEAR, 7, 1);
        var jul31 = LocalDate.of(YEAR, 7, 31);
        expense(util2, shared, "1000.00", LocalDate.of(YEAR, 7, 5), cash);
        var cross = List.of(target(a, allocated, "50"), new CostAllocationService.TargetInput(b, allocated, new BigDecimal("50"), null, "CHARITY"));
        assertThatThrownBy(() -> Actors.as(accountant, () -> allocation.propose(rule("CF" + sfx, "x", "OPERATING", List.of(util2), shared, "RATIO", null,
                null, cross, null, null, null, null, null, null, null)))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("inter-fund");
        var crossRule = approved(accountant, rule("CF" + sfx, "Utilities shared with the Charity Fund", "OPERATING", List.of(util2), shared, "RATIO", null,
                null, cross, null, null, dueFrom, dueTo, null, null, null));
        var crossRun = Actors.as(accountant, () -> allocation.submit(new CostAllocationService.RunInput(crossRule, jul1, jul31, null)));
        wf.approve(CostAllocationService.RUN_WORKFLOW, crossRun.id(), chief);
        var journal = Actors.as(accountant, () -> allocation.run(crossRun.id())).journalId();
        var perFund = jdbc.sql("""
                SELECT l.fund_code, SUM(l.debit - l.credit) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE j.public_id = :j GROUP BY l.fund_code""").param("j", journal).query((rs, n) -> rs.getBigDecimal(2)).list();
        assertThat(perFund).hasSize(2).allSatisfy(v -> assertThat(v).isEqualByComparingTo("0"));
        assertThat(netFund(allocated, b, "CHARITY")).isEqualByComparingTo("500.00");
        assertThat(netFund(dueFrom, shared, "OPERATING")).isEqualByComparingTo("500.00");
        assertThat(netFund(dueTo, shared, "CHARITY")).isEqualByComparingTo("-500.00");

        // step-down: IT (step 1) charges 40% to the administration pool; administration (step 2) includes it while step 1 waits
        var aug1 = LocalDate.of(YEAR, 8, 1);
        var aug31 = LocalDate.of(YEAR, 8, 31);
        expense(itPool, shared, "1000.00", LocalDate.of(YEAR, 8, 5), cash);
        expense(admPool, adm, "500.00", LocalDate.of(YEAR, 8, 6), cash);
        var step1 = approved(accountant, rule("S1" + sfx, "IT services", "OPERATING", List.of(itPool), shared, "RATIO", null, null,
                List.of(target(a, allocated, "60"), target(adm, admPool, "40")), null, null, null, null, 1, null, null));
        var step2 = approved(accountant, rule("S2" + sfx, "Administration", "OPERATING", List.of(admPool), adm, "RATIO", null, null,
                List.of(target(a, allocated, "50"), target(b, allocated, "50")), null, null, null, null, 2, null, null));
        var steps = new CostAllocationService.StepDownInput(aug1, aug31, List.of(step2, step1));
        var plan = Actors.as(accountant, () -> allocation.stepDown(steps, false));
        assertThat(plan).extracting(CostAllocationService.StepResult::ruleId).containsExactly(step1, step2);
        assertThat(plan.get(1).preview().pool()).isEqualByComparingTo("900.00");
        assertThat(plan.get(1).preview().carriedIn()).isEqualByComparingTo("400.00");
        var submitted = Actors.as(accountant, () -> allocation.stepDown(steps, true));
        var run1 = submitted.get(0).runId();
        var run2 = submitted.get(1).runId();
        assertThat(Actors.as(accountant, () -> allocation.run(run2)).carries()).extracting(CostAllocationService.CarryView::amount)
                .usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("400.00"));
        assertThatThrownBy(() -> wf.approve(CostAllocationService.RUN_WORKFLOW, run2, chief)).isInstanceOf(Errors.Conflict.class)
                .hasMessageContaining("earlier step");
        wf.approve(CostAllocationService.RUN_WORKFLOW, run1, chief);
        wf.approve(CostAllocationService.RUN_WORKFLOW, run2, chief);
        assertThat(net(admPool, adm)).isEqualByComparingTo("0.00");
        assertThat(net(itPool, shared)).isEqualByComparingTo("0.00");

        // the monthly schedule prepares September's run for approval once September has ended, as the rule's proposer
        expense(util, shared, "400.00", LocalDate.of(YEAR, 9, 8), cash);
        var code = "SC" + sfx;
        var scheduled = approved(accountant, rule(code, "Utilities by floor area, monthly", "OPERATING", List.of(util), shared, "STATISTIC", floor.id(), null,
                List.of(target(a, allocated, null), target(b, allocated, null)), null, null, null, null, null, "MONTHLY", LocalDate.of(YEAR, 9, 15)));
        assertThat(job.run(LocalDate.of(YEAR, 9, 30), code::equals)).isZero();
        assertThat(job.run(LocalDate.of(YEAR, 10, 2), code::equals)).isEqualTo(1);
        assertThat(job.run(LocalDate.of(YEAR, 10, 3), code::equals)).as("prepared once").isZero();
        var prepared = Actors.as(accountant, () -> allocation.runs(scheduled)).getFirst();
        assertThat(prepared.scheduled()).isTrue();
        assertThat(prepared.status()).isEqualTo("PENDING");
        assertThat(prepared.preparedBy()).isEqualTo("Accountant 77");
        assertThat(prepared.lines()).extracting(CostAllocationService.RunLine::amount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("100.00"), new BigDecimal("300.00"));
        assertThat(Actors.as(accountant, () -> allocation.rule(scheduled)).nextPeriod()).isEqualTo(LocalDate.of(YEAR, 10, 1));
        assertThatThrownBy(() -> wf.approve(CostAllocationService.RUN_WORKFLOW, prepared.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(CostAllocationService.RUN_WORKFLOW, prepared.id(), chief);

        // the allocation report: by run, rule, office, basis, share and amount, with CSV and Excel exports
        var report = Actors.as(accountant, () -> allocation.report(may1, LocalDate.of(YEAR, 9, 30), "ST" + sfx));
        assertThat(report.rows()).hasSize(4);
        assertThat(report.rows()).extracting(CostAllocationService.ReportRow::status).containsExactly("Reversed", "Reversed", "Posted", "Posted");
        assertThat(report.total()).isEqualByComparingTo("800.00");
        assertThat(report.rows().getFirst().officeName()).isEqualTo("XA" + sfx + " (test)");
        var csvOut = Actors.as(accountant, () -> allocation.reportCsv(may1, LocalDate.of(YEAR, 9, 30), "ST" + sfx));
        assertThat(csvOut).startsWith("Rule,Rule name,Basis").contains("Statistic: Headcount");
        assertThat(Actors.as(accountant, () -> allocation.reportXlsx(may1, LocalDate.of(YEAR, 9, 30), null))).isNotEmpty();
    }

    private static CostAllocationService.RuleInput rule(String code, String name, String fund, List<String> pool, UUID unit, String basis, UUID statistic,
            List<CostAllocationService.CriterionInput> criteria, List<CostAllocationService.TargetInput> targets, String poolMode, String poolValue,
            String dueFrom, String dueTo, Integer sequence, String schedule, LocalDate scheduleFrom) {
        return new CostAllocationService.RuleInput(code, name, fund, null, unit, basis, null, null, targets, null, statistic, null, criteria, pool, poolMode,
                poolValue == null ? null : new BigDecimal(poolValue), dueFrom, dueTo, sequence, schedule, scheduleFrom);
    }

    private BigDecimal netFund(String account, UUID unit, String fund) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id JOIN org.org_unit u ON u.id = l.org_unit_id
                WHERE a.code = :a AND u.public_id = :u AND l.fund_code = :f AND j.status IN ('POSTED', 'REVERSED')""")
                .param("a", account).param("u", unit).param("f", fund).query(BigDecimal.class).single();
    }

    private UUID approved(long accountant, CostAllocationService.RuleInput in) {
        var r = Actors.as(accountant, () -> allocation.propose(in));
        new WorkflowFixtures(ctx).approve(CostAllocationService.RULE_WORKFLOW, r.id(), chief);
        return r.id();
    }

    private static CostAllocationService.TargetInput target(UUID unit, String account, String ratio) {
        return new CostAllocationService.TargetInput(unit, account, ratio == null ? null : new BigDecimal(ratio));
    }

    private static CostAllocationService.RuleInput ratio(String code, String pool, UUID source, String account, UUID a, UUID b, UUID c, String ra,
            String rb, String rc) {
        return new CostAllocationService.RuleInput(code, "Rent by floor area", "OPERATING", pool, source, "RATIO", null, null,
                List.of(target(a, account, ra), target(b, account, rb), target(c, account, rc)));
    }

    private void expense(String account, UUID unit, String amount, LocalDate date, String cash) {
        var ref = UUID.randomUUID().toString();
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("alloc-it", "TEST", ref, "POSTED", ref, date, date, false,
                "Cost " + account, List.of(new PostingApi.Line(account, "OPERATING", unit, new BigDecimal(amount), null, null, null, null),
                        new PostingApi.Line(cash, "OPERATING", unit, null, new BigDecimal(amount), null, null, null))))));
    }

    private BigDecimal net(String account, UUID unit) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id JOIN org.org_unit u ON u.id = l.org_unit_id
                WHERE a.code = :a AND u.public_id = :u AND j.status IN ('POSTED', 'REVERSED')""")
                .param("a", account).param("u", unit).query(BigDecimal.class).single();
    }
}
