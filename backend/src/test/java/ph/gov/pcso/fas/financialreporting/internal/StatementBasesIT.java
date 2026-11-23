package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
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
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Statements beyond balances and activity (MP-5.6-06, 5.6-09, 5.6-15): the statement of cash flows by counterpart
 * account (direct method) with opening and closing cash, a changes-in-equity layout mixing opening balance, the year's
 * result and closing balance, and comparison with an earlier year. Layouts, accounts and figures are synthetic, not
 * COA-prescribed formats. Two years far in the future keep the figures apart from other tests.
 */
@Tag("MP-5.6-06")
@Tag("MP-5.6-09")
@Tag("MP-5.6-15")
class StatementBasesIT extends SqlServerIntegrationTest {

    static final int YEAR = 2199;
    static final String CASH = "1CF-FRIT";       // summary account named in fr.cash-accounts
    static final String BANK = "1CF-FRIT-1";
    static final String PETTY = "1CF-FRIT-2";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    StatementService statements;
    @Autowired
    CashAccountsValidator validator;
    @Autowired
    PostingApi posting;
    @Autowired
    ConfigLookup config;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief, controller;
    String sfx, fund, receivable, revenue, expense, equity;
    UUID unit;
    AccountingFixtures acct;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        acct = new AccountingFixtures(ctx);
        synchronized (StatementBasesIT.class) {
            for (var y : List.of(YEAR - 1, YEAR)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
            if (config.effective(StatementService.CASH_ACCOUNTS_KEY, AccountingFixtures.EPOCH).isEmpty()) {
                acct.account(controller, CASH, "ASSET", null, false, false, null);
                acct.account(controller, BANK, "ASSET", CASH, true, false, null);
                acct.account(controller, PETTY, "ASSET", CASH, true, false, null);
                var maker = fx.user("Config Maker");
                fx.activeGrant(maker, "CONFIG_MAKER");
                var checker = fx.user("Config Approver");
                fx.activeGrant(checker, "CONFIG_APPROVER");
                new ConfigTestSupport(ctx).approved(maker, checker, StatementService.CASH_ACCOUNTS_KEY, "[\"" + CASH + "\"]", AccountingFixtures.EPOCH);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        fund = "OPERATING";
        unit = new OrgFixtures(ctx).unit(chief, "SB" + sfx, AccountingFixtures.EPOCH);
        receivable = acct.account(controller, "1SR" + sfx, "ASSET", null, true, false, null);
        revenue = acct.account(controller, "4SB" + sfx, "INCOME", null, true, false, null);
        expense = acct.account(controller, "5SB" + sfx, "EXPENSE", null, true, false, null);
        equity = acct.account(controller, "3SB" + sfx, "EQUITY", null, true, false, null);
    }

    private PostingApi.Line line(String account, String debit, String credit) {
        return new PostingApi.Line(account, fund, unit, debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit),
                null, null, null);
    }

    private void post(String what, LocalDate date, PostingApi.Line... lines) {
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("statement-it", "TEST", what + "-" + sfx, "ISSUED", null, date,
                date, false, what, List.of(lines)))));
    }

    private String approved(String name, String basis, List<Line> lines) {
        var code = "SB" + sfx + name.substring(0, 2).toUpperCase();
        var v = Actors.as(chief, () -> statements.propose(new StatementService.LayoutInput(code, name + " (synthetic)", basis, AccountingFixtures.EPOCH,
                lines, "test layout")));
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), controller);
        return code;
    }

    private static BigDecimal amount(StatementService.Report r, int lineNo) {
        return r.lines().stream().filter(l -> l.lineNo() == lineNo).findFirst().orElseThrow().amount();
    }

    /** The only postings to the shared cash accounts, in years no other test uses. */
    private void postYears() {
        post("contribution", LocalDate.of(YEAR - 1, 3, 1), line(BANK, "1000", null), line(equity, null, "1000"));
        post("old sale", LocalDate.of(YEAR - 1, 6, 1), line(BANK, "300", null), line(revenue, null, "300"));
        post("sale", LocalDate.of(YEAR, 2, 3), line(BANK, "500", null), line(revenue, null, "500"));
        post("credit sale", LocalDate.of(YEAR, 2, 5), line(receivable, "150", null), line(revenue, null, "150"));
        post("collection", LocalDate.of(YEAR, 2, 20), line(BANK, "100", null), line(receivable, null, "100"));
        post("supplies", LocalDate.of(YEAR, 3, 4), line(expense, "200", null), line(BANK, null, "200"));
        post("petty cash fund", LocalDate.of(YEAR, 3, 5), line(PETTY, "50", null), line(BANK, null, "50")); // between cash accounts
    }

    @Test
    void theCashFlowStatementAttributesCashToCounterpartsAndReconcilesToTheCashBalance() {
        postYears();
        var code = approved("Cash flows", "CASH_FLOW", List.of(
                new Line(10, "Operating activities", Kind.HEADER, null, null, false),
                new Line(20, "Collections from customers", Kind.ACCOUNTS, List.of(revenue, receivable), null, false),
                new Line(30, "Payments for supplies", Kind.ACCOUNTS, List.of(expense), null, false),
                new Line(40, "Net cash from operating activities", Kind.TOTAL, null, List.of(20, 30), false),
                new Line(50, "Contributions", Kind.ACCOUNTS, List.of(equity), null, false),
                new Line(60, "Net increase in cash", Kind.TOTAL, null, List.of(40, 50), false),
                new Line(70, "Cash at the beginning of the year", Kind.ACCOUNTS, List.of(CASH), null, false, Basis.OPENING),
                new Line(80, "Cash at the end of the period", Kind.TOTAL, null, List.of(60, 70), false),
                new Line(90, "Cash per books", Kind.ACCOUNTS, List.of(CASH), null, false, Basis.CLOSING)));

        // the year: collections 500 + 100 = 600 (the credit sale moved no cash), payments -200
        var r = Actors.as(chief, () -> statements.run(code, YEAR, 12, fund, 1));
        assertThat(amount(r, 20)).isEqualByComparingTo("600");
        assertThat(amount(r, 30)).isEqualByComparingTo("-200");
        assertThat(amount(r, 60)).isEqualByComparingTo("400");
        assertThat(amount(r, 70)).isEqualByComparingTo("1300"); // 1,000 contributed and 300 collected the year before
        assertThat(amount(r, 80)).isEqualByComparingTo("1700");
        assertThat(amount(r, 90)).isEqualByComparingTo("1700"); // reconciles with the books; the petty cash fund moved within cash
        assertThat(r.unmappedAccounts()).isEmpty();

        // the earlier year, on the same layout: 300 collected and 1,000 contributed
        assertThat(r.comparatives()).singleElement().satisfies(c -> {
            assertThat(c.yearNo()).isEqualTo(YEAR - 1);
            assertThat(c.amounts().get(1)).isEqualByComparingTo("300");
            assertThat(c.amounts().get(4)).isEqualByComparingTo("1000");
            assertThat(c.amounts().get(8)).isEqualByComparingTo("1300");
        });
        assertThatThrownBy(() -> Actors.as(chief, () -> statements.run(code, YEAR, 12, fund, 5))).isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void changesInEquityMixOpeningBalanceTheYearsResultAndClosingBalance() {
        // no cash here: the cash accounts and these years belong to the cash flow test alone
        post("contribution in kind", LocalDate.of(YEAR - 1, 3, 1), line(receivable, "1000", null), line(equity, null, "1000"));
        post("sale on credit", LocalDate.of(YEAR, 2, 3), line(receivable, "650", null), line(revenue, null, "650"));
        post("supplies on credit", LocalDate.of(YEAR, 3, 4), line(expense, "200", null), line(receivable, null, "200"));
        var code = approved("Equity changes", "ACTIVITY", List.of(
                new Line(10, "Equity at the beginning of the year", Kind.ACCOUNTS, List.of(equity), null, true, Basis.OPENING),
                new Line(20, "Contributions in the year", Kind.ACCOUNTS, List.of(equity), null, true),
                new Line(30, "Surplus for the period", Kind.ACCOUNTS, List.of(revenue, expense), null, true),
                new Line(40, "Equity at the end of the period", Kind.TOTAL, null, List.of(10, 20, 30), false)));
        var r = Actors.as(chief, () -> statements.run(code, YEAR, 12, fund, 0));
        assertThat(amount(r, 10)).isEqualByComparingTo("1000");
        assertThat(amount(r, 20)).isEqualByComparingTo("0");
        // the year's activity only: revenue 650 less expense 200
        assertThat(amount(r, 30)).isEqualByComparingTo("450");
        assertThat(amount(r, 40)).isEqualByComparingTo("1450");
        assertThat(r.comparatives()).isEmpty();
    }

    @Test
    void theCashAccountsSettingIsChecked() {
        assertThat(validator.validate(StatementService.CASH_ACCOUNTS_KEY, "[\"" + CASH + "\"]")).isEmpty();
        assertThat(validator.validate(StatementService.CASH_ACCOUNTS_KEY, "[\"NO-SUCH-" + sfx + "\"]")).singleElement().asString().contains("does not exist");
        assertThat(validator.validate(StatementService.CASH_ACCOUNTS_KEY, "[]")).hasSize(1);
        assertThat(validator.validate(StatementService.CASH_ACCOUNTS_KEY, "[\"" + CASH + "\",\"" + CASH.toLowerCase() + "\"]")).hasSize(1);
        assertThat(validator.validate(StatementService.CASH_ACCOUNTS_KEY, "cash")).hasSize(1);
    }
}
