package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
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
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 79, foreign-exchange controls (TOR 2.1.14, 2.1.16; PAS 21) on SQL Server: currencies added, deactivated and
 * activated only on someone else's approval; the approved settings (rate sources, rate type per use, tolerance against
 * the previous approved rate, revaluation auto-reversal) applied to entered and uploaded rates; and the revaluation
 * previewed, prepared, approved by someone other than its preparer, posted only then and reversed on the first day of
 * the next period. The settings are in force in FY 2168 only (permissive again from 2169); the year, the currency and
 * the fund belong to this test. Data is synthetic.
 */
@Tag("TOR-2.1.14")
@Tag("TOR-2.1.16")
class FxControlsIT extends SqlServerIntegrationTest {

    static final int YEAR = 2168;
    static final String SOURCE = "BSP reference rate (test)";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ExchangeRateService rates;
    @Autowired
    FxRevaluationService revaluation;
    @Autowired
    AutoReversalJob autoReversal;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long accountant, chief, controller;
    String cur, fund, sfx;
    UUID unit;
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() {
        var ids = new IdentityFixtures(ctx);
        accountant = user(ids, "Accountant", "ACCOUNTANT");
        chief = user(ids, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(ids, "Controller", "CONTROLLER");
        wf = new WorkflowFixtures(ctx);
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (FxControlsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
            if (ctx.getBean(ConfigLookup.class).effective(FxSettings.TOLERANCE, LocalDate.of(YEAR, 6, 1)).isEmpty()) {
                var maker = user(ids, "Config Maker", "CONFIG_MAKER");
                var checker = user(ids, "Config Approver", "CONFIG_APPROVER");
                var cfg = new ConfigTestSupport(ctx);
                var from = LocalDate.of(YEAR, 1, 1);
                var until = LocalDate.of(YEAR + 1, 1, 1);
                cfg.approved(maker, checker, FxSettings.SOURCES, "[\"" + SOURCE + "\"]", from);
                cfg.approved(maker, checker, FxSettings.TYPES, "{\"TRANSACTIONS\":\"TRANSACTION\",\"REVALUATION\":\"CLOSING\"}", from);
                cfg.approved(maker, checker, FxSettings.TOLERANCE, "{\"warnPercent\":2,\"refusePercent\":10}", from);
                cfg.approved(maker, checker, FxSettings.AUTO_REVERSE, "true", from);
                cfg.approved(maker, checker, FxSettings.SOURCES, "[]", until);
                cfg.approved(maker, checker, FxSettings.TYPES, "{}", until);
                cfg.approved(maker, checker, FxSettings.TOLERANCE, "{}", until);
                cfg.approved(maker, checker, FxSettings.AUTO_REVERSE, "false", until);
            }
        }
        var n = System.nanoTime();
        var code = "X" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        while (jdbc.sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            n++;
            code = "X" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        }
        cur = code;
        sfx = Long.toString(n % 1_000_000);
        fund = "FXC" + sfx;
        jdbc.sql("INSERT INTO org.fund (code, name) VALUES (:c, :n)").param("c", fund).param("n", "Test fund " + sfx).update();
        unit = new OrgFixtures(ctx).unit(chief, "FC" + sfx, AccountingFixtures.EPOCH);
    }

    private static long user(IdentityFixtures ids, String name, String role) {
        var id = ids.user(name);
        ids.activeGrant(id, role);
        return id;
    }

    @Test
    void currenciesChangeOnlyOnSomeoneElsesApproval() {
        var added = Actors.as(accountant, () -> rates.addCurrency(new ExchangeRateService.CurrencyInput(cur, "Test dollar", 2, "New partner abroad (test)")));
        assertThat(added.status()).isEqualTo("PENDING");
        assertThat(added.reason()).isEqualTo("New partner abroad (test)");
        assertThat(Actors.as(accountant, () -> rates.currencies())).filteredOn(c -> c.code().equals(cur)).isEmpty();
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, LocalDate.of(YEAR, 1, 5),
                new BigDecimal("50"), SOURCE)))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> wf.approve(ExchangeRateService.CURRENCY_WORKFLOW, added.id(), accountant)).isInstanceOf(DomainException.class);
        wf.approve(ExchangeRateService.CURRENCY_WORKFLOW, added.id(), chief);
        assertThat(rates.currency(cur)).hasValueSatisfying(c -> assertThat(c.active()).isTrue());

        // deactivation: requested, still active while it waits, inactive once approved; a second request waits for the first
        var off = Actors.as(accountant, () -> rates.setActive(cur, false, "No longer used (test)"));
        assertThat(Actors.as(accountant, () -> rates.currencies())).filteredOn(c -> c.code().equals(cur)).singleElement()
                .satisfies(c -> {
                    assertThat(c.active()).isTrue();
                    assertThat(c.pendingChange()).isEqualTo("DEACTIVATE");
                });
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.setActive(cur, false, "again"))).isInstanceOf(Errors.Conflict.class);
        wf.approve(ExchangeRateService.CURRENCY_WORKFLOW, off.id(), chief);
        assertThat(rates.currency(cur)).hasValueSatisfying(c -> assertThat(c.active()).isFalse());
        // a rejected activation leaves it inactive; an approved one activates it
        var on = Actors.as(accountant, () -> rates.setActive(cur, true, "Needed again (test)"));
        wf.reject(ExchangeRateService.CURRENCY_WORKFLOW, on.id(), chief, "Not yet");
        assertThat(rates.currency(cur)).hasValueSatisfying(c -> assertThat(c.active()).isFalse());
        var on2 = Actors.as(accountant, () -> rates.setActive(cur, true, "Needed again (test)"));
        wf.approve(ExchangeRateService.CURRENCY_WORKFLOW, on2.id(), chief);
        assertThat(rates.currency(cur)).hasValueSatisfying(c -> assertThat(c.active()).isTrue());
        assertThat(Actors.as(accountant, () -> rates.currencyChanges())).filteredOn(c -> c.currency().equals(cur))
                .extracting(ExchangeRateService.CurrencyChange::changeType, ExchangeRateService.CurrencyChange::status)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("ADD", "APPLIED"), org.assertj.core.groups.Tuple.tuple("DEACTIVATE", "APPLIED"),
                        org.assertj.core.groups.Tuple.tuple("ACTIVATE", "REJECTED"), org.assertj.core.groups.Tuple.tuple("ACTIVATE", "APPLIED"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action IN ('CURRENCY_ADDED', 'CURRENCY_DEACTIVATED', 'CURRENCY_ACTIVATED') AND object_id = :c")
                .param("c", cur).query(Integer.class).single()).isEqualTo(3);
    }

    @Test
    void ratesComeFromAnApprovedSourceWithinTheToleranceAndAreTypedByUse() {
        new AccountingFixtures(ctx).currency(accountant, chief, cur, "Test dollar", 2);
        var jan31 = LocalDate.of(YEAR, 1, 31);
        // the source must be an approved one (any case); outside the year of the settings any source is taken
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, jan31, new BigDecimal("50.00"),
                "A newspaper", "CLOSING")))).isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "RATE_SOURCE_NOT_ALLOWED");
        var first = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, jan31, new BigDecimal("50.00"),
                SOURCE.toUpperCase(), "CLOSING")));
        assertThat(first.source()).isEqualTo(SOURCE);
        assertThat(first.rateType()).isEqualTo("CLOSING");
        assertThat(first.variancePct()).isNull();
        wf.approve(ExchangeRateService.WORKFLOW, first.id(), chief);

        // 3% from the previous closing rate: kept, marked for the approver; 16.5%: refused
        var feb28 = LocalDate.of(YEAR, 2, 28);
        var second = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, feb28, new BigDecimal("51.50"), SOURCE, "CLOSING")));
        assertThat(second.previousRate()).isEqualByComparingTo("50");
        assertThat(second.variancePct()).isEqualByComparingTo("3.00");
        assertThat(second.varianceNote()).contains("3.00%").contains("tolerance of 2%");
        wf.approve(ExchangeRateService.WORKFLOW, second.id(), chief);
        assertThatThrownBy(() -> Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, LocalDate.of(YEAR, 3, 31),
                new BigDecimal("60.00"), SOURCE, "CLOSING")))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "RATE_OUT_OF_TOLERANCE");

        // the transaction rate is a type of its own; documents use it, the revaluation the closing rate
        var feb15 = LocalDate.of(YEAR, 2, 15);
        var spot = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, feb15, new BigDecimal("49.00"), SOURCE)));
        assertThat(spot.rateType()).isEqualTo("TRANSACTION");
        wf.approve(ExchangeRateService.WORKFLOW, spot.id(), chief);
        assertThat(rates.effective(cur, feb28).orElseThrow().rate()).isEqualByComparingTo("49.00");
        assertThat(rates.effective(cur, feb28, FxSettings.REVALUATION).orElseThrow().rate()).isEqualByComparingTo("51.50");
        assertThat(Actors.as(accountant, () -> rates.settings(feb28))).satisfies(s -> {
            assertThat(s.sources()).containsExactly(SOURCE);
            assertThat(s.rateTypes()).containsEntry("REVALUATION", "CLOSING");
            assertThat(s.refusePercent()).isEqualByComparingTo("10");
            assertThat(s.revaluationAutoReverse()).isTrue();
        });

        // uploads: the same source and tolerance checks, row by row (the row validator with the upload day in the year)
        var upload = ctx.getBean(ExchangeRateImport.class);
        var on = new ph.gov.pcso.fas.imports.ImportType.ValidationContext(java.util.Set.of(), LocalDate.of(YEAR, 6, 30));
        java.util.function.Function<String[], List<String>> rowErrors = r -> upload.validate(Map.of("rate_date", r[0], "currency", cur, "rate", r[1],
                "source", r[2], "rate_type", r[3]), on);
        assertThat(rowErrors.apply(new String[] {YEAR + "-03-31", "52.00", SOURCE, "CLOSING"})).isEmpty();
        assertThat(rowErrors.apply(new String[] {YEAR + "-04-30", "52.10", "Someone's spreadsheet", "CLOSING"}))
                .anySatisfy(e -> assertThat(e).contains("not an approved rate source"));
        assertThat(rowErrors.apply(new String[] {YEAR + "-03-16", "60.00", SOURCE, "TRANSACTION"}))
                .anySatisfy(e -> assertThat(e).contains("above the limit of 10%"));

        // the settings are checked when proposed
        assertThat(new FxRateToleranceValidator(new com.fasterxml.jackson.databind.ObjectMapper()).validate(FxSettings.TOLERANCE,
                "{\"warnPercent\":12,\"refusePercent\":10}")).containsExactly("The warning percentage must be below the refusal percentage");
        assertThat(new FxRateTypesValidator(new com.fasterxml.jackson.databind.ObjectMapper()).validate(FxSettings.TYPES, "{\"REVALUATION\":\"SPOT\"}"))
                .singleElement().asString().contains("Unknown rate type");
        assertThat(new FxRateSourcesValidator(new com.fasterxml.jackson.databind.ObjectMapper()).validate(FxSettings.SOURCES, "\"BSP\"")).hasSize(1);
        assertThat(new FxRevaluationAutoReverseValidator().validate(FxSettings.AUTO_REVERSE, "maybe")).hasSize(1);
    }

    @Test
    void theRevaluationPostsOnlyOnAnotherPersonsApprovalAndReversesNextPeriod() {
        var acct = new AccountingFixtures(ctx);
        acct.currency(accountant, chief, cur, "Test dollar", 2);
        var bank = acct.account(controller, "1FC" + sfx, "ASSET", null, true, false, null);
        var equity = acct.account(controller, "3FC" + sfx, "EQUITY", null, true, false, null);
        var gain = acct.account(controller, "4FC" + sfx, "INCOME", null, true, false, null);
        var loss = acct.account(controller, "5FC" + sfx, "EXPENSE", null, true, false, null);
        acct.rule(chief, controller, FxRevaluationService.EVENT, FxRevaluationService.GAIN, fund, cur, gain);
        acct.rule(chief, controller, FxRevaluationService.EVENT, FxRevaluationService.LOSS, fund, cur, loss);
        var feb10 = LocalDate.of(YEAR, 2, 10);
        acct.rate(accountant, chief, cur, feb10, "50.00", SOURCE);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FX_TEST", "FC" + sfx, "IN", null, feb10, feb10, false,
                "Funding in " + cur, List.of(new PostingApi.Line(bank, fund, unit, new BigDecimal("50000.00"), null, null, null, null,
                        new PostingApi.Foreign(cur, new BigDecimal("1000.00"), BigDecimal.ZERO, new BigDecimal("50"))),
                        new PostingApi.Line(equity, fund, unit, null, new BigDecimal("50000.00"), null, null, null))))));
        var feb28 = LocalDate.of(YEAR, 2, 28);
        var closing = Actors.as(accountant, () -> rates.propose(new ExchangeRateService.RateInput(cur, feb28, new BigDecimal("50.80"), SOURCE, "CLOSING")));
        wf.approve(ExchangeRateService.WORKFLOW, closing.id(), chief);

        // the preview shows the lines and the reversal date; nothing is saved
        var preview = Actors.as(accountant, () -> revaluation.preview(new FxRevaluationService.RevaluationInput(feb28, fund, null)));
        assertThat(preview.netGain()).isEqualByComparingTo("800.00");
        assertThat(preview.lines()).hasSize(2);
        assertThat(preview.autoReverseOn()).isEqualTo(LocalDate.of(YEAR, 3, 1));
        assertThatThrownBy(() -> Actors.as(accountant, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(feb28, fund, null))))
                .isInstanceOf(Errors.Forbidden.class);

        // prepared: waiting, nothing posted; a rejection posts nothing either
        var rejected = Actors.as(chief, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(feb28, fund, "February revaluation (test)")));
        assertThat(rejected.status()).isEqualTo("PENDING");
        assertThat(rejected.preparedByMe()).isTrue();
        assertThat(net(bank)).isEqualByComparingTo("50000.00");
        assertThatThrownBy(() -> Actors.as(chief, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(feb28, fund, null))))
                .isInstanceOf(Errors.Conflict.class);
        wf.reject(FxRevaluationService.WORKFLOW, rejected.id(), controller, "Check the closing rate first");
        assertThat(Actors.as(chief, () -> revaluation.run(rejected.id())).status()).isEqualTo("REJECTED");
        assertThat(net(bank)).isEqualByComparingTo("50000.00");

        // prepared again: the preparer cannot approve it; the controller's approval posts it, naming both
        var run = Actors.as(chief, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(feb28, fund, "February revaluation (test)")));
        assertThatThrownBy(() -> wf.approve(FxRevaluationService.WORKFLOW, run.id(), chief)).isInstanceOf(DomainException.class);
        wf.approve(FxRevaluationService.WORKFLOW, run.id(), controller);
        var posted = Actors.as(chief, () -> revaluation.run(run.id()));
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(posted.journalNo()).isNotBlank();
        assertThat(posted.autoReverseOn()).isEqualTo(LocalDate.of(YEAR, 3, 1));
        assertThat(posted.decidedBy()).isNotBlank();
        assertThat(net(bank)).isEqualByComparingTo("50800.00");
        assertThat(net(gain)).isEqualByComparingTo("-800.00");
        assertThat(jdbc.sql("SELECT CONCAT(prepared_by, '|', approved_by, '|', entry_kind, '|', status) FROM acct.journal WHERE public_id = :j")
                .param("j", posted.journalId()).query(String.class).single()).isEqualTo(chief + "|" + controller + "|ADJUSTING|POSTED");

        // reversed on the first day of the next period, so March starts from the transaction-date carrying amount
        autoReversal.run(LocalDate.of(YEAR, 3, 1));
        assertThat(jdbc.sql("SELECT status FROM acct.journal WHERE public_id = :j").param("j", posted.journalId()).query(String.class).single())
                .isEqualTo("REVERSED");
        assertThat(net(bank)).isEqualByComparingTo("50000.00");
        assertThat(Actors.as(chief, () -> revaluation.run(run.id())).reversalJournalNo()).isNotBlank();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action IN ('FX_REVALUATION_PREPARED', 'FX_REVALUATION_POSTED', 'FX_REVALUATION_REJECTED') AND (object_id = :a OR object_id = :b OR transaction_ref = :b)")
                .param("a", rejected.id().toString()).param("b", run.id().toString()).query(Integer.class).single()).isGreaterThanOrEqualTo(3);
    }

    private BigDecimal net(String account) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id WHERE a.code = :a AND j.status IN ('POSTED', 'REVERSED')""")
                .param("a", account).query(BigDecimal.class).single();
    }
}
