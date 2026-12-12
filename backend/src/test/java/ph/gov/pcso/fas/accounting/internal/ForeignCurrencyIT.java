package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Foreign currency (TOR 1.14, 2.1.14, 10.1.13) on SQL Server: rates are approved by someone other than the one who
 * entered them and corrections supersede; a journal line in a foreign currency is booked at the approved rate; and
 * period-end revaluation posts the unrealized gain, then the loss, through the posting rules. FY 2187 and the test's
 * own currency belong to this test.
 */
@Tag("TOR-2.1.14")
@Tag("TOR-10.1.13")
class ForeignCurrencyIT extends SqlServerIntegrationTest {

    static final int YEAR = 2187;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ExchangeRateService rates;
    @Autowired
    FxRevaluationService revaluation;
    @Autowired
    JournalService journals;
    @Autowired
    JdbcClient jdbc;

    @Test
    void ratesAreApprovedJournalsUseThemAndRevaluationPostsGainsAndLosses() {
        var fx = new IdentityFixtures(ctx);
        var accountant = fx.user("Accountant");
        fx.activeGrant(accountant, "ACCOUNTANT");
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var clerk = fx.user("AP Clerk");
        fx.activeGrant(clerk, "AP_CLERK");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (ForeignCurrencyIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var n = System.nanoTime();
        var code = "Q" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        while (jdbc.sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            n++;
            code = "Q" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        }
        var cur = code;
        var sfx = Long.toString(n % 1_000_000);
        var unit = new OrgFixtures(ctx).unit(chief, "FX" + sfx, AccountingFixtures.EPOCH);
        var bank = acct.account(controller, "1FX" + sfx, "ASSET", null, true, false, null);
        var revenue = acct.account(controller, "4FX" + sfx, "INCOME", null, true, false, null);
        var gain = acct.account(controller, "4FG" + sfx, "INCOME", null, true, false, null);
        var loss = acct.account(controller, "5FL" + sfx, "EXPENSE", null, true, false, null);

        // currencies: maintained by the accountant, not by an AP clerk, and added only once someone else approves (TOR 2.1.14)
        var added = Actors.as(accountant, () -> rates.addCurrency(new ExchangeRateService.CurrencyInput(cur.toLowerCase(), "Test dollar", 2)));
        assertThat(added.currency()).isEqualTo(cur);
        assertThat(added.status()).isEqualTo("PENDING");
        assertThat(rates.currency(cur)).isEmpty();
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.addCurrency(new ExchangeRateService.CurrencyInput(cur, "Again", 2))))
                .isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ExchangeRateService.CURRENCY_WORKFLOW, added.id(), accountant))
                .isInstanceOf(DomainException.class);
        new WorkflowFixtures(ctx).approve(ExchangeRateService.CURRENCY_WORKFLOW, added.id(), chief);
        assertThat(rates.currency(cur)).hasValueSatisfying(c -> assertThat(c.active()).isTrue());
        assertThat(Actors.as(accountant, () -> rates.change(added.id())).status()).isEqualTo("APPLIED");
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.addCurrency(new ExchangeRateService.CurrencyInput(cur, "Again", 2))))
                .isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> rates.addCurrency(new ExchangeRateService.CurrencyInput("QQZ", "x", 2))))
                .isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput("PHP", LocalDate.of(YEAR, 3, 1),
                BigDecimal.ONE, "x")))).isInstanceOf(Errors.RuleViolation.class);

        // a rate counts only once someone else approves it; the one who entered it cannot
        var mar1 = LocalDate.of(YEAR, 3, 1);
        var first = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, mar1, new BigDecimal("56.00"), "Reference rate")));
        assertThat(first.status()).isEqualTo("PENDING");
        assertThat(rates.effective(cur, mar1)).isEmpty();
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, mar1, new BigDecimal("56.05"), "x"))))
                .isInstanceOf(Errors.Conflict.class);
        var wf = new WorkflowFixtures(ctx);
        assertThatThrownBy(() -> wf.approve(ExchangeRateService.WORKFLOW, first.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(ExchangeRateService.WORKFLOW, first.id(), chief);
        assertThat(Actors.as(chief, () -> rates.rate(first.id())).status()).isEqualTo("APPROVED");

        // a correction for the same date supersedes it once approved
        var corrected = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, mar1, new BigDecimal("56.10"), "Corrected reference rate")));
        assertThat(corrected.correction()).isTrue();
        assertThat(rates.effective(cur, LocalDate.of(YEAR, 3, 10)).orElseThrow().rate()).isEqualByComparingTo("56.00");
        wf.approve(ExchangeRateService.WORKFLOW, corrected.id(), chief);
        assertThat(Actors.as(chief, () -> rates.rate(first.id())).status()).isEqualTo("SUPERSEDED");
        assertThat(rates.effective(cur, LocalDate.of(YEAR, 3, 10)).orElseThrow().rate()).isEqualByComparingTo("56.10");
        var rejected = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, LocalDate.of(YEAR, 3, 5), new BigDecimal("99"), "Typo")));
        wf.reject(ExchangeRateService.WORKFLOW, rejected.id(), chief, "Wrong rate");
        assertThat(Actors.as(chief, () -> rates.rate(rejected.id())).status()).isEqualTo("REJECTED");
        assertThat(rates.effective(cur, LocalDate.of(YEAR, 3, 10)).orElseThrow().rateDate()).isEqualTo(mar1);
        assertThat(Actors.as(accountant, () -> rates.rates(cur, null, null))).extracting(ExchangeRateService.RateView::status)
                .containsExactlyInAnyOrder("SUPERSEDED", "APPROVED", "REJECTED");
        assertThat(Actors.as(accountant, () -> rates.rates(null, LocalDate.of(YEAR, 3, 2), LocalDate.of(YEAR, 3, 31)))).filteredOn(r -> r.currency().equals(cur))
                .singleElement().satisfies(r -> assertThat(r.status()).isEqualTo("REJECTED"));
        assertThat(Actors.as(accountant, () -> rates.currencies())).anySatisfy(c -> assertThat(c.code()).isEqualTo("PHP"));

        // a journal line in the currency is booked at the approved rate of its posting date
        var mar10 = LocalDate.of(YEAR, 3, 10);
        var draft = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(mar10, mar10, false, "Receipt in " + cur, null, List.of(
                new JournalService.LineInput(bank, "OPERATING", unit, null, null, null, null, null, cur, new BigDecimal("1000.00"), null),
                new JournalService.LineInput(revenue, "OPERATING", unit, null, null, new BigDecimal("56100.00"), null, null)))));
        assertThat(draft.lines().get(0).debit()).isEqualByComparingTo("56100.00");
        assertThat(draft.lines().get(0).currency()).isEqualTo(cur);
        assertThat(draft.lines().get(0).foreignDebit()).isEqualByComparingTo("1000.00");
        assertThat(draft.lines().get(0).rate()).isEqualByComparingTo("56.10");
        Actors.as(accountant, () -> journals.submit(draft.id()));
        wf.approve(JournalService.WORKFLOW, draft.id(), chief);
        assertThat(Actors.as(chief, () -> journals.get(draft.id())).status()).isEqualTo("POSTED");
        // no rate before March 1; both foreign sides or more decimals than the currency has are refused
        var feb = LocalDate.of(YEAR, 2, 20);
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(feb, feb, false, "Too early", null, List.of(
                new JournalService.LineInput(bank, "OPERATING", unit, null, null, null, null, null, cur, BigDecimal.TEN, null),
                new JournalService.LineInput(revenue, "OPERATING", unit, null, null, new BigDecimal("561.00"), null, null))))))
                .isInstanceOf(Errors.RuleViolation.class).satisfies(e -> assertThat(((DomainException) e).violations())
                        .anySatisfy(v -> assertThat(v.code()).isEqualTo("NO_EXCHANGE_RATE")));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(mar10, mar10, false, "Bad", null, List.of(
                new JournalService.LineInput(bank, "OPERATING", unit, null, null, null, null, null, cur, new BigDecimal("1.005"), null),
                new JournalService.LineInput(revenue, "OPERATING", unit, null, null, new BigDecimal("56.38"), null, null))))))
                .isInstanceOf(Errors.RuleViolation.class);

        // month end: 57.00, a gain of 900 — but only once the posting rules name the accounts
        var mar31 = LocalDate.of(YEAR, 3, 31);
        var r31 = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, mar31, new BigDecimal("57.00"), "Closing rate")));
        wf.approve(ExchangeRateService.WORKFLOW, r31.id(), chief);
        var before = Actors.as(accountant, () -> revaluation.balances(mar31, "OPERATING"));
        assertThat(before.missingRates()).doesNotContain(cur);
        assertThat(before.rows()).filteredOn(b -> b.accountCode().equals(bank)).singleElement().satisfies(b -> {
            assertThat(b.foreignBalance()).isEqualByComparingTo("1000.00");
            assertThat(b.carryingPhp()).isEqualByComparingTo("56100.00");
            assertThat(b.closingRate()).isEqualByComparingTo("57.00");
            assertThat(b.revaluedPhp()).isEqualByComparingTo("57000.00");
            assertThat(b.difference()).isEqualByComparingTo("900.00");
        });
        assertThatThrownBy(() -> Actors.as(chief, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(mar31, "OPERATING", null))))
                .isInstanceOf(Errors.RuleViolation.class);
        acct.rule(chief, controller, FxRevaluationService.EVENT, FxRevaluationService.GAIN, "OPERATING", cur, gain);
        acct.rule(chief, controller, FxRevaluationService.EVENT, FxRevaluationService.LOSS, "OPERATING", cur, loss);
        assertThatThrownBy(() -> Actors.as(accountant, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(mar31, "OPERATING", null))))
                .isInstanceOf(Errors.Forbidden.class);
        // prepared, it waits for someone else's approval and posts nothing until then (TOR 2.1.14, 2.1.16)
        var prepared = Actors.as(chief, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(mar31, "OPERATING", null)));
        assertThat(prepared.status()).isEqualTo("PENDING");
        assertThat(net(bank)).isEqualByComparingTo("56100.00");
        assertThatThrownBy(() -> wf.approve(FxRevaluationService.WORKFLOW, prepared.id(), chief)).isInstanceOf(DomainException.class);
        wf.approve(FxRevaluationService.WORKFLOW, prepared.id(), controller);
        var march = Actors.as(chief, () -> revaluation.run(prepared.id()));
        assertThat(march.status()).isEqualTo("POSTED");
        assertThat(net(bank)).isEqualByComparingTo("57000.00");
        assertThat(net(gain)).isEqualByComparingTo("-900.00");
        assertThat(Actors.as(accountant, () -> revaluation.balances(mar31, "OPERATING")).rows()).filteredOn(b -> b.accountCode().equals(bank))
                .singleElement().satisfies(b -> assertThat(b.difference()).isEqualByComparingTo("0.00"));
        assertThatThrownBy(() -> Actors.as(chief, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(mar31, "OPERATING", null))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("already");
        assertThat(Actors.as(accountant, () -> revaluation.runs())).anySatisfy(x -> assertThat(x.journalNo()).isEqualTo(march.journalNo()));

        // April: 55.50 turns it into a loss of 1,500 against the revalued 57,000
        var apr30 = LocalDate.of(YEAR, 4, 30);
        var r30 = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, apr30, new BigDecimal("55.50"), "Closing rate")));
        wf.approve(ExchangeRateService.WORKFLOW, r30.id(), chief);
        var april = acct.revaluation(chief, controller, apr30, "OPERATING", "April revaluation");
        assertThat(april.netLoss()).isGreaterThanOrEqualTo(new BigDecimal("1500.00"));
        assertThat(net(bank)).isEqualByComparingTo("55500.00");
        assertThat(net(loss)).isEqualByComparingTo("1500.00");
        var posted = jdbc.sql("""
                SELECT l.fc_currency, l.fc_debit, l.fc_credit, l.fx_rate FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id WHERE j.public_id = :j AND a.code = :a""").param("j", april.journalId()).param("a", bank)
                .query((rs, i) -> rs.getString(1).trim() + "|" + rs.getBigDecimal(2).signum() + "|" + rs.getBigDecimal(3).signum() + "|"
                        + rs.getBigDecimal(4).stripTrailingZeros().toPlainString()).single();
        assertThat(posted).isEqualTo(cur + "|0|0|55.5");

        // reversing the receipt reverses its foreign amount too: the foreign balance is nil and only the PHP revaluations remain
        var reversal = Actors.as(accountant, () -> journals.requestReversal(draft.id(), LocalDate.of(YEAR, 5, 2), "Entered in error"));
        wf.approve(JournalService.REVERSAL_WORKFLOW, reversal.id(), chief);
        var may = Actors.as(accountant, () -> revaluation.balances(LocalDate.of(YEAR, 5, 31), "OPERATING"));
        assertThat(may.rows()).filteredOn(b -> b.accountCode().equals(bank)).singleElement().satisfies(b -> {
            assertThat(b.foreignBalance()).isEqualByComparingTo("0");
            assertThat(b.carryingPhp()).isEqualByComparingTo("-600.00");
            assertThat(b.difference()).isEqualByComparingTo("600.00");
        });
        // AP clerks see rates and balances since increment 70 (the peso equivalent on their vouchers); a budget officer does not
        var budget = fx.user("Budget Officer");
        fx.activeGrant(budget, "BUDGET_OFFICER");
        assertThatThrownBy(() -> Actors.as(budget, () -> revaluation.balances(mar31, null))).isInstanceOf(Errors.Forbidden.class);
    }

    private BigDecimal net(String account) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id WHERE a.code = :a AND j.status IN ('POSTED', 'REVERSED')""")
                .param("a", account).query(BigDecimal.class).single();
    }
}
