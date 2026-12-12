package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 79 on SQL Server: journal entry kinds and PAS 8 tags (TOR 2.1.1) — regular and adjusting entries on the
 * journal, its list filter and the General Journal, changes in accounting policy (retrospective, naming the year
 * restated) and in estimates (prospective) in the PAS 8 schedule of the notes — and the user-defined journal rules
 * refusing an uploaded journal as they refuse one keyed on the screen (TOR 2.1.11, 2.1.12). Journals are in FY 2162;
 * the upload uses the journal rules in force in 2190 (shared with JournalValidationIT). Data is synthetic.
 */
@Tag("TOR-2.1.1")
@Tag("TOR-2.1.11")
class JournalKindsAndRulesIT extends SqlServerIntegrationTest {

    static final int YEAR = 2162;
    static final int RULES_YEAR = JournalValidationIT.YEAR;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    JournalTags tags;
    @Autowired
    JournalReports reports;
    @Autowired
    Pas8Schedule pas8;
    @Autowired
    JdbcClient jdbc;

    long accountant, chief, controller;
    UUID unit;
    String sfx, unitCode, cash, expense;

    @BeforeEach
    void setUp() {
        var ids = new IdentityFixtures(ctx);
        accountant = ids.user("Accountant");
        chief = ids.user("Chief Accountant");
        controller = ids.user("Controller");
        ids.activeGrant(accountant, "ACCOUNTANT");
        ids.activeGrant(chief, "CHIEF_ACCOUNTANT");
        ids.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unitCode = "JK" + sfx;
        unit = new OrgFixtures(ctx).unit(chief, unitCode, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1JK" + sfx, "ASSET", null, true, false, null);
        expense = acct.account(controller, "5JK" + sfx, "EXPENSE", null, true, false, null);
        synchronized (JournalValidationIT.class) {
            for (var y : List.of(YEAR, RULES_YEAR)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
            if (ctx.getBean(ConfigLookup.class).effective("validation.JOURNAL", LocalDate.of(RULES_YEAR, 6, 1)).isEmpty()) {
                // the same rules as JournalValidationIT, whichever test runs first: expense lines need particulars (now by
                // the account's type), descriptions at least 12 characters
                var maker = ids.user("Config Maker");
                var checker = ids.user("Config Approver");
                ids.activeGrant(maker, "CONFIG_MAKER");
                ids.activeGrant(checker, "CONFIG_APPROVER");
                var support = new ConfigTestSupport(ctx);
                support.validationRules(maker, checker, "JOURNAL", """
                        {"rules":[{"id":"R1","name":"Expense particulars","field":"particulars","check":"REQUIRED",
                          "when":{"field":"accountType","op":"IS","values":["EXPENSE"]},"message":"Explain each expense line"},
                          {"id":"R2","name":"Descriptions","field":"description","check":"MIN_LENGTH","number":12}]}""",
                        LocalDate.of(RULES_YEAR, 1, 1));
                support.validationRules(maker, checker, "JOURNAL", "{\"rules\":[]}", LocalDate.of(RULES_YEAR + 1, 1, 1));
            }
        }
    }

    private JournalService.JournalView posted(LocalDate date, String description, LocalDate autoReverseOn) {
        var draft = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, description, autoReverseOn, List.of(
                new JournalService.LineInput(expense, "OPERATING", unit, "Particulars (test)", new BigDecimal("1200.00"), null, null, null),
                new JournalService.LineInput(cash, "OPERATING", unit, null, null, new BigDecimal("1200.00"), null, null)))));
        Actors.as(accountant, () -> journals.submit(draft.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, draft.id(), chief);
        return Actors.as(chief, () -> journals.get(draft.id()));
    }

