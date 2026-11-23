package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * The accounting core on SQL Server: chart of accounts, periods, the posting engine, approval, reversal,
 * immutability, trial balance and journal upload. Accounts, years, number formats and amounts are synthetic test
 * data, not PCSO's chart or rules.
 */
@Tag("MP-5.1-01")
@Tag("MP-5.1-02")
@Tag("MP-5.1-03")
@Tag("MP-5.1-04")
@Tag("MP-5.3-05")
@Tag("MP-5.3-13")
@Tag("MP-5.3-14")
@Tag("MP-5.3-15")
@Tag("MP-5.4-03")
@Tag("MP-5.5-01")
@Tag("MP-5.5-02")
@Tag("TOR-4.1")
@Tag("TOR-4.4")
@Tag("TOR-4.5")
@Tag("TOR-1.5")
class AccountingIT extends SqlServerIntegrationTest {

    /** Each test gets its own fiscal year so period states never collide. */
    private static final AtomicInteger YEARS = new AtomicInteger(2101);
    private static final LocalDate EPOCH = LocalDate.of(2000, 1, 1);

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ChartService chart;
    @Autowired
    PeriodService periods;
    @Autowired
    JournalService journals;
    @Autowired
    PostingApi postingApi;
    @Autowired
    LedgerReports reports;
    @Autowired
    AutoReversalJob autoReversal;
    @Autowired
    ConfigLookup config;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long accountant, chief, controller;
    UUID unit;
    String sfx;
    String cash, income, expense, payable;
    int year;
    PeriodService.YearView fy;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("Accountant");
        chief = fx.user("Chief Accountant");
        controller = fx.user("Controller");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        new AccountingFixtures(ctx).ensureConfig();

        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "AC" + sfx, EPOCH);
        cash = account("1-" + sfx, "ASSET", false, null);
        payable = account("2-" + sfx, "LIABILITY", true, "SUPPLIER");
        income = account("4-" + sfx, "INCOME", false, null);
        expense = account("5-" + sfx, "EXPENSE", false, null);

        year = YEARS.getAndIncrement();
        fy = Actors.as(chief, () -> periods.createYear(year, null, "test year"));
    }

    private String account(String code, String type, boolean control, String subledger) {
        Actors.as(controller, () -> tx.execute(s -> chart.createUnchecked(new ChartService.AccountSpec(code, type, code + " test account",
                null, false, true, control, subledger, true, EPOCH, "test fixture"), "COA_ACCOUNT_CREATED")));
        return code;
    }

    private PeriodService.PeriodView period(int no) {
        return fy.periods().stream().filter(p -> p.periodNo() == no).findFirst().orElseThrow();
    }

    private void setStatus(int periodNo, AccountingPeriod.Status... path) {
        for (var s : path) {
            Actors.as(chief, () -> periods.transition(period(periodNo).id(), s, "test"));
        }
    }

    private LocalDate day(int month, int day) {
        return LocalDate.of(year, month, day);
    }

    private JournalService.LineInput dr(String acct, String amount) {
        return new JournalService.LineInput(acct, "OPERATING", unit, null, new BigDecimal(amount), null, null, null);
    }

    private JournalService.LineInput cr(String acct, String amount) {
        return new JournalService.LineInput(acct, "OPERATING", unit, null, null, new BigDecimal(amount), null, null);
    }

    private JournalService.JournalView draft(LocalDate date, LocalDate autoReverse, JournalService.LineInput... lines) {
        return Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, "Test journal",
                autoReverse, List.of(lines))));
    }

    private JournalService.JournalView approveJournal(UUID id) {
        Actors.as(accountant, () -> journals.submit(id));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, id, chief);
        return Actors.as(chief, () -> journals.get(id));
    }

    private BigDecimal net(String acct, int periodNo) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b
                JOIN acct.account a ON a.id = b.account_id JOIN acct.accounting_period p ON p.id = b.period_id
                WHERE a.code = :code AND p.public_id = :pid
                """).param("code", acct).param("pid", period(periodNo).id().toString()).query(BigDecimal.class).single();
    }

    @Test
    void fiscalYearHasTwelveMonthsPlusConfiguredAdjustmentPeriods() {
        assertThat(fy.periods()).hasSize(15);
        assertThat(fy.periods().stream().filter(p -> p.kind().equals("ADJUSTMENT"))).hasSize(3)
                .allSatisfy(p -> assertThat(p.startDate()).isEqualTo(day(12, 1)));
        assertThat(period(2).endDate()).isEqualTo(LocalDate.of(year, 2, 1).plusMonths(1).minusDays(1));
        assertThat(fy.periods()).allSatisfy(p -> assertThat(p.status()).isEqualTo("FUTURE"));
    }

    @Test
    void approvedJournalIsNumberedPostedAndBalanced() {
        setStatus(3, AccountingPeriod.Status.OPEN);
        var d = draft(day(3, 15), null, dr(cash, "1500.25"), cr(income, "1500.25"));
        assertThat(d.status()).isEqualTo("DRAFT");
        assertThat(d.journalNo()).isNull(); // numbered only when posted (TOR 4.1)

        var posted = approveJournal(d.id());
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(posted.journalNo()).startsWith("JEV-" + year + "-");
        assertThat(posted.periodName()).isEqualTo(period(3).name());
        assertThat(net(cash, 3)).isEqualByComparingTo("1500.25");
        assertThat(net(income, 3)).isEqualByComparingTo("-1500.25");

        var tb = Actors.as(chief, () -> reports.trialBalance(period(3).id(), null, unit));
        assertThat(tb.balanced()).isTrue();
        assertThat(tb.rows()).extracting(LedgerReports.TrialBalanceRow::accountCode).containsExactly(cash, income);

        var gl = Actors.as(chief, () -> reports.generalLedger(cash, day(1, 1), day(12, 31), null, null));
        assertThat(gl.lines()).singleElement().satisfies(l -> {
            assertThat(l.journalNo()).isEqualTo(posted.journalNo());
            assertThat(l.balance()).isEqualByComparingTo("1500.25");
        });
    }

    @Test
    void unbalancedJournalCannotBeSubmittedAndSaysWhy() {
        setStatus(3, AccountingPeriod.Status.OPEN);
        var d = draft(day(3, 2), null, dr(cash, "100"), cr(income, "90"));
        assertThat(Actors.as(accountant, () -> journals.get(d.id())).problems())
                .extracting(DomainException.Violation::code).contains("UNBALANCED");
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.submit(d.id())))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "JOURNAL_INVALID");
    }

    @Test
    void controlAccountNeedsASubledgerReference() {
        setStatus(3, AccountingPeriod.Status.OPEN);
        var d = draft(day(3, 2), null, dr(expense, "10"), cr(payable, "10"));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.submit(d.id())))
                .isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.violations())
                        .extracting(DomainException.Violation::code).contains("SUBLEDGER_REQUIRED"));
    }

    @Test
    void preparerCannotApproveOwnJournal() {
        setStatus(3, AccountingPeriod.Status.OPEN);
        new IdentityFixtures(ctx).activeGrant(accountant, "CHIEF_ACCOUNTANT");
        var d = draft(day(3, 3), null, dr(cash, "5"), cr(income, "5"));
        Actors.as(accountant, () -> journals.submit(d.id()));
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), accountant))
                .isInstanceOf(Errors.SodViolation.class);
    }

    @Test
    void closedPeriodsRefusePostings() {
        setStatus(4, AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED);
        // Subledger (system) postings stop at soft close ...
        assertThatThrownBy(() -> systemPost(day(4, 10), "K-" + sfx, "10"))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PERIOD_SOFT_CLOSED");
        // ... while an adjustment approved by someone holding acct:period:post_soft_closed still posts (G §9).
        var adj = draft(day(4, 11), null, dr(cash, "7"), cr(income, "7"));
        assertThat(approveJournal(adj.id()).status()).isEqualTo("POSTED");

        setStatus(4, AccountingPeriod.Status.HARD_CLOSED);
        setStatus(5, AccountingPeriod.Status.OPEN);
        var late = draft(day(5, 1), null, dr(cash, "3"), cr(income, "3"));
        // re-dated into the hard-closed period, the draft can be saved but not submitted
        Actors.as(accountant, () -> journals.update(late.id(), new JournalService.JournalInput(day(4, 30), day(4, 30), false,
                "late", null, List.of(dr(cash, "3"), cr(income, "3")))));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.submit(late.id())))
                .isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.violations())
                        .extracting(DomainException.Violation::code).contains("PERIOD_NOT_OPEN"));
    }

    @Test
    void approvalIsRolledBackIfThePeriodClosedMeanwhile() {
        setStatus(6, AccountingPeriod.Status.OPEN);
        var d = draft(day(6, 5), null, dr(cash, "9"), cr(income, "9"));
        Actors.as(accountant, () -> journals.submit(d.id()));
        setStatus(6, AccountingPeriod.Status.SOFT_CLOSED);
        jdbc.sql("UPDATE acct.accounting_period SET status = 'HARD_CLOSED' WHERE public_id = :id")
                .param("id", period(6).id().toString()).update(); // bypass the pending-journal guard on purpose
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), chief))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PERIOD_CLOSED");
        assertThat(new WorkflowFixtures(ctx).instanceStatus(JournalService.WORKFLOW, d.id())).isEqualTo("IN_PROGRESS");
        assertThat(Actors.as(chief, () -> journals.get(d.id())).status()).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void hardCloseWaitsForPendingJournals() {
        setStatus(7, AccountingPeriod.Status.OPEN);
        draft(day(7, 5), null, dr(cash, "1"), cr(income, "1"));
        setStatus(7, AccountingPeriod.Status.SOFT_CLOSED);
        assertThatThrownBy(() -> setStatus(7, AccountingPeriod.Status.HARD_CLOSED))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PENDING_JOURNALS");
    }

    @Test
    void hardClosedPeriodReopensOnlyWithAnotherPersonsApproval() {
        setStatus(8, AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED);
        assertThatThrownBy(() -> setStatus(8, AccountingPeriod.Status.OPEN)).isInstanceOf(Errors.Conflict.class);
        var pid = period(8).id();
        Actors.as(chief, () -> periods.requestReopen(pid, "Correct a misposting found by COA"));
        var reopenId = jdbc.sql("""
                SELECT r.public_id FROM acct.period_reopen_request r JOIN acct.accounting_period p ON p.id = r.period_id
                WHERE p.public_id = :id AND r.status = 'PENDING_APPROVAL'
                """).param("id", pid.toString()).query(String.class).single();
        new WorkflowFixtures(ctx).approve(PeriodService.WORKFLOW, reopenId, controller);
        assertThat(Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == year).findFirst().orElseThrow()
                .periods().get(7).status()).isEqualTo("OPEN");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM acct.period_status_history h JOIN acct.accounting_period p ON p.id = h.period_id
                WHERE p.public_id = :id
                """).param("id", pid.toString()).query(Long.class).single()).isEqualTo(4L);
    }

    private PostingApi.Posted systemPost(LocalDate date, String key, String amount) {
        return Actors.as(accountant, () -> tx.execute(s -> postingApi.post(new PostingApi.PostingRequest("cash", "TEST_RECEIPT",
                key, "ISSUED", "test:" + key, date, date, false, "Test receipt " + key, List.of(
                        new PostingApi.Line(cash, "OPERATING", unit, new BigDecimal(amount), null, null, null, null),
                        new PostingApi.Line(income, "OPERATING", unit, null, new BigDecimal(amount), null, null, null))))));
    }

    @Test
    void subledgerPostingIsIdempotent() {
        setStatus(9, AccountingPeriod.Status.OPEN);
        var first = systemPost(day(9, 1), "R-" + sfx, "250.00");
        var again = systemPost(day(9, 1), "R-" + sfx, "250.00");
        assertThat(first.alreadyPosted()).isFalse();
        assertThat(again.alreadyPosted()).isTrue();
        assertThat(again.journalId()).isEqualTo(first.journalId());
        assertThat(net(cash, 9)).isEqualByComparingTo("250.00");
        var view = Actors.as(chief, () -> journals.get(first.journalId()));
        assertThat(view.sources()).containsExactly(new JournalService.SourceLink("TEST_RECEIPT", "R-" + sfx, "ISSUED"));
    }

    @Test
    void failedPostingLeavesNothingBehind() {
        setStatus(9, AccountingPeriod.Status.OPEN);
        var before = jdbc.sql("SELECT COUNT(*) FROM acct.journal").query(Long.class).single();
        assertThatThrownBy(() -> Actors.as(accountant, () -> tx.execute(s -> postingApi.post(new PostingApi.PostingRequest("cash",
                "TEST_RECEIPT", "X-" + sfx, "ISSUED", null, day(9, 2), day(9, 2), false, "bad", List.of(
                        new PostingApi.Line(cash, "OPERATING", unit, new BigDecimal("1"), null, null, null, null),
                        new PostingApi.Line(income, "CHARITY", unit, null, new BigDecimal("1"), null, null, null)))))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM acct.journal").query(Long.class).single()).isEqualTo(before);
    }

    @Test
    void postedJournalIsReversedNotEdited() {
        setStatus(10, AccountingPeriod.Status.OPEN);
        var posted = approveJournal(draft(day(10, 3), null, dr(expense, "80"), cr(cash, "80")).id());

        assertThatThrownBy(() -> jdbc.sql("UPDATE acct.journal SET description = N'tampered' WHERE public_id = :id")
                .param("id", posted.id().toString()).update()).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.sql("""
                DELETE FROM acct.journal_line WHERE journal_id = (SELECT id FROM acct.journal WHERE public_id = :id)
                """).param("id", posted.id().toString()).update()).hasMessageContaining("cannot be changed");

        var rev = Actors.as(accountant, () -> journals.requestReversal(posted.id(), day(10, 20), "Wrong expense account"));
        new WorkflowFixtures(ctx).approve(JournalService.REVERSAL_WORKFLOW, rev.id(), chief);
        var original = Actors.as(chief, () -> journals.get(posted.id()));
        var reversal = Actors.as(chief, () -> journals.get(rev.id()));
        assertThat(original.status()).isEqualTo("REVERSED");
        assertThat(original.reversedByNo()).isEqualTo(reversal.journalNo());
        assertThat(reversal.status()).isEqualTo("POSTED");
        assertThat(reversal.reversalOfNo()).isEqualTo(posted.journalNo());
        assertThat(net(expense, 10)).isEqualByComparingTo("0");
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.requestReversal(posted.id(), day(10, 21), "again")))
                .isInstanceOf(Errors.Conflict.class);

        // TOR 4.5: re-enter by copying
        var copy = Actors.as(accountant, () -> journals.copy(posted.id()));
        assertThat(copy.status()).isEqualTo("DRAFT");
        assertThat(copy.lines()).hasSize(2);
    }

    @Test
    void accrualsReverseAutomaticallyOnTheirDate() {
        setStatus(11, AccountingPeriod.Status.OPEN);
        setStatus(12, AccountingPeriod.Status.OPEN);
        var accrual = approveJournal(draft(day(11, 30), day(12, 1), dr(expense, "40"), cr(income, "40")).id());
        assertThat(autoReversal.run(day(11, 30))).isZero(); // not due yet
        assertThat(autoReversal.run(day(12, 1))).isEqualTo(1);
        var after = Actors.as(chief, () -> journals.get(accrual.id()));
        assertThat(after.status()).isEqualTo("REVERSED");
        var reversal = Actors.as(chief, () -> journals.get(after.reversedBy()));
        assertThat(reversal.postingDate()).isEqualTo(day(12, 1));
        assertThat(net(expense, 11)).isEqualByComparingTo("40");
        assertThat(net(expense, 12)).isEqualByComparingTo("-40");
        assertThat(autoReversal.run(day(12, 2))).isZero(); // never twice
    }

    @Test
    void chartChangesNeedApprovalAndKeepHistory() {
        var code = "6-" + sfx;
        var change = Actors.as(accountant, () -> chart.requestCreate(new ChartService.AccountSpec(code, "EXPENSE",
                "Synthetic expense", null, false, true, false, null, true, EPOCH, "test")));
        assertThat(Actors.as(accountant, () -> chart.chart(LocalDate.now())).stream().map(ChartService.AccountNode::code))
                .doesNotContain(code);
        new WorkflowFixtures(ctx).approve(ChartService.WORKFLOW, change.id(), controller);
        var rename = Actors.as(accountant, () -> chart.requestChange(code, new ChartService.AccountSpec(code, null,
                "Synthetic expense (renamed)", null, false, null, null, null, null, LocalDate.of(2050, 1, 1), "rename")));
        new WorkflowFixtures(ctx).approve(ChartService.WORKFLOW, rename.id(), controller);
        var history = Actors.as(accountant, () -> chart.history(code));
        assertThat(history).hasSize(2);
        assertThat(history.get(0).validTo()).isEqualTo(LocalDate.of(2049, 12, 31));
        assertThat(Actors.as(accountant, () -> chart.chart(LocalDate.of(2049, 6, 1))).stream()
                .filter(a -> a.code().equals(code)).findFirst().orElseThrow().name()).isEqualTo("Synthetic expense");
    }

    @Test
    void journalUploadPostsEachBalancedJournalOnApproval() {
        setStatus(2, AccountingPeriod.Status.OPEN);
        var unitCode = "AC" + sfx;
        var header = "journal_ref,posting_date,description,line_no,account_code,fund_code,org_unit_code,debit,credit\n";
        var good = header
                + "J1-" + sfx + "," + day(2, 3) + ",Upload one,1," + cash + ",OPERATING," + unitCode + ",100.00,\n"
                + "J1-" + sfx + "," + day(2, 3) + ",Upload one,2," + income + ",OPERATING," + unitCode + ",,100.00\n"
                + "J2-" + sfx + "," + day(2, 4) + ",Upload two,1," + expense + ",OPERATING," + unitCode + ",30.00,\n"
                + "J2-" + sfx + "," + day(2, 4) + ",Upload two,2," + cash + ",OPERATING," + unitCode + ",,30.00\n";
        var job = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "journals.csv",
                new ByteArrayInputStream(good.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).isEqualTo("VALIDATED");
        Actors.as(accountant, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_JOURNALS", job.id(), chief);
        assertThat(net(cash, 2)).isEqualByComparingTo("70.00");
        var imported = Actors.as(chief, () -> journals.search(new JournalService.SearchFilter("POSTED", "IMPORTED", null,
                day(2, 1), day(2, 28), sfx, null)));
        assertThat(imported).hasSize(2);

        var unbalanced = header
                + "J3-" + sfx + "," + day(2, 5) + ",Bad,1," + cash + ",OPERATING," + unitCode + ",10.00,\n"
                + "J3-" + sfx + "," + day(2, 5) + ",Bad,2," + income + ",OPERATING," + unitCode + ",,9.00\n";
        var bad = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "bad.csv",
                new ByteArrayInputStream(unbalanced.getBytes(StandardCharsets.UTF_8))));
        assertThat(bad.status()).isEqualTo("HAS_ERRORS");

        // the same file again is refused outright (by its hash); the same journal in another file is a duplicate
        assertThatThrownBy(() -> Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "again.csv",
                new ByteArrayInputStream(good.getBytes(StandardCharsets.UTF_8))))).isInstanceOf(Errors.Conflict.class);
        var again = header + good.lines().skip(1).limit(2).map(l -> l + "\n").reduce("", String::concat);
        var duplicate = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "again.csv",
                new ByteArrayInputStream(again.getBytes(StandardCharsets.UTF_8))));
        assertThat(duplicate.duplicateRows()).isEqualTo(2);
    }
}
