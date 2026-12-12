package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Closing (TOR 5.1-5.3): adjustment periods with their purposes, soft close by module, the closing checklist with its
 * overrides, postings dated in a closed month, the year-end worksheet before and after adjustments, a new year open
 * while the old one awaits its hard close, and late audit adjustments closed again. Fiscal years 2164-2171 are this
 * test's; data is synthetic.
 */
@Tag("MP-5.4-01")
class ClosingIT extends SqlServerIntegrationTest {

    private static final AtomicInteger YEARS = new AtomicInteger(2164);
    private static final String EQUITY = "3-YEAREND-TEST";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    PeriodService periods;
    @Autowired
    PeriodCloseService closing;
    @Autowired
    AdjustedTrialBalance worksheet;
    @Autowired
    YearEndService yearEnd;
    @Autowired
    LedgerReports reports;
    @Autowired
    PostingApi posting;
    @Autowired
    JdbcClient jdbc;

    long accountant, chief, controller, maker, checker;
    UUID unit;
    String sfx, cash, income, expense;
    AccountingFixtures acct;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("Accountant");
        chief = fx.user("Chief Accountant");
        controller = fx.user("Controller");
        maker = fx.user("Config Maker");
        checker = fx.user("Config Approver");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        fx.activeGrant(maker, "CONFIG_MAKER");
        fx.activeGrant(checker, "CONFIG_APPROVER");
        acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (YearEndAndRecurringIT.class) {
            if (ctx.getBean(ConfigLookup.class).effective(YearEndService.EQUITY_KEY, AccountingFixtures.EPOCH).isEmpty()) {
                acct.account(controller, EQUITY, "EQUITY", null, true, false, null);
                new ConfigTestSupport(ctx).approved(maker, checker, YearEndService.EQUITY_KEY, EQUITY, AccountingFixtures.EPOCH);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "CL" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1-CL" + sfx, "ASSET", null, true, false, null);
        income = acct.account(controller, "4-CL" + sfx, "INCOME", null, true, false, null);
        expense = acct.account(controller, "5-CL" + sfx, "EXPENSE", null, true, false, null);
    }

    private int newYear() {
        var y = YEARS.getAndIncrement();
        acct.year(chief, y);
        return y;
    }

    private List<PeriodService.PeriodView> periodsOf(int year) {
        return yearView(year).periods();
    }

    private PeriodService.YearView yearView(int year) {
        return Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == year).findFirst().orElseThrow();
    }

    private PeriodService.PeriodView period(int year, int no) {
        return periodsOf(year).stream().filter(p -> p.periodNo() == no).findFirst().orElseThrow();
    }

    private void move(int year, int no, AccountingPeriod.Status... steps) {
        for (var s : steps) {
            Actors.as(chief, () -> periods.transition(period(year, no).id(), s, "closing test"));
        }
    }

    private JournalService.LineInput line(String account, String debit, String credit) {
        return new JournalService.LineInput(account, "OPERATING", unit, null, debit == null ? null : new BigDecimal(debit),
                credit == null ? null : new BigDecimal(credit), null, null);
    }

