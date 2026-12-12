package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 81, querying and reporting (TOR 6.1-6.11): statements and the trial balance for any date range, in monthly
 * columns with a comparison as of an earlier date and its variance; the trial balance rolled up the chart's levels,
 * grouped by office and taken before the closing entries; the fund utilization reports in PCSO's own approved format
 * with the legal share; the reciprocal accounts offset for the whole agency; and a saved ad hoc report run on a schedule
 * and announced through the bell. Synthetic accounts in years no other test uses, reported for the test's own office.
 */
class DatedReportsIT extends SqlServerIntegrationTest {

    static final int YEAR = 2167;
    static final String DUE_FROM = "1IB-DFIT"; // as InterBranchIT, whichever runs first approves the same setting
    static final String DUE_TO = "2IB-DTIT";
    static final String ALLOCATION = "4FUIT-ALLOC";
    static final String MEDICAL = "5FUIT-MED";
    static final String FUND_EQUITY = "3FUIT-EQ";
    static final String FUND_CASH = "1FUIT-CASH";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    DatedReports reports;
    @Autowired
    StatementService statements;
    @Autowired
    AdHocReportService adhoc;
    @Autowired
    AdHocSchedules schedules;
    @Autowired
    PostingApi posting;
    @Autowired
    ConfigLookup config;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief, controller;
    String sfx, parent, bank, revenue, expense, equity;
    UUID unit;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (DatedReportsIT.class) {
            for (var y : List.of(YEAR - 1, YEAR)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
            var maker = fx.user("Config Maker");
            fx.activeGrant(maker, "CONFIG_MAKER");
            var checker = fx.user("Config Approver");
            fx.activeGrant(checker, "CONFIG_APPROVER");
            if (count(DUE_FROM) == 0) {
                acct.account(controller, DUE_FROM, "ASSET", null, true, false, null);
                acct.account(controller, DUE_TO, "LIABILITY", null, true, false, null);
                new ConfigTestSupport(ctx).approved(maker, checker, DatedReports.RECIPROCAL_KEY,
                        "{\"dueFromBranches\":\"" + DUE_FROM + "\",\"dueToHeadOffice\":\"" + DUE_TO + "\",\"branchTypes\":[\"BRANCH\"]}", AccountingFixtures.EPOCH);
            }
            if (count(ALLOCATION) == 0) {
                acct.account(controller, ALLOCATION, "INCOME", null, true, false, null);
                acct.account(controller, MEDICAL, "EXPENSE", null, true, false, null);
                acct.account(controller, FUND_EQUITY, "EQUITY", null, true, false, null);
                acct.account(controller, FUND_CASH, "ASSET", null, true, false, null);
                new ConfigTestSupport(ctx).approved(maker, checker, FundUtilization.KEY, """
                        {"basis":"RA 1169 Sec. 6 as amended by BP 42 (test)","allocationAccounts":["%s"],
                         "funds":[{"fund":"PRIZE","legalShare":0.55},{"fund":"CHARITY","legalShare":0.30},{"fund":"OPERATING","legalShare":0.15,"ceiling":true}]}"""
                        .formatted(ALLOCATION), LocalDate.of(YEAR, 1, 1));
                // PCSO's own format for the Charity Fund replaces the default (CL-017)
                var v = Actors.as(chief, () -> statements.propose(new StatementService.LayoutInput(FundUtilization.code("CHARITY"),
                        "Statement of Charity Fund Utilization (PCSO format, test)", "ACTIVITY", LocalDate.of(YEAR, 1, 1), List.of(
                                new Line(5, "Fund balance, beginning", Kind.ACCOUNTS, List.of(FUND_EQUITY, ALLOCATION, MEDICAL), null, true, Basis.OPENING),
                                new Line(11, "Share of net receipts", Kind.ACCOUNTS, List.of(ALLOCATION), null, true, Basis.ACTIVITY),
                                new Line(19, "Total allocation", Kind.TOTAL, null, List.of(11), false),
                                new Line(21, "Medical assistance", Kind.ACCOUNTS, List.of(MEDICAL), null, false, Basis.ACTIVITY),
                                new Line(29, "Total utilization", Kind.TOTAL, null, List.of(21), false),
                                new Line(40, "Fund balance, end", Kind.TOTAL, null, List.of(5, 19, -29), false)), "PCSO format (test)")));
                new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), controller);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "DR" + sfx, AccountingFixtures.EPOCH);
        parent = acct.account(controller, "1DR" + sfx, "ASSET", null, false, false, null);
        bank = acct.account(controller, "1DR" + sfx + "1", "ASSET", parent, true, false, null);
        revenue = acct.account(controller, "4DR" + sfx, "INCOME", null, true, false, null);
        expense = acct.account(controller, "5DR" + sfx, "EXPENSE", null, true, false, null);
        equity = acct.account(controller, "3DR" + sfx, "EQUITY", null, true, false, null);
    }

    private long count(String code) {
        return jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", code).query(Long.class).single();
    }

    private PostingApi.Line line(String account, String fund, UUID office, String debit, String credit) {
        return new PostingApi.Line(account, fund, office, debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit),
                null, null, null);
    }

    private PostingApi.Line line(String account, String debit, String credit) {
        return line(account, "OPERATING", unit, debit, credit);
    }

    private UUID post(String what, LocalDate date, PostingApi.Line... lines) {
        return Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("dated-it", "TEST", what + "-" + sfx, "ISSUED", null, date,
                date, false, what, List.of(lines))).journalId()));
    }

    private DatedReports.Query query(LocalDate from, LocalDate to, String frequency, List<LocalDate> compare) {
        return new DatedReports.Query(from, to, frequency, true, compare, null, unit, false, ReportingDimensions.By.ALL, true);
    }

    private void postSales() {
        post("old sale", LocalDate.of(YEAR - 1, 2, 10), line(bank, "400", null), line(revenue, null, "400"));
        post("sale", LocalDate.of(YEAR, 1, 10), line(bank, "1000", null), line(revenue, null, "1000"));
        post("sale 2", LocalDate.of(YEAR, 2, 5), line(bank, "500", null), line(revenue, null, "500"));
        post("supplies", LocalDate.of(YEAR, 2, 20), line(expense, "200", null), line(bank, null, "200"));
    }

    @Test
    void aStatementRunsForAnyDatesInMonthlyColumnsAgainstAnEarlierDate() {
        postSales();
        var code = "DR" + sfx + "IS";
        var v = Actors.as(chief, () -> statements.propose(new StatementService.LayoutInput(code, "Income statement (synthetic)", "ACTIVITY",
                AccountingFixtures.EPOCH, List.of(new Line(10, "Revenue", Kind.ACCOUNTS, List.of(revenue), null, true),
                        new Line(20, "Expenses", Kind.ACCOUNTS, List.of(expense), null, false),
                        new Line(30, "Net income", Kind.TOTAL, null, List.of(10, -20), false)), "test layout")));
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), controller);

        var r = Actors.as(chief, () -> reports.statement(code, query(LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 2, 28), "MONTHLY",
                List.of(LocalDate.of(YEAR - 1, 2, 28)))));
        assertThat(r.columns()).extracting(ReportColumns.ReportColumn::label)
                .containsExactly("Jan " + YEAR, "Feb " + YEAR, "Total, Jan 1, " + YEAR + " to Feb 28, " + YEAR, "Jan 1, " + (YEAR - 1) + " to Feb 28, " + (YEAR - 1));
        var revenueLine = r.lines().stream().filter(l -> l.lineNo() == 10).findFirst().orElseThrow();
        assertThat(revenueLine.amounts()).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("1000"), new BigDecimal("500"), new BigDecimal("1500"), new BigDecimal("400"));
        var net = r.lines().stream().filter(l -> l.lineNo() == 30).findFirst().orElseThrow();
        assertThat(net.amounts().get(2)).isEqualByComparingTo("1300");
        assertThat(r.variances()).singleElement().satisfies(x -> {
            assertThat(x.amounts().get(0)).isEqualByComparingTo("1100");
            assertThat(x.percents().get(0)).isEqualByComparingTo("275.00");
        });
        assertThat(r.coverage()).contains("DR" + sfx);
        // a day's activity: the daily report of the first sale's day
        var day = Actors.as(chief, () -> reports.statement(code, query(LocalDate.of(YEAR, 1, 10), LocalDate.of(YEAR, 1, 10), "DAILY", List.of())));
        assertThat(day.lines().get(0).amounts().get(0)).isEqualByComparingTo("1000");
        assertThat(DatedReportsController.statementCsv(r)).contains("Variance: Total").contains("275.00");
        // the COA statements run by date too
        var sfp = Actors.as(chief, () -> reports.statement("COA_SFP", query(LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 2, 28), "NONE", List.of())));
        assertThat(sfp.name()).isEqualTo("Statement of Financial Position");
        assertThat(Actors.as(chief, () -> reports.definitions())).extracting(DatedReports.DatedDefinition::code)
                .contains("COA_SFP", "FUND_UTIL_PRIZE", "FUND_UTIL_CHARITY", "FUND_UTIL_OPERATING", code);
    }

    @Test
    void theTrialBalanceRollsUpTheChartGroupsByOfficeAndLeavesOutTheClosingEntries() {
        postSales();
        var closing = post("closing", LocalDate.of(YEAR, 12, 31), line(revenue, "1500", null), line(expense, null, "200"), line(equity, null, "1300"));
        // marked as the year-end closing posts it (YearEndService), without closing every period of the test year
        tx.executeWithoutResult(t -> {
            jdbc.sql("DISABLE TRIGGER acct.trg_journal_posted_immutable ON acct.journal").update();
            jdbc.sql("UPDATE acct.journal SET entry_kind = 'CLOSING' WHERE public_id = :id").param("id", closing).update();
            jdbc.sql("ENABLE TRIGGER acct.trg_journal_posted_immutable ON acct.journal").update();
        });
        var from = LocalDate.of(YEAR, 1, 1);
        var to = LocalDate.of(YEAR, 12, 31);

        var detail = Actors.as(chief, () -> reports.trialBalance(query(from, to, "NONE", List.of()), 0, "NONE", false));
        assertThat(detail.balanced()).isTrue();
        assertThat(detail.rows()).extracting(DatedReports.DatedTrialBalanceRow::accountCode).contains(bank, equity).doesNotContain(parent);
        assertThat(detail.rows()).filteredOn(r -> revenue.equals(r.accountCode())).singleElement()
                .satisfies(r -> assertThat(r.closing()).isEqualByComparingTo("0"));

        var pre = Actors.as(chief, () -> reports.trialBalance(query(from, to, "NONE", List.of()), 0, "NONE", true));
        assertThat(pre.stage()).isEqualTo("PRE_CLOSING");
        assertThat(pre.balanced()).isTrue();
        assertThat(pre.rows()).filteredOn(r -> revenue.equals(r.accountCode())).singleElement()
                .satisfies(r -> assertThat(r.closing()).isEqualByComparingTo("-1500"));

        var top = Actors.as(chief, () -> reports.trialBalance(query(from, to, "QUARTERLY", List.of()), 1, "OFFICE", false));
        assertThat(top.rows()).filteredOn(r -> parent.equals(r.accountCode())).singleElement().satisfies(r -> {
            assertThat(r.closing()).isEqualByComparingTo("1700"); // 400 of last year + 1,500 − 200
            assertThat(r.group()).contains("DR" + sfx);
            assertThat(r.columns()).hasSize(4);
            assertThat(r.columns().get(0)).isEqualByComparingTo("1700");
        });
        assertThat(top.groups()).hasSize(1);
        // last year's income not yet closed is shown apart, so the trial balance balances
        assertThat(top.rows()).anyMatch(r -> r.accountCode() == null && r.opening().compareTo(new BigDecimal("-400")) == 0);
        assertThat(DatedReportsController.trialBalanceCsv(top)).contains("Balance Q1 " + YEAR);
    }

    @Test
    void theFundUtilizationReportUsesPcsosFormatAndComparesTheLegalShare() {
        var from = LocalDate.of(YEAR, 3, 1);
        var to = LocalDate.of(YEAR, 3, 31);
        for (var f : List.of(new String[] {"PRIZE", "550"}, new String[] {"CHARITY", "300"}, new String[] {"OPERATING", "150"})) {
            post("allocation " + f[0], LocalDate.of(YEAR, 3, 5), line(FUND_CASH, f[0], unit, f[1], null), line(ALLOCATION, f[0], unit, null, f[1]));
        }
        post("IMAP", LocalDate.of(YEAR, 3, 20), line(MEDICAL, "CHARITY", unit, "120", null), line(FUND_CASH, "CHARITY", unit, null, "120"));

        var charity = Actors.as(chief, () -> reports.fundUtilization("CHARITY", query(from, to, "NONE", List.of())));
        assertThat(charity.source()).isEqualTo("APPROVED_LAYOUT");
        assertThat(charity.fundCode()).isEqualTo("CHARITY");
        var end = charity.lines().stream().filter(l -> l.lineNo() == 40).findFirst().orElseThrow();
        assertThat(end.amounts().get(0)).isEqualByComparingTo("180");
        assertThat(charity.legal().allocation()).isEqualByComparingTo("300");
        assertThat(charity.legal().totalAllocation()).isEqualByComparingTo("1000");
        assertThat(charity.legal().actualShare()).isEqualByComparingTo("0.30");
        assertThat(charity.legal().difference()).isEqualByComparingTo("0");

        // no PCSO format for the Prize Fund: the default format, from the charter
        var prize = Actors.as(chief, () -> reports.fundUtilization("PRIZE", query(from, to, "NONE", List.of())));
        assertThat(prize.source()).isEqualTo("DEFAULT_FORMAT");
        assertThat(prize.lines()).extracting(DatedReports.DatedLine::label).contains("Total utilization", "Fund balance at the end of the period");
        assertThat(prize.legal().legalAmount()).isEqualByComparingTo("550");
        var operating = Actors.as(chief, () -> reports.fundUtilization("OPERATING", query(from, to, "NONE", List.of())));
        assertThat(operating.legal().ceiling()).isTrue();
        assertThat(operating.legal().withinCeiling()).isTrue();
    }

    @Test
    void theReciprocalAccountsAreOffsetForTheWholeAgency() {
        var branch = new OrgFixtures(ctx).typed(chief, "DB" + sfx, "BRANCH", null, AccountingFixtures.EPOCH);
        var date = LocalDate.of(YEAR, 4, 10);
        post("fund the branch", date, line(DUE_FROM, "OPERATING", unit, "700", null), line(bank, "OPERATING", unit, null, "700"));
        post("branch books it", date, line(bank, "OPERATING", branch, "650", null), line(DUE_TO, "OPERATING", branch, null, "650"));
        var whole = new DatedReports.Query(LocalDate.of(YEAR, 4, 1), LocalDate.of(YEAR, 4, 30), "NONE", true, List.of(), "OPERATING", null, false,
                ReportingDimensions.By.ALL, true);
        var tb = Actors.as(chief, () -> reports.trialBalance(whole, 0, "NONE", false));
        assertThat(tb.eliminations()).extracting(DatedReports.DatedElimination::accountCode).contains(DUE_FROM, DUE_TO);
        assertThat(tb.rows()).extracting(DatedReports.DatedTrialBalanceRow::accountCode).doesNotContain(DUE_FROM, DUE_TO);
        assertThat(tb.reciprocalDifference()).isNotEmpty();
        assertThat(tb.balanced()).isTrue();
        var sfp = Actors.as(chief, () -> reports.statement("COA_SFP", whole));
        assertThat(sfp.eliminations()).extracting(DatedReports.DatedElimination::accountCode).contains(DUE_FROM, DUE_TO);
        // not offset when asked, nor for one office
        var gross = new DatedReports.Query(whole.from(), whole.to(), "NONE", true, List.of(), "OPERATING", null, false, ReportingDimensions.By.ALL, false);
        assertThat(Actors.as(chief, () -> reports.trialBalance(gross, 0, "NONE", false)).eliminations()).isEmpty();
        assertThat(Actors.as(chief, () -> reports.trialBalance(query(whole.from(), whole.to(), "NONE", List.of()), 0, "NONE", false)).rows())
                .extracting(DatedReports.DatedTrialBalanceRow::accountCode).contains(DUE_FROM);
    }

    @Test
    void theStatementOfChangesInEquityByDatesKeepsItsComponentColumns() {
        // a layout with components of equity, as COA_SCE (government equity; retained earnings with the year's result)
        var code = "DRSCE" + sfx;
        var v = Actors.as(chief, () -> statements.propose(new StatementService.LayoutInput(code, "Changes in equity (test)", "BALANCE",
                LocalDate.of(YEAR, 1, 1), List.of(
                        new Line(10, "Balance at the start", Kind.ACCOUNTS, List.of(equity, revenue, expense), null, true, Basis.OPENING),
                        new Line(20, "Changes", Kind.HEADER, null, null, false),
                        new Line(21, "Net income", Kind.ACCOUNTS, List.of(revenue, expense), null, true, Basis.ACTIVITY, 1),
                        new Line(22, "Additional government equity", Kind.ACCOUNTS, List.of(equity), null, true, Basis.ACTIVITY),
                        new Line(29, "Total changes", Kind.TOTAL, null, List.of(21, 22), false),
                        new Line(30, "Balance at the end", Kind.TOTAL, null, List.of(10, 29), false)), "test",
                List.of(new StatementLayout.Column("Government equity", List.of(equity)),
                        new StatementLayout.Column("Retained earnings", List.of(revenue, expense))))));
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), controller);
        post("capital", LocalDate.of(YEAR - 1, 12, 1), line(bank, "5000", null), line(equity, null, "5000"));
        post("income", LocalDate.of(YEAR, 3, 5), line(bank, "800", null), line(revenue, null, "800"));
        post("more capital", LocalDate.of(YEAR, 3, 20), line(bank, "300", null), line(equity, null, "300"));
        post("cost", LocalDate.of(YEAR, 3, 25), line(expense, "100", null), line(bank, null, "100"));

        var sce = Actors.as(chief, () -> reports.statement(code, query(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), "NONE", List.of())));
        assertThat(sce.components()).containsExactly("Government equity", "Retained earnings");
        assertThat(sce.lines()).filteredOn(l -> l.lineNo() == 10).singleElement().satisfies(l -> {
            assertThat(l.amounts().get(0)).isEqualByComparingTo("5000");
            assertThat(l.components()).usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("5000"), BigDecimal.ZERO);
        });
        assertThat(sce.lines()).filteredOn(l -> l.lineNo() == 21).singleElement()
                .satisfies(l -> assertThat(l.components()).usingElementComparator(BigDecimal::compareTo).containsExactly(BigDecimal.ZERO, new BigDecimal("700")));
        assertThat(sce.lines()).filteredOn(l -> l.lineNo() == 20).singleElement().satisfies(l -> assertThat(l.components()).isNull());
        assertThat(sce.lines()).filteredOn(l -> l.lineNo() == 30).singleElement().satisfies(l -> {
            assertThat(l.amounts().get(0)).isEqualByComparingTo("6000");
            assertThat(l.components()).usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("5300"), new BigDecimal("700"));
        });
        assertThat(DatedReportsController.statementCsv(sce)).contains("Government equity (", "5300.00,700.00");
    }

    @Test
    void theTrialBalanceGroupsByAChartSegmentWithItsValueNames() {
        // TOR 6.7 with the chart segments of increment 75: a program segment, approved with two values
        var seg = "S" + sfx;
        var cc = new ph.gov.pcso.fas.accounting.internal.ChartControlDemoSupport(ctx);
        cc.segment(chief, controller, seg, "Program " + sfx, "Synthetic program segment", 60, 2, 6, AccountingFixtures.EPOCH, "test");
        cc.value(chief, controller, seg, "PA", "Medical assistance program", AccountingFixtures.EPOCH, "test");
        cc.value(chief, controller, seg, "PB", "Calamity assistance program", AccountingFixtures.EPOCH, "test");
        post("program A", LocalDate.of(YEAR, 4, 3), line(expense, "250", null).withSegments(java.util.Map.of(seg, "PA")), line(bank, null, "250"));
        post("program B", LocalDate.of(YEAR, 4, 4), line(expense, "90", null).withSegments(java.util.Map.of(seg, "PB")), line(bank, null, "90"));
        post("program A again", LocalDate.of(YEAR, 4, 9), line(expense, "10", null).withSegments(java.util.Map.of(seg, "PA")), line(bank, null, "10"));
        post("deposit", LocalDate.of(YEAR, 4, 1), line(bank, "1000", null), line(revenue, null, "1000"));

        var tb = Actors.as(chief, () -> reports.trialBalance(query(LocalDate.of(YEAR, 4, 1), LocalDate.of(YEAR, 4, 30), "NONE", List.of()), 0, "SEGMENT",
                false, seg));
        assertThat(tb.groupBy()).isEqualTo("SEGMENT");
        assertThat(tb.balanced()).isTrue();
        assertThat(tb.rows()).filteredOn(r -> expense.equals(r.accountCode())).extracting(DatedReports.DatedTrialBalanceRow::group, r -> r.closing().intValue())
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("PA Medical assistance program", 260),
                        org.assertj.core.groups.Tuple.tuple("PB Calamity assistance program", 90));
        assertThat(tb.rows()).filteredOn(r -> bank.equals(r.accountCode())).singleElement()
                .satisfies(r -> assertThat(r.group()).isEqualTo("No Program " + sfx));
        assertThat(tb.groups()).extracting(DatedReports.DatedGroupTotal::group).contains("PA Medical assistance program", "No Program " + sfx);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Actors.as(chief, () -> reports.trialBalance(
                query(LocalDate.of(YEAR, 4, 1), LocalDate.of(YEAR, 4, 30), "NONE", List.of()), 0, "SEGMENT", false, null)))
                .isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.RuleViolation.class);
    }

    @Test
    void aSavedAdHocReportRunsOnItsScheduleAndTheUserIsToldThroughTheBell() {
        var saved = Actors.as(chief, () -> adhoc.create(new AdHocReportService.SaveRequest("Scheduled GL " + sfx, false,
                new AdHocQuery.Definition("GL_LINES", List.of(new AdHocQuery.Column("accountCode", null, null), new AdHocQuery.Column("debit", "SUM", null)),
                        List.of(), List.of()))));
        var s = Actors.as(chief, () -> schedules.schedule(new AdHocSchedules.ScheduleRequest(saved.id(), "MONTHLY", "PREVIOUS_MONTH")));
        assertThat(s.nextRunOn().getDayOfMonth()).isEqualTo(1);
        var before = notices();
        assertThat(schedules.runDue(s.nextRunOn())).isGreaterThanOrEqualTo(1);
        assertThat(notices()).isEqualTo(before + 1);
        var outputs = Actors.as(chief, () -> schedules.outputs(s.id()));
        assertThat(outputs).singleElement().satisfies(o -> assertThat(o.to()).isEqualTo(s.nextRunOn().minusDays(1)));
        assertThat(Actors.as(chief, () -> schedules.output(outputs.get(0).id())).content()).contains("Account");
        var after = Actors.as(chief, () -> schedules.mine()).stream().filter(x -> x.id().equals(s.id())).findFirst().orElseThrow();
        assertThat(after.nextRunOn()).isEqualTo(s.nextRunOn().plusMonths(1));
        Actors.as(chief, () -> schedules.cancel(s.id()));
        assertThat(Actors.as(chief, () -> schedules.mine()).stream().filter(x -> x.id().equals(s.id())).findFirst().orElseThrow().active()).isFalse();
    }

    private long notices() {
        return jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'REPORT' AND channel = 'IN_APP'")
                .param("u", chief).query(Long.class).single();
    }
}
