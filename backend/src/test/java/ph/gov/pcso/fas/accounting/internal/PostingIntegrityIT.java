package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.financialreporting.internal.ReportingTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.integrity.PostedSources;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Posting integrity and the approval trail (increment 66; TOR 1.5, 1.7, 1.8): a posting the ledger refuses is kept in
 * the posting exceptions log although its transaction rolls back, until someone resolves it with a note; the recovery
 * check finds source documents without a posted journal; a journal posted from a module carries who prepared and who
 * approved its source document, and when, on the journal, the JEV and the GL ad hoc data; the general ledger shows each
 * line's document date. Year 2191 only; all data is synthetic.
 */
@Tag("TOR-1.5")
@Tag("TOR-1.7")
@Tag("TOR-1.8")
@Tag("MP-19-04")
class PostingIntegrityIT extends SqlServerIntegrationTest {

    static final int YEAR = 2191;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PostingApi posting;
    @Autowired
    PostingExceptions exceptions;
    @Autowired
    JournalService journals;
    @Autowired
    LedgerReports ledgers;
    @Autowired
    JournalDocuments jev;
    @Autowired
    AccountDetermination rules;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long accountant, chief, clerk, approver;
    UUID unit;
    String sfx, cash, income;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("Accountant");
        chief = fx.user("Chief Accountant");
        var controller = fx.user("Controller");
        clerk = fx.user("Source Clerk");
        approver = fx.user("Source Approver");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "PI" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1PI" + sfx, "ASSET", null, true, false, null);
        income = acct.account(controller, "4PI" + sfx, "INCOME", null, true, false, null);
        synchronized (PostingIntegrityIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
    }

    private PostingApi.PostingRequest receipt(String ref, String credit, LocalDate document, LocalDate date) {
        return new PostingApi.PostingRequest("cashmanagement", "TEST_RECEIPT", ref, "ISSUED", "test:" + ref, document, date, false, "Test receipt " + ref,
                List.of(new PostingApi.Line(cash, "OPERATING", unit, new BigDecimal("250.00"), null, null, null, null),
                        new PostingApi.Line(credit, "OPERATING", unit, null, new BigDecimal("250.00"), null, null, null)));
    }

    @Test
    void aRefusedPostingIsKeptAfterTheRollbackUntilResolvedWithANote() {
        var ref = "PX-" + sfx;
        var date = LocalDate.of(YEAR, 3, 10);
        assertThatThrownBy(() -> Actors.as(accountant, () -> tx.execute(s -> posting.post(receipt(ref, "9NOPE" + sfx, date, date)))))
                .isInstanceOf(DomainException.class);
        // the refused journal rolled back, its exception did not
        assertThat(jdbc.sql("SELECT COUNT(*) FROM acct.journal WHERE source_ref = :r").param("r", ref).query(Long.class).single()).isZero();
        var open = Actors.as(chief, () -> exceptions.list("OPEN", null, null));
        var mine = open.items().stream().filter(e -> ref.equals(e.sourceRef())).findFirst().orElseThrow();
        assertThat(mine.ruleCode()).isNotBlank();
        assertThat(mine.sourceType()).isEqualTo("TEST_RECEIPT");
        assertThat(mine.amount()).isEqualByComparingTo("250");
        assertThat(mine.postingDate()).isEqualTo(date);
        assertThat(mine.details()).contains("9NOPE" + sfx);
        assertThat(mine.user()).isEqualTo("Accountant");
        assertThat(open.open()).isPositive();
        assertThat(Actors.as(chief, () -> exceptions.csv("OPEN", null, null))).startsWith("Occurred (UTC),").contains(ref).contains("TEST_RECEIPT");

        // resolving takes a note, by someone who approves journals; once only
        assertThatThrownBy(() -> Actors.as(accountant, () -> exceptions.resolve(mine.id(), "fixed"))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> exceptions.resolve(mine.id(), " "))).isInstanceOf(Errors.RuleViolation.class);
        var resolved = Actors.as(chief, () -> exceptions.resolve(mine.id(), "Account code corrected in the source and posted again (test)"));
        assertThat(resolved.resolved()).isTrue();
        assertThat(resolved.resolvedBy()).isEqualTo("Chief Accountant");
        assertThat(resolved.resolvedAt()).isNotNull();
        assertThatThrownBy(() -> Actors.as(chief, () -> exceptions.resolve(mine.id(), "again"))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(chief, () -> exceptions.list("RESOLVED", null, null)).items()).extracting(PostingExceptions.ExceptionView::sourceRef).contains(ref);

