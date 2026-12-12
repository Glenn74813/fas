package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 150 (TOR 2.1.6, 5.3): the post-closing trial balance for the offices under a unit of a reporting dimension.
 * A region with a branch under it and another region each book income and expense in FY 2134 (used by no other
 * test); after the year-end closing the region's post-closing trial balance holds only the branch's cash and equity,
 * balanced, with no income or expense, and names the region it covers.
 */
class PostClosingByDimensionIT extends SqlServerIntegrationTest {

    static final int YEAR = 2134;
    static final String EQUITY = "3-YEAREND-TEST"; // as YearEndAndRecurringIT, whichever runs first approves the setting

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    PeriodService periods;
    @Autowired
    YearEndService yearEnd;
    @Autowired
    JournalReports books;

    long accountant, chief, controller;

    @Test
    void thePostClosingTrialBalanceCoversOnlyTheOfficesUnderTheDimension() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("Accountant");
        chief = fx.user("Chief Accountant");
        controller = fx.user("Controller");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (YearEndAndRecurringIT.class) {
            if (ctx.getBean(ConfigLookup.class).effective(YearEndService.EQUITY_KEY, AccountingFixtures.EPOCH).isEmpty()) {
                acct.account(controller, EQUITY, "EQUITY", null, true, false, null);
                var maker = fx.user("Config Maker");
                var checker = fx.user("Config Approver");
                fx.activeGrant(maker, "CONFIG_MAKER");
                fx.activeGrant(checker, "CONFIG_APPROVER");
                new ConfigTestSupport(ctx).approved(maker, checker, YearEndService.EQUITY_KEY, EQUITY, AccountingFixtures.EPOCH);
            }
        }
        acct.year(chief, YEAR);
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var org = new OrgFixtures(ctx);
        var region = org.typed(chief, "PR" + sfx, "REGION", null, AccountingFixtures.EPOCH);
        var branch = org.typed(chief, "PB" + sfx, "BRANCH", region, AccountingFixtures.EPOCH);
        var outside = org.typed(chief, "PO" + sfx, "REGION", null, AccountingFixtures.EPOCH); // another region
        var cash = acct.account(controller, "1-PC" + sfx, "ASSET", null, true, false, null);
        var income = acct.account(controller, "4-PC" + sfx, "INCOME", null, true, false, null);
        var expense = acct.account(controller, "5-PC" + sfx, "EXPENSE", null, true, false, null);
        var otherCash = acct.account(controller, "1-PO" + sfx, "ASSET", null, true, false, null);

        Actors.as(chief, () -> periods.transition(yearPeriods().get(0).id(), AccountingPeriod.Status.OPEN, "test"));
        post(LocalDate.of(YEAR, 1, 10), line(cash, branch, "100", null), line(income, branch, null, "100"));
        post(LocalDate.of(YEAR, 1, 20), line(expense, branch, "30", null), line(cash, branch, null, "30"));
        post(LocalDate.of(YEAR, 1, 25), line(otherCash, outside, "500", null), line(income, outside, null, "500"));
        hardCloseMonthsAndOpenAdjustment();
        var request = Actors.as(chief, () -> yearEnd.request(YEAR, "FY closing (test)"));
        new WorkflowFixtures(ctx).approve(YearEndService.WORKFLOW, request, controller);

        var byRegion = Actors.as(chief, () -> books.postClosing(YEAR, "OPERATING", new ReportingDimensions.By(region, null)));
        assertThat(byRegion.rows()).extracting(JournalReports.ClosingRow::accountCode).containsExactlyInAnyOrder(cash, EQUITY);
        assertThat(byRegion.rows()).anySatisfy(r -> {
            assertThat(r.accountCode()).isEqualTo(cash);
            assertThat(r.debit()).isEqualByComparingTo("70");
        });
        assertThat(byRegion.rows()).anySatisfy(r -> {
            assertThat(r.accountCode()).isEqualTo(EQUITY);
            assertThat(r.credit()).isEqualByComparingTo("70");
        });
        assertThat(byRegion.balanced()).isTrue();
        assertThat(byRegion.nominalAccountsClosed()).isTrue();
        assertThat(byRegion.totalDebit()).isEqualByComparingTo("70");
        assertThat(byRegion.coverage()).isNotBlank().contains("PR" + sfx);
        // the office outside the region is in the whole agency's, not the region's; the branch itself covers the same
        var whole = Actors.as(chief, () -> books.postClosing(YEAR, "OPERATING", ReportingDimensions.By.ALL));
        assertThat(whole.rows()).extracting(JournalReports.ClosingRow::accountCode).contains(cash, otherCash);
        assertThat(whole.coverage()).isBlank();
        var byBranch = Actors.as(chief, () -> books.postClosing(YEAR, "OPERATING", new ReportingDimensions.By(branch, null)));
        assertThat(byBranch.rows()).extracting(JournalReports.ClosingRow::accountCode).containsExactlyInAnyOrder(cash, EQUITY);
        var byOutside = Actors.as(chief, () -> books.postClosing(YEAR, "OPERATING", new ReportingDimensions.By(outside, null)));
        assertThat(byOutside.rows()).extracting(JournalReports.ClosingRow::accountCode).containsExactlyInAnyOrder(otherCash, EQUITY);
        assertThat(byOutside.balanced()).isTrue();
    }

    private static JournalService.LineInput line(String account, UUID office, String debit, String credit) {
        return new JournalService.LineInput(account, "OPERATING", office, null, debit == null ? null : new BigDecimal(debit),
                credit == null ? null : new BigDecimal(credit), null, null);
    }

    private void post(LocalDate date, JournalService.LineInput... lines) {
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, "post-closing test", null, List.of(lines))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), chief);
    }

    private List<PeriodService.PeriodView> yearPeriods() {
        return Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == YEAR).findFirst().orElseThrow().periods();
    }

    private void hardCloseMonthsAndOpenAdjustment() {
        for (var p : yearPeriods()) {
            if (p.kind().equals("REGULAR")) {
                for (var s : p.status().equals("OPEN") ? List.of(AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED)
                        : List.of(AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED)) {
                    Actors.as(chief, () -> periods.transition(p.id(), s, "post-closing test"));
                }
            }
        }
        var first = yearPeriods().stream().filter(p -> p.kind().equals("ADJUSTMENT")).findFirst().orElseThrow();
        Actors.as(chief, () -> periods.transition(first.id(), AccountingPeriod.Status.OPEN, "closing"));
    }
}
