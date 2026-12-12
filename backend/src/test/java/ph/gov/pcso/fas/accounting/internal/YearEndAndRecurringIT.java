package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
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
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Year-end closing into equity and recurring journal templates (TOR 5.3, MP-5.4-01, MP-5.5-04). Synthetic data. */
@Tag("MP-5.5-04")
@Tag("MP-5.4-01")
class YearEndAndRecurringIT extends SqlServerIntegrationTest {

    private static final AtomicInteger YEARS = new AtomicInteger(2181);
    private static final String EQUITY = "3-YEAREND-TEST";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    PeriodService periods;
    @Autowired
    YearEndService yearEnd;
    @Autowired
    RecurringJournalService recurring;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JournalReports books;

    long accountant, chief, controller;
    int year;
    UUID unit;
    String sfx, cash, income, expense;
    AccountingFixtures acct;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("Accountant");
        chief = fx.user("Chief Accountant");
        controller = fx.user("Controller");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        ensureEquityAccount(fx);
        year = YEARS.getAndIncrement();
        acct.year(chief, year);
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "YE" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1-YE" + sfx, "ASSET", null, true, false, null);
        income = acct.account(controller, "4-YE" + sfx, "INCOME", null, true, false, null);
        expense = acct.account(controller, "5-YE" + sfx, "EXPENSE", null, true, false, null);
    }

    private void ensureEquityAccount(IdentityFixtures fx) {
        synchronized (YearEndAndRecurringIT.class) {
            if (ctx.getBean(ConfigLookup.class).effective(YearEndService.EQUITY_KEY, AccountingFixtures.EPOCH).isPresent()) {
                return;
            }
            acct.account(controller, EQUITY, "EQUITY", null, true, false, null);
            var maker = fx.user("Config Maker");
            var checker = fx.user("Config Approver");
            fx.activeGrant(maker, "CONFIG_MAKER");
            fx.activeGrant(checker, "CONFIG_APPROVER");
            new ConfigTestSupport(ctx).approved(maker, checker, YearEndService.EQUITY_KEY, EQUITY, AccountingFixtures.EPOCH);
        }
    }

    private JournalService.LineInput line(String account, String debit, String credit) {
        return new JournalService.LineInput(account, "OPERATING", unit, null, debit == null ? null : new BigDecimal(debit),
                credit == null ? null : new BigDecimal(credit), null, null);
    }

    private void post(LocalDate date, JournalService.LineInput... lines) {
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, "YE test", null, List.of(lines))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), chief);
    }

    private List<PeriodService.PeriodView> yearPeriods() {
        return Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == year).findFirst().orElseThrow().periods();
    }

    private void hardCloseMonthsAndOpenAdjustment() {
        for (var p : yearPeriods()) {
            if (p.kind().equals("REGULAR")) {
                for (var s : p.status().equals("OPEN") ? List.of(AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED)
                        : List.of(AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED)) {
                    Actors.as(chief, () -> periods.transition(p.id(), s, "year-end test"));
                }
            }
        }
        var first = yearPeriods().stream().filter(p -> p.kind().equals("ADJUSTMENT")).findFirst().orElseThrow();
        Actors.as(chief, () -> periods.transition(first.id(), AccountingPeriod.Status.OPEN, "closing"));
    }

    private BigDecimal yearNet(String account) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b
                JOIN acct.account a ON a.id = b.account_id JOIN acct.accounting_period p ON p.id = b.period_id
                JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                WHERE a.code = :code AND y.year_no = :year AND b.org_unit_id = (SELECT id FROM org.org_unit WHERE public_id = :unit)
                """).param("code", account).param("year", year).param("unit", unit.toString()).query(BigDecimal.class).single();
    }

    @Test
    void yearEndClosesIncomeAndExpenseIntoEquityThenLocksTheYear() {
        Actors.as(chief, () -> periods.transition(yearPeriods().get(0).id(), AccountingPeriod.Status.OPEN, "test"));
        post(LocalDate.of(year, 1, 10), line(cash, "100", null), line(income, null, "100"));
        post(LocalDate.of(year, 1, 20), line(expense, "30", null), line(cash, null, "30"));

        assertThatThrownBy(() -> Actors.as(chief, () -> yearEnd.request(year, "too early")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PERIODS_OPEN");
        assertThatThrownBy(() -> Actors.as(chief, () -> books.postClosing(year, "OPERATING")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "YEAR_NOT_CLOSED");

        hardCloseMonthsAndOpenAdjustment();
        var request = Actors.as(chief, () -> yearEnd.request(year, "FY closing"));
        new WorkflowFixtures(ctx).approve(YearEndService.WORKFLOW, request, controller);

        assertThat(yearNet(income)).isEqualByComparingTo("0");
        assertThat(yearNet(expense)).isEqualByComparingTo("0");
        assertThat(yearNet(EQUITY)).isEqualByComparingTo("-70"); // net income credited to equity
        assertThat(yearNet(cash)).isEqualByComparingTo("70");
        assertThat(Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == year).findFirst().orElseThrow()
                .closedAt()).isNotNull();

        // post-closing trial balance (MP-5.6-02): this year's income and expense are gone; cash and equity remain
        var pctb = Actors.as(chief, () -> books.postClosing(year, "OPERATING"));
        assertThat(pctb.rows()).anySatisfy(r -> {
            assertThat(r.accountCode()).isEqualTo(cash);
            assertThat(r.debit()).isEqualByComparingTo("70");
        });
        assertThat(pctb.rows()).noneSatisfy(r -> assertThat(r.accountCode()).isIn(income, expense));
        assertThat(pctb.balanced()).isTrue();

        // TOR 5.1, 5.3: until the hard close a late (e.g. COA audit) adjustment still posts to the open adjustment period,
        // and a supplementary closing entry closes its income again, so the carried-forward equity stays right
        var late = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(LocalDate.of(year, 12, 31),
                LocalDate.of(year, 12, 31), true, "late adjustment", null, List.of(line(cash, "5", null), line(income, null, "5")))));
        Actors.as(accountant, () -> journals.submit(late.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, late.id(), chief);
        assertThat(yearNet(income)).isEqualByComparingTo("0");
        assertThat(yearNet(EQUITY)).isEqualByComparingTo("-75");
        assertThat(yearNet(cash)).isEqualByComparingTo("75");
        var view = Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == year).findFirst().orElseThrow();
        assertThat(view.stage()).isEqualTo("CLOSING_ENTRIES_POSTED");

        // once every adjustment period is hard-closed nothing more posts to the year
        for (var p : yearPeriods()) {
            if (p.kind().equals("ADJUSTMENT")) {
                for (var s : switch (p.status()) {
                    case "FUTURE" -> List.of(AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED);
                    case "OPEN" -> List.of(AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED);
                    default -> List.<AccountingPeriod.Status>of();
                }) {
                    Actors.as(chief, () -> periods.transition(p.id(), s, "hard close of the year"));
                }
            }
        }
        assertThat(Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == year).findFirst().orElseThrow().stage())
                .isEqualTo("HARD_CLOSED");
        assertThatThrownBy(() -> {
            var later = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(LocalDate.of(year, 12, 31),
                    LocalDate.of(year, 12, 31), true, "too late", null, List.of(line(cash, "1", null), line(income, null, "1")))));
            Actors.as(accountant, () -> journals.submit(later.id()));
            new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, later.id(), chief);
        }).isInstanceOf(ph.gov.pcso.fas.shared.error.DomainException.class);
    }

    @Test
    void recurringTemplateCreatesOneDraftPerRunForItsOwner() {
        var t = Actors.as(accountant, () -> recurring.create(new RecurringJournalService.TemplateInput("Monthly rent " + sfx,
                "Rent accrual " + sfx, "MONTHLY", LocalDate.of(year, 3, 5), LocalDate.of(year, 4, 30),
                List.of(line(expense, "50", null), line(cash, null, "50")))));
        assertThat(t.nextRunDate()).isEqualTo(LocalDate.of(year, 3, 5));

        assertThat(recurring.run(LocalDate.of(year, 3, 4))).isZero();
        assertThat(recurring.run(LocalDate.of(year, 3, 5))).isGreaterThanOrEqualTo(1);
        assertThat(recurring.run(LocalDate.of(year, 3, 6))).isZero(); // not again until April
        assertThat(recurring.run(LocalDate.of(year, 4, 10))).isGreaterThanOrEqualTo(1);

        var drafts = Actors.as(accountant, () -> journals.search(new JournalService.SearchFilter("DRAFT", null, null,
                LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), "Rent accrual " + sfx, null)));
        assertThat(drafts).hasSize(2);
        assertThat(Actors.as(accountant, () -> journals.get(drafts.get(0).id())).preparedByMe()).isTrue();
        var after = Actors.as(accountant, () -> recurring.list()).stream().filter(x -> x.id().equals(t.id())).findFirst().orElseThrow();
        assertThat(after.active()).isFalse(); // next run (5 May) is after the end date
    }

    @Test
    void recurringTemplateLinesAreValidatedUpFront() {
        assertThatThrownBy(() -> Actors.as(accountant, () -> recurring.create(new RecurringJournalService.TemplateInput("Bad",
                "Bad", "MONTHLY", LocalDate.of(year, 3, 5), null, List.of(line("NO-SUCH-" + sfx, "1", null), line(cash, null, "1"))))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> recurring.create(new RecurringJournalService.TemplateInput("Bad day",
                "Bad", "MONTHLY", LocalDate.of(year, 3, 31), null, List.of(line(expense, "1", null), line(cash, null, "1"))))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "INVALID_DATE");
    }
}
