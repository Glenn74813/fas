package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Accounting test data for any module's integration tests: the approved settings the accounting core needs,
 * fiscal years and accounts. All values are synthetic, not PCSO's chart or rules.
 */
public final class AccountingFixtures {

    public static final LocalDate EPOCH = LocalDate.of(2000, 1, 1);

    private final ApplicationContext ctx;
    private final TransactionTemplate tx;

    public AccountingFixtures(ApplicationContext ctx) {
        this.ctx = ctx;
        this.tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    }

    /** Approved adjustment-period count and JEV number format, set once for the shared test database. */
    public void ensureConfig() {
        synchronized (AccountingFixtures.class) {
            if (ctx.getBean(ConfigLookup.class).effective(PeriodService.ADJUSTMENT_KEY, EPOCH).isPresent()) {
                return;
            }
            var fx = new IdentityFixtures(ctx);
            var maker = fx.user("Config Maker");
            var approver = fx.user("Config Approver");
            fx.activeGrant(maker, "CONFIG_MAKER");
            fx.activeGrant(approver, "CONFIG_APPROVER");
            var config = new ConfigTestSupport(ctx);
            config.approved(maker, approver, PeriodService.ADJUSTMENT_KEY, "3", EPOCH);
            config.series(maker, approver, PostingService.SERIES, "Journal entry vouchers", "JOURNAL", "JEV-{YYYY}-{SEQ:6}", EPOCH);
        }
    }

    /** Creates fiscal year {@code yearNo} as {@code periodManager} (needs acct:period:manage). */
    public void year(long periodManager, int yearNo) {
        ensureConfig();
        Actors.as(periodManager, () -> ctx.getBean(PeriodService.class).createYear(yearNo, null, "test year"));
    }

    /** Opens every regular period of a year. */
    public void openYear(long periodManager, int yearNo) {
        var periods = ctx.getBean(PeriodService.class);
        Actors.as(periodManager, () -> periods.list().stream().filter(y -> y.yearNo() == yearNo).findFirst().orElseThrow()
                .periods().stream().filter(p -> p.kind().equals("REGULAR"))
                .forEach(p -> periods.transition(p.id(), AccountingPeriod.Status.OPEN, "test")));
    }

    /** An account from {@link #EPOCH}; {@code parent} null for top level. */
    public String account(long actor, String code, String type, String parent, boolean postable, boolean control, String subledger) {
        var chart = ctx.getBean(ChartService.class);
        Actors.as(actor, () -> tx.execute(s -> chart.createUnchecked(new ChartService.AccountSpec(code, type, code + " test account",
                parent, false, postable, control, subledger, true, EPOCH, "test fixture"), "COA_ACCOUNT_CREATED")));
        return code;
    }

    /** An inactive detail account from {@link #EPOCH} (TOR 1.9: kept, but no longer used). */
    public String inactiveAccount(long actor, String code, String type) {
        var chart = ctx.getBean(ChartService.class);
        Actors.as(actor, () -> tx.execute(s -> chart.createUnchecked(new ChartService.AccountSpec(code, type, code + " test account (inactive)",
                null, false, true, false, null, false, EPOCH, "test fixture"), "COA_ACCOUNT_CREATED")));
        return code;
    }

