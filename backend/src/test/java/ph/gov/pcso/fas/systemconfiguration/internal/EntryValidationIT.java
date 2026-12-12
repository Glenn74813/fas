package ph.gov.pcso.fas.systemconfiguration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
import ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport;
import ph.gov.pcso.fas.billing.internal.BillingDemoSupport;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/**
 * TOR 1.9-1.12 across the books: inactive accounts take no budget, settings that hold accounts name existing active
 * ones, and user-defined required fields and formats apply to every kind of entry (customers, agents, budget lines and
 * journals posted by other modules here). Each rule applies only to this run's records (a condition on their number), so
 * other tests sharing the database are not affected. Fiscal year 2172; all data synthetic.
 */
@Tag("TOR-1.9")
@Tag("TOR-1.10")
@Tag("TOR-1.11")
@Tag("TOR-1.12")
class EntryValidationIT extends SqlServerIntegrationTest {

    static final int YEAR = 2172;
    static final String SFX = Long.toString(System.nanoTime() % 1_000_000);
    static boolean rulesApproved;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ConfigService config;
    @Autowired
    PostingApi posting;
    @Autowired
    BudgetApi budget;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long maker, chief, controller, billing, arAccountant, budgetOfficer;
    UUID unit;
    String cash, expense, inactive, summary;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        maker = user(fx, "Config Maker", "CONFIG_MAKER");
        var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        billing = user(fx, "Billing Officer", "BILLING_OFFICER");
        arAccountant = user(fx, "AR Accountant", "AR_ACCOUNTANT");
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "EV" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1EV" + sfx, "ASSET", null, true, false, null);
        expense = acct.account(controller, "5EV" + sfx, "EXPENSE", null, true, false, null);
        summary = acct.account(controller, "3EH" + sfx, "EQUITY", null, false, false, null);
        inactive = acct.inactiveAccount(controller, "5EX" + sfx, "EXPENSE");
        synchronized (EntryValidationIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
            if (!rulesApproved) {
                var cfg = new ConfigTestSupport(ctx);
                cfg.validationRules(maker, checker, "CUSTOMER", """
                        {"rules":[{"id":"R1","name":"Customer TIN","field":"tin","check":"REQUIRED",
                          "when":{"field":"customerNo","op":"IS","values":["VRC%s"]}}]}""".formatted(SFX), AccountingFixtures.EPOCH);
                cfg.validationRules(maker, checker, "AGENT", """
                        {"rules":[{"id":"R1","name":"Agent e-mail","field":"email","check":"REQUIRED",
                          "when":{"field":"agencyCode","op":"IS","values":["VRA%s"]}}]}""".formatted(SFX), AccountingFixtures.EPOCH);
                cfg.validationRules(maker, checker, "MODULE_JOURNAL", """
                        {"rules":[{"id":"R1","name":"Lines explained","field":"particulars","check":"REQUIRED",
                          "when":{"field":"sourceRef","op":"IS","values":["VRJ%s"]},"message":"Explain every line"}]}""".formatted(SFX),
                        AccountingFixtures.EPOCH);
                cfg.validationRules(maker, checker, "BUDGET_LINE", """
                        {"rules":[{"id":"R1","name":"Budget ceiling","field":"amount","check":"MAX","number":1000,
                          "when":{"field":"officeCode","op":"IS","values":["EVB%s"]}}]}""".formatted(SFX), AccountingFixtures.EPOCH);
                rulesApproved = true;
            }
        }
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    @Test
    void everyKindOfEntryTakesRulesOnLabelledFields() {
        var targets = ctx.getBeansOfType(ValidationTarget.class).values();
        assertThat(targets).extracting(ValidationTarget::code).contains("JOURNAL", "MODULE_JOURNAL", "AP_VOUCHER", "AP_PAYMENT_REQUEST", "SUPPLIER",
                "CASH_RECEIPT", "BILL", "CUSTOMER_PAYMENT", "CUSTOMER", "CHECK", "PETTY_CASH_VOUCHER", "PETTY_CASH_REPLENISHMENT", "FUND_TRANSFER",
                "AR_RECEIVABLE", "AGENT_REMITTANCE", "AGENT", "EMPLOYEE_ADVANCE", "ADVANCE_LIQUIDATION", "PURCHASE_REQUEST", "PURCHASE_ORDER",
                "RECEIVING_REPORT", "INVENTORY_ISSUE", "FIXED_ASSET", "BUDGET_LINE");
        assertThat(targets).doesNotHaveDuplicates().allSatisfy(t -> {
            assertThat(t.name()).isNotBlank();
            assertThat(t.appliedWhen()).isNotBlank();
            assertThat(t.fields()).isNotEmpty().allSatisfy(f -> assertThat(f.label()).isNotBlank());
            assertThat(t.fields()).extracting(ValidationTarget.Field::key).doesNotHaveDuplicates();
        });
        assertThat(targets.stream().map(ValidationTarget::code).distinct().count()).isEqualTo(targets.size());
    }

