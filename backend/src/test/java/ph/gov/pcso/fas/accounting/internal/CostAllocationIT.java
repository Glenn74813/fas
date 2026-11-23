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
