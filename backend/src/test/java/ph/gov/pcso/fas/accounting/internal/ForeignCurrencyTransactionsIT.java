package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.ForeignExchangeApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 70, foreign currency on transactions (TOR 1.14, 2.1.14; PAS 21) on SQL Server: the BSP reference-rate
 * upload approved by someone other than the uploader (duplicates and implausible jumps caught); translation at the
 * approved rate, an own rate only with a reason; period-end revaluation of a foreign-currency bank account, an open
 * foreign payable and an open foreign receivable; and settlement against the revalued carrying amount posting the
 * realized gain or loss through FX_REALIZED. The documents themselves (vouchers, checks, bills, payments) are in
 * PayablesAndChecksIT and BillingIT. FY 2174, the test's own currency and its own fund belong to this test.
 */
@Tag("TOR-1.14")
@Tag("TOR-2.1.14")
class ForeignCurrencyTransactionsIT extends SqlServerIntegrationTest {

    static final int YEAR = 2174;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ExchangeRateService rates;
    @Autowired
    FxRevaluationService revaluation;
    @Autowired
    ForeignExchangeApi fxApi;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long accountant, chief, controller;
    String cur, fund;
    UUID unit;

    @Test
    void ratesUploadedAreBookedRevaluedAndSettledWithTheRealizedDifference() {
        var ids = new IdentityFixtures(ctx);
        accountant = user(ids, "Accountant", "ACCOUNTANT");
        chief = user(ids, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(ids, "Controller", "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (ForeignCurrencyTransactionsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var n = System.nanoTime();
        var code = "R" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        while (jdbc.sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            n++;
            code = "R" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        }
        cur = code;
        var sfx = Long.toString(n % 1_000_000);
        // a fund of its own, so the revaluation sees only this test's balances
        fund = "FXT" + sfx;
        jdbc.sql("INSERT INTO org.fund (code, name) VALUES (:c, :n)").param("c", fund).param("n", "Test fund " + sfx).update();
        unit = new OrgFixtures(ctx).unit(chief, "FT" + sfx, AccountingFixtures.EPOCH);
        acct.currency(accountant, cur, "Test dollar", 2);
        var bank = acct.account(controller, "1FT" + sfx, "ASSET", null, true, false, null);
        var payable = acct.account(controller, "2FT" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var receivable = acct.account(controller, "1RT" + sfx, "ASSET", null, true, true, "CUSTOMER");
        var equity = acct.account(controller, "3FT" + sfx, "EQUITY", null, true, false, null);
        var unrealizedGain = acct.account(controller, "4UG" + sfx, "INCOME", null, true, false, null);
        var unrealizedLoss = acct.account(controller, "5UL" + sfx, "EXPENSE", null, true, false, null);
        var gain = acct.account(controller, "4RG" + sfx, "INCOME", null, true, false, null);
        var loss = acct.account(controller, "5RL" + sfx, "EXPENSE", null, true, false, null);
        var wf = new WorkflowFixtures(ctx);

        // --- the BSP reference-rate upload: effective only once someone other than the uploader approves it ---
        var csv = "rate_date,currency,rate,source\n2020-03-02," + cur.toLowerCase() + ",50.10,\n2020-03-03," + cur + ",50.20,BSP reference rate (test)\n";
        var job = upload("rates-" + sfx + ".csv", csv);
        assertThat(job.validRows()).isEqualTo(2);
        assertThat(job.invalidRows()).isZero();
        Actors.as(accountant, () -> ImportTestSupport.submit(ctx, job.id()));
        assertThat(rates.effective(cur, LocalDate.of(2020, 3, 3))).isEmpty();
        assertThatThrownBy(() -> wf.approve("IMPORT_EXCHANGE_RATES", job.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve("IMPORT_EXCHANGE_RATES", job.id(), chief);
        assertThat(rates.effective(cur, LocalDate.of(2020, 3, 10)).orElseThrow().rate()).isEqualByComparingTo("50.20");
        assertThat(rates.effective(cur, LocalDate.of(2020, 3, 2)).orElseThrow().rate()).isEqualByComparingTo("50.10");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM acct.exchange_rate WHERE currency_code = :c AND status = 'APPROVED' AND import_job_id IS NOT NULL")
                .param("c", cur).query(Integer.class).single()).isEqualTo(2);
        // the same file again: both rows are duplicates of approved rates; a future date, PHP and a 40% jump are refused
        assertThat(upload("again-" + sfx + ".csv", csv.replace(",50.10,", ",50.1,")).duplicateRows()).isEqualTo(2);
        var bad = upload("bad-" + sfx + ".csv", "rate_date,currency,rate\n2020-03-04," + cur + ",70.30\n2020-03-04,PHP,1\n"
                + LocalDate.now().plusDays(5) + "," + cur + ",50.25\n2020-03-05," + cur + ",50.30\n");
        assertThat(bad.invalidRows()).isEqualTo(3);
        assertThat(bad.validRows()).isEqualTo(1);
        assertThat(Actors.as(accountant, () -> ImportTestSupport.errors(ctx, bad.id()))).contains("differs by").contains("functional currency").contains("future");

        // --- translation: at the approved rate of the date; an own rate needs a reason ---
        assertThatThrownBy(() -> fxApi.translate(cur, BigDecimal.TEN, LocalDate.of(2019, 12, 31), null, null)).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "NO_EXCHANGE_RATE");
        assertThat(fxApi.translate(cur, new BigDecimal("100.00"), LocalDate.of(2020, 3, 9), null, null).php()).isEqualByComparingTo("5020.00");
        assertThatThrownBy(() -> fxApi.translate(cur, BigDecimal.TEN, LocalDate.of(2020, 3, 9), new BigDecimal("51"), " "))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "RATE_OVERRIDE_REASON");
        assertThatThrownBy(() -> fxApi.translate(cur, new BigDecimal("1.001"), LocalDate.of(2020, 3, 9), null, null)).isInstanceOf(Errors.RuleViolation.class);
        assertThat(fxApi.foreignCurrency("php")).isNull();
        assertThat(fxApi.foreignCurrency(cur.toLowerCase())).isEqualTo(cur);

        // --- March: a bank account in the currency, an open payable and an open receivable, all at 50.00 ---
        var mar1 = LocalDate.of(YEAR, 3, 1);
        acct.rate(accountant, chief, cur, mar1, "50.00", "Reference rate (test)");
        post("open" + sfx, mar1, List.of(
                line(bank, "50000.00", null, null, null, fc("1000.00", null, "50")),
                line(equity, null, "50000.00", null, null, null),
                line(equity, "20000.00", null, null, null, null),
                line(payable, null, "20000.00", "SUPPLIER", "S" + sfx, fc(null, "400.00", "50")),
                line(receivable, "10000.00", null, "CUSTOMER", "C" + sfx, fc("200.00", null, "50")),
                line(equity, null, "10000.00", null, null, null)));

        // month end at 52.00: the bank and the receivable gain, the payable loses
        var mar31 = LocalDate.of(YEAR, 3, 31);
        acct.rate(accountant, chief, cur, mar31, "52.00", "Closing rate (test)");
        var balances = Actors.as(accountant, () -> revaluation.balances(mar31, fund));
        assertThat(balances.missingRates()).isEmpty();
        assertThat(difference(balances, bank)).isEqualByComparingTo("2000.00");
        assertThat(difference(balances, payable)).isEqualByComparingTo("-800.00");
        assertThat(difference(balances, receivable)).isEqualByComparingTo("400.00");
        acct.rule(chief, controller, FxRevaluationService.EVENT, FxRevaluationService.GAIN, fund, cur, unrealizedGain);
        acct.rule(chief, controller, FxRevaluationService.EVENT, FxRevaluationService.LOSS, fund, cur, unrealizedLoss);
        var run = acct.revaluation(chief, controller, mar31, fund, "March revaluation (test)"); // posted on the controller's approval
        assertThat(run.status()).isEqualTo("POSTED");
        assertThat(run.lines()).isGreaterThanOrEqualTo(6); // three revalued balances, each with its gain or loss
        assertThat(net(bank)).isEqualByComparingTo("52000.00");
        assertThat(net(payable)).isEqualByComparingTo("-20800.00");
        assertThat(net(receivable)).isEqualByComparingTo("10400.00");
        assertThat(net(unrealizedGain).add(net(unrealizedLoss))).isEqualByComparingTo("-1600.00");

        // --- April 10 at 53.00: half the payable paid from the bank, against its revalued carrying amount ---
        acct.rule(chief, controller, ForeignExchangeApi.REALIZED_EVENT, ForeignExchangeApi.GAIN, fund, cur, gain);
        acct.rule(chief, controller, ForeignExchangeApi.REALIZED_EVENT, ForeignExchangeApi.LOSS, fund, cur, loss);
        var apr10 = LocalDate.of(YEAR, 4, 10);
        acct.rate(accountant, chief, cur, apr10, "53.00", "Reference rate (test)");
        assertThatThrownBy(() -> settle(payable, "SUPPLIER", "S" + sfx, "500.00", true, apr10, null, null)).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "FX_NOT_OUTSTANDING");
        var paid = settle(payable, "SUPPLIER", "S" + sfx, "200.00", true, apr10, null, null);
        assertThat(paid.carryingPhp()).isEqualByComparingTo("10400.00");
        assertThat(paid.settled().php()).isEqualByComparingTo("10600.00");
        assertThat(paid.realized()).isEqualByComparingTo("-200.00");
        var payLines = new ArrayList<>(paid.lines());
        payLines.add(line(bank, null, "10600.00", null, null, fc(null, "200.00", "53")));
        post("pay" + sfx, apr10, payLines);
        assertThat(net(loss)).isEqualByComparingTo("200.00");
        assertThat(net(payable)).isEqualByComparingTo("-10400.00");
        assertThat(fxApi.carrying(payable, fund, "SUPPLIER", "S" + sfx, cur).foreign()).isEqualByComparingTo("-200.00");
        assertThat(fxApi.foreignBalanceAsOf(bank, fund, cur, apr10)).isEqualByComparingTo("800.00");

        // --- the receivable collected in full at the bank's own rate of 54.00 (with its reason): a realized gain ---
        assertThatThrownBy(() -> settle(receivable, "CUSTOMER", "C" + sfx, "200.00", false, apr10, "54.00", null))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "RATE_OVERRIDE_REASON");
        var collected = settle(receivable, "CUSTOMER", "C" + sfx, "200.00", false, apr10, "54.00", "Bank's buying rate on the day (test)");
        assertThat(collected.carryingPhp()).isEqualByComparingTo("10400.00");
        assertThat(collected.realized()).isEqualByComparingTo("400.00");
        var colLines = new ArrayList<>(collected.lines());
        colLines.add(line(bank, "10800.00", null, null, null, fc("200.00", null, "54")));
        post("col" + sfx, apr10, colLines);
        assertThat(net(gain)).isEqualByComparingTo("-400.00");
        assertThat(net(receivable)).isEqualByComparingTo("0.00");
        assertThat(fxApi.carrying(receivable, fund, "CUSTOMER", "C" + sfx, cur).foreign()).isEqualByComparingTo("0");
        assertThat(fxApi.foreignBalanceAsOf(bank, fund, cur, apr10)).isEqualByComparingTo("1000.00");
        // the realized difference lines carry no foreign amount, so a later revaluation leaves them alone
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM acct.journal_line l JOIN acct.account a ON a.id = l.account_id
                WHERE a.code IN (:g, :l) AND l.fc_currency IS NOT NULL""").param("g", gain).param("l", loss).query(Integer.class).single()).isZero();
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private ImportTestSupport.Job upload(String name, String csv) {
        return Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "EXCHANGE_RATES", name, new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
    }

    private PostingApi.Foreign fc(String debit, String credit, String rate) {
        return new PostingApi.Foreign(cur, debit == null ? BigDecimal.ZERO : new BigDecimal(debit), credit == null ? BigDecimal.ZERO : new BigDecimal(credit),
                new BigDecimal(rate));
    }

    private PostingApi.Line line(String account, String debit, String credit, String subledgerType, String subledgerRef, PostingApi.Foreign foreign) {
        return new PostingApi.Line(account, fund, unit, debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit), "Test",
                subledgerType, subledgerRef, foreign);
    }

    private void post(String ref, LocalDate date, List<PostingApi.Line> lines) {
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FX_TEST", ref, "POSTED", null, date, date, false,
                "Foreign currency test " + ref, lines))));
    }

    private ForeignExchangeApi.Settlement settle(String account, String subledgerType, String ref, String amount, boolean liability, LocalDate date,
            String rate, String reason) {
        return Actors.as(chief, () -> tx.execute(s -> fxApi.settle(new ForeignExchangeApi.SettleRequest(account, fund, unit, subledgerType, ref, cur,
                new BigDecimal(amount), liability, date, rate == null ? null : new BigDecimal(rate), reason, "Settlement (test)"))));
    }

    private static BigDecimal difference(FxRevaluationService.Balances b, String account) {
        return b.rows().stream().filter(r -> r.accountCode().equals(account)).map(FxRevaluationService.Balance::difference).reduce(BigDecimal.ZERO,
                BigDecimal::add);
    }

    private BigDecimal net(String account) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id WHERE a.code = :a AND j.status IN ('POSTED', 'REVERSED')""")
                .param("a", account).query(BigDecimal.class).single();
    }
}