    /**
     * Loads a chart in the ACCOUNTS import layout (header row; parents before children) from the classpath, in one
     * transaction, effective from {@link #EPOCH} (demo: the COA 2019 chart for government corporations).
     */
    public void chart(long actor, String resource) {
        var chart = ctx.getBean(ChartService.class);
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        try (var in = AccountingFixtures.class.getResourceAsStream(resource);
                var csv = org.apache.commons.csv.CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get()
                        .parse(new java.io.InputStreamReader(java.util.Objects.requireNonNull(in, resource), java.nio.charset.StandardCharsets.UTF_8))) {
            csv.forEach(r -> rows.add(new String[] {r.get("code"), r.get("type"), r.get("name"), r.get("parent_code"), r.get("postable"),
                    r.get("control_account"), r.get("subledger_type"), r.get("reason"), r.isMapped("contra") ? r.get("contra") : "N"}));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Actors.as(actor, () -> tx.executeWithoutResult(s -> rows.forEach(r -> chart.createUnchecked(new ChartService.AccountSpec(r[0], r[1], r[2],
                r[3].isEmpty() ? null : r[3], false, "Y".equals(r[4]), "Y".equals(r[5]), r[6].isEmpty() ? null : r[6], true, EPOCH, r[7], "Y".equals(r[8])),
                "COA_ACCOUNT_CREATED"))));
    }

    /** Proposes and approves a posting rule (needs a maker with acct:rule:manage and a different approver). */
    public void rule(long maker, long approver, String event, String role, String fund, String subtype, String account) {
        var rules = ctx.getBean(PostingRuleService.class);
        var r = Actors.as(maker, () -> rules.propose(new PostingRuleService.RuleInput(event, role, fund, subtype, account, null,
                EPOCH, "test fixture")));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(PostingRuleService.WORKFLOW, r.id(), approver);
    }

    /** A posting rule with its description and reason, e.g. a placeholder labelled as such (increment 131). */
    public void rule(long maker, long approver, String event, String role, String fund, String subtype, String account, String description, String reason) {
        var rules = ctx.getBean(PostingRuleService.class);
        var r = Actors.as(maker, () -> rules.propose(new PostingRuleService.RuleInput(event, role, fund, subtype, account, description, EPOCH, reason)));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(PostingRuleService.WORKFLOW, r.id(), approver);
    }

    /** An inter-branch entry posting both reciprocal sides (demo / test). */
    public void interBranch(long accountant, java.time.LocalDate date, java.util.UUID headOffice, java.util.UUID branchUnit, String headOfficeAccount,
            String branchAccount, String amount, String direction, String text) {
        var service = ctx.getBean(InterBranchService.class);
        ph.gov.pcso.fas.support.Actors.as(accountant, () -> service.post(new InterBranchService.EntryInput(date, "OPERATING", headOffice, branchUnit,
                headOfficeAccount, branchAccount, new java.math.BigDecimal(amount), direction, text)));
    }

    /** Adds a currency (demo / test). */
    /** Adds a currency, approved by a chief accountant created for the purpose (TOR 2.1.14: someone else approves). */
    public void currency(long maintainer, String code, String name, int minorUnits) {
        var ids = new IdentityFixtures(ctx);
        var approver = ids.user("Currency Approver " + java.util.UUID.randomUUID().toString().substring(0, 8));
        ids.activeGrant(approver, "CHIEF_ACCOUNTANT");
        currency(maintainer, approver, code, name, minorUnits);
    }

    /** Requests a currency and has {@code approver} approve the request, which adds it. */
    public void currency(long maintainer, long approver, String code, String name, int minorUnits) {
        var rates = ctx.getBean(ExchangeRateService.class);
        var change = Actors.as(maintainer, () -> rates.addCurrency(new ExchangeRateService.CurrencyInput(code, name, minorUnits)));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(ExchangeRateService.CURRENCY_WORKFLOW, change.id(), approver);
    }

    /** Prepares the revaluation as of {@code asOf} and, when {@code approver} is given, has it approved (which posts it). */
    public FxRevaluationService.Run revaluation(long preparer, Long approver, java.time.LocalDate asOf, String fund, String description) {
        var revaluation = ctx.getBean(FxRevaluationService.class);
        var run = Actors.as(preparer, () -> revaluation.prepare(new FxRevaluationService.RevaluationInput(asOf, fund, description)));
        if (approver == null) {
            return run;
        }
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(FxRevaluationService.WORKFLOW, run.id(), approver);
        return Actors.as(preparer, () -> revaluation.run(run.id()));
    }

    /** Enters an exchange rate; approves it by {@code approver} unless that is null (then it waits for approval). */
    public void rate(long maker, Long approver, String currency, java.time.LocalDate date, String rate, String source) {
        var rates = ctx.getBean(ExchangeRateService.class);
        var r = Actors.as(maker, () -> rates.propose(new ExchangeRateService.RateInput(currency, date, new java.math.BigDecimal(rate), source)));
        if (approver != null) {
            new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(ExchangeRateService.WORKFLOW, r.id(), approver);
        }
    }

    /** A manual journal debiting {@code foreignAccount} with a foreign amount, credited in pesos at the approved rate; posted. */
    public String foreignJournal(long accountant, long approver, java.time.LocalDate date, java.util.UUID unit, String foreignAccount, String currency,
            String foreignAmount, String creditAccount, String text) {
        var journals = ctx.getBean(JournalService.class);
        var rates = ctx.getBean(ExchangeRateService.class);
        var rate = rates.effective(currency, date).orElseThrow().rate();
        var php = new java.math.BigDecimal(foreignAmount).multiply(rate).setScale(2, java.math.RoundingMode.HALF_UP);
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, text, null, java.util.List.of(
                new JournalService.LineInput(foreignAccount, "OPERATING", unit, null, null, null, null, null, currency, new java.math.BigDecimal(foreignAmount), null),
                new JournalService.LineInput(creditAccount, "OPERATING", unit, null, null, php, null, null)))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), approver);
        return Actors.as(approver, () -> journals.get(d.id())).journalNo();
    }

    /** Proposes an allocation rule (fund OPERATING); approves it by {@code approver} unless that is null. Demo / test. */
    public java.util.UUID allocationRule(long maker, Long approver, String code, String name, String pool, java.util.UUID poolUnit, String basis,
            String basisLabel, String targetAccount, java.util.List<java.util.UUID> units, java.util.List<String> ratios) {
        var service = ctx.getBean(CostAllocationService.class);
        var targets = new java.util.ArrayList<CostAllocationService.TargetInput>();
        for (int i = 0; i < units.size(); i++) {
            targets.add(new CostAllocationService.TargetInput(units.get(i), targetAccount, ratios == null ? null : new java.math.BigDecimal(ratios.get(i))));
        }
        var r = Actors.as(maker, () -> service.propose(new CostAllocationService.RuleInput(code, name, "OPERATING", pool, poolUnit, basis, null, basisLabel,
                targets)));
        if (approver != null) {
            new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(CostAllocationService.RULE_WORKFLOW, r.id(), approver);
        }
        return r.id();
    }

    /** A manual journal (debit one account, credit another), submitted by the accountant and approved; its ID. */
    public java.util.UUID approvedJournal(long accountant, long approver, java.time.LocalDate date, java.util.UUID unit, String debit, String credit,
            String amount) {
        var journals = ctx.getBean(JournalService.class);
        var a = new java.math.BigDecimal(amount);
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, "Test journal", null, java.util.List.of(
                new JournalService.LineInput(debit, "OPERATING", unit, null, a, null, null, null),
                new JournalService.LineInput(credit, "OPERATING", unit, null, null, a, null, null)))));
        Actors.as(accountant, () -> journals.submit(d.id()));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, d.id(), approver);
        return d.id();
    }

    /** Prepares the draft balance-transfer journal of a closing unit to its named successor (TOR 1.3); its ID. */
    public java.util.UUID unitTransfer(long accountant, java.util.UUID unit) {
        return Actors.as(accountant, () -> new org.springframework.transaction.support.TransactionTemplate(
                ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class))
                .execute(s -> ctx.getBean(UnitBalanceTransfer.class).prepare(unit).id()));
    }

    /** Submits a draft journal and has it approved (posted). */
    public void submitAndApprove(long accountant, long approver, java.util.UUID journal) {
        Actors.as(accountant, () -> ctx.getBean(JournalService.class).submit(journal));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, journal, approver);
    }

    /** What the chart would refuse about a new account (code structure, parent, type); empty when it is valid. */
    public java.util.List<String> accountProblems(String code, String type, String parent) {
        return ctx.getBean(ChartService.class).validateCreate(new ChartService.AccountSpec(code, type, code + " test account", parent, false, true, false,
                null, true, java.time.LocalDate.now(), "test"), java.util.Set.of()).stream().map(v -> v.code()).toList();
    }

    /** The account's normal balance as the chart shows it: DEBIT or CREDIT. */
    public String normalBalance(long actor, String code) {
        return Actors.as(actor, () -> ctx.getBean(ChartService.class).chart(java.time.LocalDate.now()).stream().filter(n -> n.code().equals(code)).findFirst()
                .orElseThrow().normalBalance());
    }

    /** Tags a journal as a prior-period error correction (restating {@code restatesYear}) or, with a null year, a COA audit adjustment. */
    public void tag(long actor, java.util.UUID journal, Integer restatesYear, String reference) {
        ph.gov.pcso.fas.support.Actors.as(actor, () -> ctx.getBean(JournalTags.class).tag(journal, new JournalTags.TagInput(restatesYear == null ? "COA_AUDIT_ADJUSTMENT"
                : "PRIOR_PERIOD_ERROR", restatesYear, reference)));
    }
}