    @Test
    void journalsAreRegularAdjustingOrClosingAndTaggedForPas8() {
        var regular = posted(LocalDate.of(YEAR, 3, 10), "Regular entry " + sfx, null);
        var accrual = posted(LocalDate.of(YEAR, 3, 31), "Accrued utilities " + sfx, LocalDate.of(YEAR, 4, 1));
        assertThat(regular.entryKind()).isEqualTo("REGULAR");
        assertThat(accrual.entryKind()).isEqualTo("ADJUSTING");

        // the list filters by entry kind and by tag
        var adjusting = Actors.as(chief, () -> journals.search(new JournalService.SearchFilter(null, null, null, LocalDate.of(YEAR, 1, 1),
                LocalDate.of(YEAR, 12, 31), sfx, null, null, null, null, null, null, null, null, null, "ADJUSTING", null)));
        assertThat(adjusting).extracting(JournalService.JournalSummary::id).contains(accrual.id()).doesNotContain(regular.id());
        assertThat(adjusting).allSatisfy(s -> assertThat(s.entryKind()).isEqualTo("ADJUSTING"));

        // PAS 8: a change in policy names the earlier year it restates; a change in estimate is prospective
        assertThatThrownBy(() -> Actors.as(chief, () -> tags.tag(regular.id(), new JournalTags.TagInput("CHANGE_IN_ACCOUNTING_POLICY", null,
                "Board resolution (test)")))).isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "RESTATED_YEAR");
        Actors.as(chief, () -> tags.tag(regular.id(), new JournalTags.TagInput("CHANGE_IN_ACCOUNTING_POLICY", YEAR - 1,
                "Board resolution 12 s. " + YEAR + " (test)")));
        var estimate = Actors.as(chief, () -> tags.tag(accrual.id(), new JournalTags.TagInput("CHANGE_IN_ESTIMATE", 2000,
                "Useful lives reviewed (test)")));
        assertThat(estimate.restatesYear()).isNull(); // prospective: no year restated
        assertThat(Actors.as(chief, () -> journals.get(regular.id())).tag()).isEqualTo("CHANGE_IN_ACCOUNTING_POLICY");
        var tagged = Actors.as(chief, () -> journals.search(new JournalService.SearchFilter(null, null, null, LocalDate.of(YEAR, 1, 1),
                LocalDate.of(YEAR, 12, 31), sfx, null, null, null, null, null, null, null, null, null, null, "CHANGE_IN_ESTIMATE")));
        assertThat(tagged).extracting(JournalService.JournalSummary::id).containsExactly(accrual.id());
        assertThat(Actors.as(chief, () -> tags.list(YEAR, "CHANGE_IN_ACCOUNTING_POLICY"))).extracting(JournalTags.TagView::journalId).contains(regular.id());

        var rows = Actors.as(chief, () -> pas8.rows(LocalDate.of(YEAR, 12, 31)));
        assertThat(rows).filteredOn(r -> r.get(1).equals(regular.journalNo())).singleElement()
                .satisfies(r -> assertThat(r).startsWith("Change in accounting policy").contains("Retrospectively, restating " + (YEAR - 1)));
        assertThat(rows).filteredOn(r -> r.get(1).equals(accrual.journalNo())).singleElement()
                .satisfies(r -> assertThat(r.get(3)).startsWith("Prospectively"));

        // the General Journal shows the kind
        var book = Actors.as(chief, () -> reports.generalJournal(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), null, null, null));
        assertThat(book.entries()).filteredOn(e -> e.journalId().equals(accrual.id())).singleElement()
                .satisfies(e -> assertThat(e.entryKind()).isEqualTo("ADJUSTING"));
        assertThat(BookDocuments.kindPrefix("CLOSING")).isEqualTo("(Closing entry) ");
    }

    private Map<String, String> row(String ref, int lineNo, String description, String account, String debit, String credit) {
        return Map.of("journal_ref", ref, "posting_date", LocalDate.of(RULES_YEAR, 4, 15).toString(), "description", description,
                "line_no", Integer.toString(lineNo), "account_code", account, "fund_code", "OPERATING", "org_unit_code", unitCode, "debit", debit,
                "credit", credit, "line_description", lineNo == 1 ? "Diesel, 20 litres (test)" : "");
    }

    @Test
    void theJournalRulesRefuseAnUploadedJournalAsOnTheScreen() {
        var ref = "UPR-" + sfx;
        var bad = Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, "rules-" + sfx + "-1", "JOURNALS", ref,
                List.of(row(ref, 1, "Fuel", expense, "250.00", ""), row(ref, 2, "Fuel", cash, "", "250.00")), 2, new BigDecimal("250.00"), true));
        assertThat(bad.job().status()).isEqualTo("HAS_ERRORS");
        assertThat(Actors.as(accountant, () -> ImportTestSupport.errors(ctx, bad.job().id()))).contains("Description needs at least 12 characters");

        var good = "UPG-" + sfx;
        var ok = Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, "rules-" + sfx + "-2", "JOURNALS", good,
                List.of(row(good, 1, "Fuel for the April field audit", expense, "250.00", ""), row(good, 2, "Fuel for the April field audit", cash, "", "250.00")),
                2, new BigDecimal("250.00"), true));
        assertThat(ok.job().status()).isEqualTo("PENDING_APPROVAL");
        new WorkflowFixtures(ctx).approve("IMPORT_JOURNALS", ok.job().id(), chief);
        assertThat(Actors.as(chief, () -> journals.search(new JournalService.SearchFilter("POSTED", "IMPORTED", null, LocalDate.of(RULES_YEAR, 4, 1),
                LocalDate.of(RULES_YEAR, 4, 30), good, null)))).hasSize(1);
    }
}
