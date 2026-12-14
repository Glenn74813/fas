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
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Branch-scoped access in accounting (Inc 163; TOR 1.6, 2.1.6, 10.1.5, 27.2.10; F-security-model tests
 * SEC-XBRANCH-ACCT-*): a Cebu branch accountant sees and reports on the journals of Cebu and its satellite office only,
 * another branch's journal is not found, and head office sees every office. FY 2176 belongs to this test.
 */
@Tag("TOR-1.6")
@Tag("TOR-2.1.6")
@Tag("TOR-27.2.10")
class BranchJournalScopeIT extends SqlServerIntegrationTest {

    static final int YEAR = 2176;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    LedgerReports ledger;
    @Autowired
    PostingApi posting;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    final String sfx = Long.toString(System.nanoTime() % 1_000_000);
    final LocalDate date = LocalDate.of(YEAR, 4, 10);
    long chief, headOffice, cebuUser;
    UUID cebu, cebuSatellite, davao, cebuJournal, satelliteJournal, davaoJournal;
    String cebuCash, cebuSales, davaoCash, davaoSales;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (BranchJournalScopeIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var org = new OrgFixtures(ctx);
        var ho = org.typed(chief, "XH" + sfx, "HEAD_OFFICE", null, AccountingFixtures.EPOCH);
        cebu = org.typed(chief, "XC" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        cebuSatellite = org.typed(chief, "XS" + sfx, "SATELLITE_OFFICE", cebu, AccountingFixtures.EPOCH);
        davao = org.typed(chief, "XD" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        cebuCash = acct.account(controller, "1XC" + sfx, "ASSET", null, true, false, null);
        cebuSales = acct.account(controller, "4XC" + sfx, "INCOME", null, true, false, null);
        davaoCash = acct.account(controller, "1XD" + sfx, "ASSET", null, true, false, null);
        davaoSales = acct.account(controller, "4XD" + sfx, "INCOME", null, true, false, null);
        cebuJournal = post(cebu, cebuCash, cebuSales, "1000");
        satelliteJournal = post(cebuSatellite, cebuCash, cebuSales, "250");
        davaoJournal = post(davao, davaoCash, davaoSales, "700");

        headOffice = fx.user("Head Office Accountant");
        fx.activeGrant(headOffice, "ACCOUNTANT");
        cebuUser = fx.user("Cebu Branch Accountant");
        fx.activeGrant(cebuUser, "ACCOUNTANT", scopes.idOf(cebu).orElseThrow(), true);
    }

    private UUID post(UUID unit, String debit, String credit, String amount) {
        var a = new BigDecimal(amount);
        return Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("branch-scope-it", "TEST", unit + "-" + sfx, "ISSUED",
                null, date, date, false, "branch scope test", List.of(
                        new PostingApi.Line(debit, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(credit, "OPERATING", unit, null, a, null, null, null)))))).journalId();
    }

    private List<UUID> found(long user) {
        return Actors.as(user, () -> journals.search(new JournalService.SearchFilter(null, null, "branch-scope-it", date, date, null, null, null,
                null, null, null, null, null, null, null))).stream().map(JournalService.JournalSummary::id)
                .filter(id -> List.of(cebuJournal, satelliteJournal, davaoJournal).contains(id)).toList();
    }

    /** SEC-XBRANCH-ACCT-01: the journal inquiry lists the user's offices only. */
    @Test
    void aBranchAccountantFindsTheBranchsJournalsOnly() {
        assertThat(found(cebuUser)).containsExactlyInAnyOrder(cebuJournal, satelliteJournal);
        assertThat(found(headOffice)).containsExactlyInAnyOrder(cebuJournal, satelliteJournal, davaoJournal);
    }

    /** SEC-XBRANCH-ACCT-02: another branch's journal is not found (not merely forbidden); the branch's own opens. */
    @Test
    void anotherBranchsJournalIsNotFound() {
        assertThat(Actors.as(cebuUser, () -> journals.get(satelliteJournal)).id()).isEqualTo(satelliteJournal);
        assertThatThrownBy(() -> Actors.as(cebuUser, () -> journals.get(davaoJournal))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(headOffice, () -> journals.get(davaoJournal)).id()).isEqualTo(davaoJournal);
    }

    /** SEC-XBRANCH-ACCT-03: the trial balance of a branch user holds the branch's lines; head office's holds every office. */
    @Test
    void theTrialBalanceOfABranchHoldsTheBranchsLinesOnly() {
        var period = jdbc.sql("""
                SELECT p.public_id FROM acct.accounting_period p JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                WHERE y.year_no = :y AND :d BETWEEN p.start_date AND p.end_date AND p.kind = 'REGULAR'""")
                .param("y", YEAR).param("d", date).query(UUID.class).single();
        var branch = Actors.as(cebuUser, () -> ledger.trialBalance(period, "OPERATING", null));
        var codes = branch.rows().stream().map(LedgerReports.TrialBalanceRow::accountCode).toList();
        assertThat(codes).contains(cebuCash, cebuSales).doesNotContain(davaoCash, davaoSales);
        assertThat(branch.rows().stream().filter(r -> r.accountCode().equals(cebuCash)).findFirst().orElseThrow().closing())
                .isEqualByComparingTo("1250");
        var all = Actors.as(headOffice, () -> ledger.trialBalance(period, "OPERATING", null));
        assertThat(all.rows().stream().map(LedgerReports.TrialBalanceRow::accountCode).toList()).contains(cebuCash, davaoCash);
    }

    /** SEC-XBRANCH-ACCT-04: a branch accountant cannot prepare a journal for another branch, but can for their own. */
    @Test
    void aBranchAccountantPreparesJournalsForTheBranchOnly() {
        var a = new BigDecimal("50.00");
        assertThatThrownBy(() -> Actors.as(cebuUser, () -> journals.create(new JournalService.JournalInput(date, date, false, "Davao entry", null,
                List.of(new JournalService.LineInput(davaoCash, "OPERATING", davao, null, a, null, null, null),
                        new JournalService.LineInput(davaoSales, "OPERATING", davao, null, null, a, null, null))))))
                .isInstanceOf(Errors.Forbidden.class);
        var own = Actors.as(cebuUser, () -> journals.create(new JournalService.JournalInput(date, date, false, "Cebu entry", null,
                List.of(new JournalService.LineInput(cebuCash, "OPERATING", cebu, null, a, null, null, null),
                        new JournalService.LineInput(cebuSales, "OPERATING", cebuSatellite, null, null, a, null, null)))));
        assertThat(own.id()).isNotNull();
    }
}
