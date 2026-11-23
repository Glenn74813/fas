package ph.gov.pcso.fas.accounting.internal;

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
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * User-defined validation rules on manual journals (TOR 1.12, 4.4): the preparer sees the broken rules while the draft
 * is open, and the journal cannot be submitted until they pass. The rules are in force in 2190 only; data is synthetic.
 */
@Tag("TOR-1.12")
class JournalValidationIT extends SqlServerIntegrationTest {

    static final int YEAR = 2190;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    JdbcClient jdbc;

    long accountant;
    UUID unit;
    String sfx, cash, expense;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("Accountant");
        var chief = fx.user("Chief Accountant");
        var controller = fx.user("Controller");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "JV" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1JV" + sfx, "ASSET", null, true, false, null);
        expense = acct.account(controller, "5JV" + sfx, "EXPENSE", null, true, false, null);
        synchronized (JournalValidationIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
            if (ctx.getBean(ConfigLookup.class).effective("validation.JOURNAL", LocalDate.of(YEAR, 6, 1)).isEmpty()) {
                var maker = fx.user("Config Maker");
                var checker = fx.user("Config Approver");
                fx.activeGrant(maker, "CONFIG_MAKER");
                fx.activeGrant(checker, "CONFIG_APPROVER");
                var support = new ConfigTestSupport(ctx);
                // Expense lines (accounts starting with 5) need particulars; descriptions are at least 12 characters.
                support.validationRules(maker, checker, "JOURNAL", """
                        {"rules":[{"id":"R1","name":"Expense particulars","field":"particulars","check":"REQUIRED",
                          "when":{"field":"accountCode","op":"IS","values":["%s"]},"message":"Explain each expense line"},
                          {"id":"R2","name":"Descriptions","field":"description","check":"MIN_LENGTH","number":12}]}""".formatted(expense),
                        LocalDate.of(YEAR, 1, 1));
                support.validationRules(maker, checker, "JOURNAL", "{\"rules\":[]}", LocalDate.of(YEAR + 1, 1, 1));
            }
        }
    }

    private JournalService.JournalInput input(String description, String particulars) {
        var date = LocalDate.of(YEAR, 3, 10);
        return new JournalService.JournalInput(date, date, false, description, null, List.of(
                new JournalService.LineInput(expense, "OPERATING", unit, particulars, new BigDecimal("250.00"), null, null, null),
                new JournalService.LineInput(cash, "OPERATING", unit, null, null, new BigDecimal("250.00"), null, null)));
    }

    @Test
    void theDraftShowsBrokenRulesAndCannotBeSubmittedUntilTheyPass() {
        var draft = Actors.as(accountant, () -> journals.create(input("Fuel", null)));
        var shown = Actors.as(accountant, () -> journals.get(draft.id())).problems();
        assertThat(shown).filteredOn(p -> p.code().equals("USER_RULE")).extracting(DomainException.Violation::field, DomainException.Violation::message)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("lines[0].particulars", "Line 1: Explain each expense line"),
                        org.assertj.core.groups.Tuple.tuple("description", "Description needs at least 12 characters"));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.submit(draft.id()))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::code).contains("USER_RULE"));

        Actors.as(accountant, () -> journals.update(draft.id(), input("Fuel for the March field audit", "Diesel, 20 litres")));
        assertThat(Actors.as(accountant, () -> journals.get(draft.id())).problems()).isEmpty();
        assertThat(Actors.as(accountant, () -> journals.submit(draft.id())).status()).isEqualTo("PENDING_APPROVAL");
    }
}
