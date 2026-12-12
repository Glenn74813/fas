package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Basis;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Kind;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Line;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 150 (TOR 6.9, 7.7): the drilldown of a consolidated statement takes the elimination entries, so the accounts
 * it shows add up to the consolidated amount on the statement; without elimination (or for one office) it shows the
 * accounts as booked. Synthetic accounts in FY 2133, which no other test uses.
 */
class ConsolidatedDrilldownIT extends SqlServerIntegrationTest {

    static final int YEAR = 2133;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    DatedReports reports;
    @Autowired
    ReportDrilldown drilldown;
    @Autowired
    StatementService statements;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    @Test
    void theDrilldownOfAConsolidatedStatementIncludesTheEliminationEntries() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (DatedReportsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
            // the same reciprocal accounts and setting as DatedReportsIT and InterBranchIT (whichever runs first approves it)
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", DatedReportsIT.DUE_FROM).query(Long.class).single() == 0) {
                var maker = fx.user("Config Maker");
                fx.activeGrant(maker, "CONFIG_MAKER");
                var checker = fx.user("Config Approver");
                fx.activeGrant(checker, "CONFIG_APPROVER");
                acct.account(controller, DatedReportsIT.DUE_FROM, "ASSET", null, true, false, null);
                acct.account(controller, DatedReportsIT.DUE_TO, "LIABILITY", null, true, false, null);
                new ConfigTestSupport(ctx).approved(maker, checker, DatedReports.RECIPROCAL_KEY, "{\"dueFromBranches\":\"" + DatedReportsIT.DUE_FROM
                        + "\",\"dueToHeadOffice\":\"" + DatedReportsIT.DUE_TO + "\",\"branchTypes\":[\"BRANCH\"]}", AccountingFixtures.EPOCH);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var head = new OrgFixtures(ctx).unit(chief, "CH" + sfx, AccountingFixtures.EPOCH);
        var branch = new OrgFixtures(ctx).typed(chief, "CB" + sfx, "BRANCH", null, AccountingFixtures.EPOCH);
        var bank = acct.account(controller, "1CD" + sfx, "ASSET", null, true, false, null);
        var date = LocalDate.of(YEAR, 4, 10);
        post(chief, "fund the branch " + sfx, date, line(DatedReportsIT.DUE_FROM, head, "700", null), line(bank, head, null, "700"));
        post(chief, "branch books it " + sfx, date, line(bank, branch, "650", null), line(DatedReportsIT.DUE_TO, branch, null, "650"));

        var code = "CD" + sfx;
        var v = Actors.as(chief, () -> statements.propose(new StatementService.LayoutInput(code, "Inter-branch position (test)", "BALANCE",
                LocalDate.of(YEAR, 1, 1), List.of(
                        new Line(10, "Inter-branch accounts and cash", Kind.ACCOUNTS, List.of(DatedReportsIT.DUE_FROM, DatedReportsIT.DUE_TO, bank), null, false,
                                Basis.CLOSING),
                        new Line(20, "Total", Kind.TOTAL, null, List.of(10), false)), "drilldown test")));
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), controller);

        var from = LocalDate.of(YEAR, 4, 1);
        var to = LocalDate.of(YEAR, 4, 30);
        var whole = new DatedReports.Query(from, to, "NONE", true, List.of(), "OPERATING", null, false, ReportingDimensions.By.ALL, true);
        var statement = Actors.as(chief, () -> reports.statement(code, whole));
        assertThat(statement.eliminations()).extracting(DatedReports.DatedElimination::accountCode)
                .contains(DatedReportsIT.DUE_FROM, DatedReportsIT.DUE_TO);
        var consolidated = statement.lines().stream().filter(l -> l.lineNo() == 10).findFirst().orElseThrow().amounts().getLast();
        assertThat(consolidated).isEqualByComparingTo("-50"); // the cash only: the reciprocal balances offset

        var drill = Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 10, null, null, from, to, "OPERATING", null,
                ReportingDimensions.By.ALL, true)));
        assertThat(drill.amount()).isEqualByComparingTo(consolidated);
        assertThat(drill.componentsTotal()).isEqualByComparingTo(consolidated);
        assertThat(drill.accounts()).filteredOn(ReportDrilldown.AccountPart::elimination)
                .extracting(ReportDrilldown.AccountPart::accountCode).containsExactlyInAnyOrder(DatedReportsIT.DUE_FROM, DatedReportsIT.DUE_TO);
        for (var code2 : List.of(DatedReportsIT.DUE_FROM, DatedReportsIT.DUE_TO)) {
            var parts = drill.accounts().stream().filter(a -> a.accountCode().equals(code2)).toList();
            assertThat(parts).hasSize(2);
            assertThat(parts.get(0).amount().add(parts.get(1).amount())).isEqualByComparingTo("0");
        }
        var total = Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 20, null, null, from, to, "OPERATING", null,
                ReportingDimensions.By.ALL, true)));
        assertThat(total.componentsTotal()).isEqualByComparingTo(consolidated);

        // not consolidated: the accounts as booked, which is what the statement shows without elimination
        var gross = Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 10, null, null, from, to, "OPERATING", null,
                ReportingDimensions.By.ALL, false)));
        assertThat(gross.accounts()).noneMatch(ReportDrilldown.AccountPart::elimination);
        var grossStatement = Actors.as(chief, () -> reports.statement(code, new DatedReports.Query(from, to, "NONE", true, List.of(), "OPERATING", null,
                false, ReportingDimensions.By.ALL, false)));
        assertThat(gross.amount()).isEqualByComparingTo(grossStatement.lines().stream().filter(l -> l.lineNo() == 10).findFirst().orElseThrow()
                .amounts().getLast());
        assertThat(gross.amount()).isEqualByComparingTo(gross.componentsTotal());
        // one office is never consolidated
        var office = Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 10, null, null, from, to, "OPERATING", head,
                ReportingDimensions.By.ALL, true)));
        assertThat(office.accounts()).noneMatch(ReportDrilldown.AccountPart::elimination);
    }

    private static PostingApi.Line line(String account, UUID office, String debit, String credit) {
        return new PostingApi.Line(account, "OPERATING", office, debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit),
                null, null, null);
    }

    private void post(long actor, String what, LocalDate date, PostingApi.Line... lines) {
        Actors.as(actor, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("consolidated-drill-it", "TEST", what, "ISSUED", null, date, date,
                false, what, List.of(lines))).journalId()));
    }
}