    @Test
    void aCustomerWithoutTheRequiredFieldIsRefusedNamingTheRule() {
        var support = new BillingDemoSupport(ctx);
        assertThatThrownBy(() -> support.customer(billing, "VRC" + SFX, "Synthetic Lessee", null, "Manila", null, null, "CORPORATION"))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "VALIDATION_RULES")
                .hasMessageContaining("Customer TIN")
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::field).containsExactly("tin"));
        assertThat(support.customer(billing, "VRC" + SFX, "Synthetic Lessee", "123-456-789-000", "Manila", null, null, "CORPORATION")).isNotNull();
        // the rule does not touch other customers
        assertThat(support.customer(billing, "VRD" + SFX, "Synthetic Walk-in", null, null, null, null, "INDIVIDUAL")).isNotNull();
    }

    @Test
    void anAgentWithoutTheRequiredFieldIsRefused() {
        var branch = "EVA" + SFX + System.nanoTime() % 1000;
        new OrgFixtures(ctx).unit(chief, branch, AccountingFixtures.EPOCH);
        var ar = new ArTestSupport(ctx);
        assertThatThrownBy(() -> ar.agent(arAccountant, "VRA" + SFX, "Synthetic Agency", branch, LocalDate.now()))
                .isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::code).contains("USER_RULE"));
    }

    @Test
    void aJournalPostedByAModuleMeetsTheRulesOrTheDocumentIsRefused() {
        var date = LocalDate.of(YEAR, 4, 15);
        var ref = "VRJ" + SFX;
        assertThatThrownBy(() -> post(ref, date, null))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "VALIDATION_RULES")
                .hasMessageContaining("Lines explained").hasMessageContaining("Explain every line");
        // the refusal is kept in the posting exceptions log with the rule broken (TOR 1.5)
        assertThat(jdbc.sql("SELECT COUNT(*) FROM acct.posting_exception WHERE source_ref = :r").param("r", ref).query(Long.class).single()).isPositive();
        var posted = post(ref, date, "Synthetic collection");
        assertThat(posted.journalNo()).isNotBlank();
        // other modules' journals without the condition are untouched
        assertThat(post("VRK" + SFX, date, null).journalNo()).isNotBlank();
    }

    private PostingApi.Posted post(String ref, LocalDate date, String particulars) {
        return Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("entry-validation-it", "TEST", ref, "ISSUED", null,
                date, date, false, "Synthetic module journal " + ref, List.of(
                        new PostingApi.Line(cash, "OPERATING", unit, new BigDecimal("100.00"), null, particulars, null, null),
                        new PostingApi.Line(expense, "OPERATING", unit, null, new BigDecimal("100.00"), particulars, null, null))))));
    }

    @Test
    void theBudgetRefusesInactiveAccountsAndBreakingUserRules() {
        var office = "EVB" + SFX;
        if (jdbc.sql("SELECT COUNT(*) FROM org.org_unit WHERE code = :c").param("c", office).query(Long.class).single() == 0) {
            new OrgFixtures(ctx).unit(chief, office, AccountingFixtures.EPOCH);
        }
        var inactiveRow = upload("OPERATING," + office + "," + inactive + ",500.00");
        assertThat(inactiveRow.status()).isNotEqualTo("VALIDATED");
        assertThat(Actors.as(budgetOfficer, () -> ImportTestSupport.errors(ctx, inactiveRow.id()))).contains("inactive");
        var overCeiling = upload("OPERATING," + office + "," + expense + ",5000.00");
        assertThat(Actors.as(budgetOfficer, () -> ImportTestSupport.errors(ctx, overCeiling.id()))).contains("Amount cannot exceed 1000");
        assertThat(upload("OPERATING," + office + "," + expense + ",900.00").status()).isEqualTo("VALIDATED");
        // a charge on an inactive account is refused before any budget line is looked for
        assertThatThrownBy(() -> budget.availability("OPERATING", unit, inactive, LocalDate.of(YEAR, 3, 1)))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "INACTIVE_ACCOUNT");
    }

    private ImportTestSupport.Job upload(String row) {
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + YEAR + "," + row + "\n";
        return Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "budget-ev-" + System.nanoTime() + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void settingsThatHoldAccountsNameExistingActiveDetailAccounts() {
        var keys = Actors.as(maker, () -> config.keys());
        assertThat(keys).filteredOn(k -> k.key().equals("fr.cash-accounts")).singleElement()
                .satisfies(k -> assertThat(k.accountFields()).containsExactly(new ConfigService.AccountField("", "SUMMARY_ACCOUNTS")));
        assertThat(keys).filteredOn(k -> k.key().equals("acct.reciprocal-accounts")).singleElement()
                .satisfies(k -> assertThat(k.accountFields()).extracting(ConfigService.AccountField::field).containsExactly("dueFromBranches", "dueToHeadOffice"));
        var key = "accounting.year-end-equity-account";
        var from = LocalDate.of(2199, 12, 31);
        assertThatThrownBy(() -> Actors.as(maker, () -> config.propose(key, "", "9EV-NO-SUCH", from, "test")))
                .isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::message)
                        .anyMatch(m -> m.contains("does not exist")));
        assertThatThrownBy(() -> Actors.as(maker, () -> config.propose(key, "", summary, from, "test")))
                .isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::message)
                        .anyMatch(m -> m.contains("summary account")));
        assertThatThrownBy(() -> Actors.as(maker, () -> config.propose("ap.budget-exempt-accounts", "", "[\"" + inactive + "\"]", from, "test")))
                .isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::message)
                        .anyMatch(m -> m.contains("inactive")));
    }
}