        // evidence: the database refuses a delete or a second change
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM acct.posting_exception WHERE public_id = :id").param("id", mine.id()).update())
                .hasMessageContaining("kept");
        assertThatThrownBy(() -> jdbc.sql("UPDATE acct.posting_exception SET resolution_note = 'x' WHERE public_id = :id").param("id", mine.id()).update())
                .hasMessageContaining("resolving it once");
    }

    @Test
    void aMissingPostingRuleIsLoggedWhenAModuleLooksItUp() {
        var date = LocalDate.of(YEAR, 4, 1);
        var event = "TEST_EVENT_" + sfx;
        assertThatThrownBy(() -> Actors.as(accountant, () -> tx.execute(s -> rules.account(event, "SOMETHING", "OPERATING", null, date))))
                .isInstanceOf(DomainException.class);
        var logged = Actors.as(chief, () -> exceptions.list("OPEN", null, null)).items().stream()
                .filter(e -> e.details() != null && e.details().contains(event)).toList();
        assertThat(logged).singleElement().satisfies(e -> assertThat(e.ruleCode()).isEqualTo("NO_POSTING_RULE"));
    }

    @Test
    void aJournalFromAModuleCarriesItsSourceDocumentsPreparerAndApprover() {
        var ref = "PS-" + sfx;
        var document = LocalDate.of(YEAR, 5, 2);
        var date = LocalDate.of(YEAR, 5, 4);
        var preparedAt = Instant.parse(YEAR + "-05-02T01:15:00Z");
        var approvedAt = Instant.parse(YEAR + "-05-03T06:30:00Z");
        var posted = Actors.as(accountant, () -> tx.execute(s -> posting.post(receipt(ref, income, document, date).approvedBy(clerk, preparedAt, approver,
                approvedAt))));
        var j = Actors.as(chief, () -> journals.get(posted.journalId()));
        assertThat(j.sourcePreparedBy()).isEqualTo("Source Clerk");
        assertThat(j.sourcePreparedAt()).isEqualTo(preparedAt);
        assertThat(j.sourceApprovedBy()).isEqualTo("Source Approver");
        assertThat(j.sourceApprovedAt()).isEqualTo(approvedAt);

        // the JEV names them, the source approver standing in for the approver of an automatic journal
        Map<String, Object> printed = Actors.as(chief, () -> jev.data(JournalDocuments.JEV, posted.journalId().toString(), Map.of()));
        assertThat(printed.get("documentPreparedBy")).isEqualTo("Source Clerk");
        assertThat(printed.get("documentApprovedBy")).isEqualTo("Source Approver");
        assertThat(printed.get("documentApprovedOn").toString()).isNotBlank();

        // and so does the GL ad hoc data
        var rows = new ReportingTestSupport(ctx).adHoc(chief, "GL_LINES", List.of("journalNo", "documentPreparedBy", "documentApprovedBy", "approvedBy"), date,
                date);
        assertThat(rows).anySatisfy(r -> {
            assertThat(r.get(0)).isEqualTo(posted.journalNo());
            assertThat(r.get(1)).isEqualTo("Source Clerk");
            assertThat(r.get(2)).isEqualTo("Source Approver");
            assertThat(r.get(3)).isEqualTo("Source Approver");
        });

        // the general ledger shows the document date beside the posting date; a module's list finds the journal's number and time
        var gl = Actors.as(chief, () -> ledgers.generalLedger(cash, date, date, "OPERATING", unit));
        assertThat(gl.lines()).singleElement().satisfies(l -> {
            assertThat(l.postingDate()).isEqualTo(date);
            assertThat(l.documentDate()).isEqualTo(document);
        });
        var ref2 = posting.posted(List.of(posted.journalId(), UUID.randomUUID()));
        assertThat(ref2).containsOnlyKeys(posted.journalId());
        assertThat(ref2.get(posted.journalId()).journalNo()).isEqualTo(posted.journalNo());
        assertThat(ref2.get(posted.journalId()).postedAt()).isCloseTo(Instant.now(), org.assertj.core.api.Assertions.within(1, ChronoUnit.HOURS));
    }

    @Test
    void theRecoveryCheckFindsSourceDocumentsWithoutAPostedJournal() {
        var date = LocalDate.of(YEAR, 6, 1);
        var posted = Actors.as(accountant, () -> tx.execute(s -> posting.post(receipt("PR-" + sfx, income, date, date))));
        var module = new PostedSources() {
            @Override
            public String area() {
                return "Test module";
            }

            @Override
            public List<Source> finalised() {
                return List.of(PostedSources.of("Receipt PR-" + sfx, posted.journalId()), PostedSources.of("Receipt NJ-" + sfx, null),
                        PostedSources.of("Receipt LOST-" + sfx, UUID.randomUUID()));
            }
        };
        assertThat(AccountingChecks.unposted(jdbc, List.of(module))).containsExactly("Test module: Receipt NJ-" + sfx + " has no journal",
                "Test module: Receipt LOST-" + sfx + " names a journal that is not posted");
        // every module publishes its finalised documents; the check runs over them all without failing
        assertThat(ctx.getBeansOfType(PostedSources.class)).hasSizeGreaterThanOrEqualTo(9);
        assertThat(ctx.getBean("sourceDocumentsPosted", ph.gov.pcso.fas.shared.integrity.IntegrityCheck.class).run()).isNotNull();
    }
}