    private UUID manual(LocalDate date, boolean adjustment, LocalDate autoReverseOn, JournalService.LineInput... lines) {
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, adjustment, "closing test", autoReverseOn, List.of(lines))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), chief);
        return d.id();
    }

    private PostingApi.Posted system(String module, String sourceType, LocalDate date, boolean adjustment, String debit, String credit, String amount) {
        var a = new BigDecimal(amount);
        var ref = "CL-" + sfx + "-" + System.nanoTime();
        return Actors.as(accountant, () -> new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)).execute(s -> posting.post(
                new PostingApi.PostingRequest(module, sourceType, ref, "POSTED", "cl:" + ref, date, date, adjustment, "closing test " + sourceType,
                        List.of(new PostingApi.Line(debit, "OPERATING", unit, a, null, "test", null, null),
                                new PostingApi.Line(credit, "OPERATING", unit, null, a, "test", null, null))))));
    }

    @Test
    void aYearHasFifteenPeriodsWithAdjustmentPurposesAndMoreOnlyWithApproval() {
        var year = newYear();
        var ps = periodsOf(year);
        assertThat(ps).hasSize(15);
        assertThat(ps.stream().filter(p -> p.kind().equals("ADJUSTMENT")).map(PeriodService.PeriodView::purpose))
                .containsExactly("Year-end adjustments (accruals, depreciation, valuations)", "COA audit adjustments after the Annual Audit Report",
                        "Closing entries and final audit adjustments");
        assertThatThrownBy(() -> Actors.as(chief, () -> periods.addAdjustmentPeriods(year, "one more")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "NO_MORE_PERIODS");
        Actors.as(chief, () -> closing.changePurpose(period(year, 14).id(), "COA audit adjustments, AAR (test)", "per the AAR"));
        assertThat(period(year, 14).purpose()).isEqualTo("COA audit adjustments, AAR (test)");
    }

    @Test
    void aModuleClosedForAMonthCannotPostWhileTheLedgerAndOtherModulesStillCan() {
        var year = newYear();
        move(year, 1, AccountingPeriod.Status.OPEN);
        var jan = period(year, 1).id();
        Actors.as(chief, () -> closing.closeModule(jan, "cashmanagement", "Collections of January closed"));
        assertThat(period(year, 1).closedModules()).containsExactly("Cash management (collections, deposits, petty cash, transfers)");
        var d = LocalDate.of(year, 1, 20);
        assertThatThrownBy(() -> system("cashmanagement", "DEMO_COLLECTION", d, false, cash, income, "10"))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PERIOD_MODULE_CLOSED");
        assertThat(system("accountspayable", "DEMO_VOUCHER", d, false, expense, cash, "4").journalNo()).isNotBlank();
        manual(d, false, null, line(expense, "1", null), line(cash, null, "1")); // general-ledger adjustment still posts
        Actors.as(chief, () -> closing.reopenModule(jan, "cashmanagement", "A late collection report"));
        assertThat(system("cashmanagement", "DEMO_COLLECTION", d, false, cash, income, "10").journalNo()).isNotBlank();
        var events = Actors.as(chief, () -> closing.history(year)).stream().map(PeriodCloseService.HistoryEvent::event).toList();
        assertThat(events).contains("Module closed", "Module reopened", "Future → Open");
    }

    @Test
    void theClosingChecklistMustBeMetOrOverriddenWithAReasonAndIsKept() {
        var year = newYear();
        move(year, 3, AccountingPeriod.Status.OPEN);
        manual(LocalDate.of(year, 3, 5), false, LocalDate.of(year, 3, 20), line(expense, "25", null), line(cash, null, "25")); // accrual due in March
        var march = period(year, 3).id();
        var list = Actors.as(chief, () -> closing.checklist(march, AccountingPeriod.Status.SOFT_CLOSED));
        assertThat(list.ready()).isFalse();
        assertThat(list.items()).anySatisfy(i -> {
            assertThat(i.code()).isEqualTo("ACCRUALS_REVERSED");
            assertThat(i.status()).isEqualTo("FAIL");
        });
        assertThatThrownBy(() -> Actors.as(chief, () -> periods.transition(march, AccountingPeriod.Status.SOFT_CLOSED, "month end")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "CHECKLIST_NOT_MET");
        Actors.as(chief, () -> periods.transition(march, AccountingPeriod.Status.SOFT_CLOSED, "month end",
                Map.of("ACCRUALS_REVERSED", "Reversal runs with the next job (test)")));
        assertThat(period(year, 3).status()).isEqualTo("SOFT_CLOSED");
        assertThat(jdbc.sql("""
                SELECT result FROM acct.period_close_check c JOIN acct.accounting_period p ON p.id = c.period_id
                WHERE p.public_id = :p AND c.check_code = 'ACCRUALS_REVERSED'
                """).param("p", march.toString()).query(String.class).list()).containsExactly("OVERRIDDEN");
        assertThat(Actors.as(chief, () -> closing.history(year))).anySatisfy(e -> {
            assertThat(e.event()).isEqualTo("Checklist item overridden at soft-closed");
            assertThat(e.reason()).isEqualTo("Reversal runs with the next job (test)");
        });
    }

    @Test
    void aDocumentDatedInAClosedMonthMovesToTheNextOpenMonthOnlyUnderTheSetting() {
        var year = newYear();
        var cfg = new ConfigTestSupport(ctx);
        // the setting in force on the document's date decides: NEXT_OPEN_PERIOD for this year only
        cfg.approved(maker, checker, PeriodCloseService.CLOSED_PERIOD_KEY, PeriodCloseService.NEXT_OPEN_PERIOD, LocalDate.of(year, 1, 1));
        cfg.approved(maker, checker, PeriodCloseService.CLOSED_PERIOD_KEY, PeriodCloseService.REFUSE, LocalDate.of(year + 1, 1, 1));
        move(year, 1, AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED);
        move(year, 2, AccountingPeriod.Status.OPEN);
        var posted = system("accountspayable", "DEMO_VOUCHER", LocalDate.of(year, 1, 15), false, expense, cash, "7");
        var row = jdbc.sql("""
                SELECT j.document_date, j.posting_date, s.original_date, s.reason FROM acct.journal j
                JOIN acct.posting_date_shift s ON s.journal_id = j.id WHERE j.public_id = :j
                """).param("j", posted.journalId().toString())
                .query((rs, n) -> new Object[] {rs.getDate(1).toLocalDate(), rs.getDate(2).toLocalDate(), rs.getDate(3).toLocalDate(), rs.getString(4)}).single();
        assertThat(row[0]).isEqualTo(LocalDate.of(year, 1, 15));
        assertThat(row[1]).isEqualTo(LocalDate.of(year, 2, 1));
        assertThat(row[2]).isEqualTo(LocalDate.of(year, 1, 15));
        assertThat((String) row[3]).contains("soft-closed");
        assertThat(Actors.as(chief, () -> closing.history(year))).anyMatch(e -> e.event().equals("Posting moved from a closed period"));

        var other = newYear(); // REFUSE (the default) in force: refused as before
        move(other, 1, AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED);
        move(other, 2, AccountingPeriod.Status.OPEN);
        assertThatThrownBy(() -> system("accountspayable", "DEMO_VOUCHER", LocalDate.of(other, 1, 15), false, expense, cash, "7"))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PERIOD_SOFT_CLOSED");
    }

    @Test
    void worksheetShowsTheYearBeforeAndAfterAdjustmentsAndLateAuditAdjustmentsAreClosedAgainIntoTheNewYear() {
        var year = newYear();
        move(year, 1, AccountingPeriod.Status.OPEN);
        system("cashmanagement", "DEMO_COLLECTION", LocalDate.of(year, 1, 10), false, cash, income, "1000");
        // a module's routine transaction never goes to an adjustment period
        assertThatThrownBy(() -> system("cashmanagement", "DEMO_COLLECTION", LocalDate.of(year, 12, 31), true, cash, income, "1"))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "ADJUSTMENT_PERIOD_RESTRICTED");
        for (var p : periodsOf(year)) {
            if (p.kind().equals("REGULAR")) {
                var steps = p.status().equals("OPEN") ? List.of(AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED)
                        : List.of(AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED);
                steps.forEach(s -> Actors.as(chief, () -> periods.transition(p.id(), s, "year end")));
            }
        }
        move(year, 13, AccountingPeriod.Status.OPEN);
        manual(LocalDate.of(year, 12, 31), true, null, line(expense, "100", null), line(cash, null, "100")); // year-end adjustment

        // the next year opens while this one awaits its hard close (TOR 5.3)
        var next = newYear();
        move(next, 1, AccountingPeriod.Status.OPEN);
        system("cashmanagement", "DEMO_COLLECTION", LocalDate.of(next, 1, 5), false, cash, income, "3");

        var w = Actors.as(chief, () -> worksheet.worksheet(year, "OPERATING"));
        var inc = w.rows().stream().filter(r -> income.equals(r.accountCode())).findFirst().orElseThrow();
        var exp = w.rows().stream().filter(r -> expense.equals(r.accountCode())).findFirst().orElseThrow();
        assertThat(inc.unadjusted()).isEqualByComparingTo("-1000");
        assertThat(exp.unadjusted()).isEqualByComparingTo("0");
        assertThat(exp.adjustments().get(0)).isEqualByComparingTo("100");
        assertThat(exp.adjusted()).isEqualByComparingTo("100");
        assertThat(w.columns()).hasSize(3);

        var request = Actors.as(chief, () -> yearEnd.request(year, "FY closing"));
        new WorkflowFixtures(ctx).approve(YearEndService.WORKFLOW, request, controller);
        assertThat(yearView(year).stage()).isEqualTo("CLOSING_ENTRIES_POSTED");
        w = Actors.as(chief, () -> worksheet.worksheet(year, "OPERATING"));
        inc = w.rows().stream().filter(r -> income.equals(r.accountCode())).findFirst().orElseThrow();
        assertThat(inc.adjusted()).isEqualByComparingTo("-1000");
        assertThat(inc.closing()).isEqualByComparingTo("1000");
        assertThat(inc.postClosing()).isEqualByComparingTo("0");
        assertThat(w.closingEntriesPosted()).isTrue();
        // the year's statements leave its own closing entries out, so its income still shows after adjustments
        var ledgerIncome = Actors.as(chief, () -> reports.balances(year, 15, "OPERATING")).stream()
                .filter(b -> b.code().equals(income)).findFirst().orElseThrow();
        assertThat(ledgerIncome.ytdActivity()).isEqualByComparingTo("-1000");

        // a COA audit adjustment after the closing: posted to the open adjustment period and closed again
        manual(LocalDate.of(year, 12, 31), true, null, line(expense, "50", null), line(cash, null, "50"));
        var tb = Actors.as(chief, () -> reports.trialBalance(period(next, 1).id(), "OPERATING", unit));
        assertThat(tb.rows()).anySatisfy(r -> {
            assertThat(r.accountCode()).isEqualTo(EQUITY);
            assertThat(r.opening()).isEqualByComparingTo("-850");
        });
        assertThat(tb.rows()).anySatisfy(r -> {
            assertThat(r.accountCode()).isEqualTo(cash);
            assertThat(r.opening()).isEqualByComparingTo("850");
        });
        assertThat(tb.rows()).noneMatch(r -> r.accountCode() == null); // no unclosed results of the prior year
        assertThat(Actors.as(chief, () -> closing.history(year))).anyMatch(e -> e.event().equals("Closing entries posted"));
    }
}
