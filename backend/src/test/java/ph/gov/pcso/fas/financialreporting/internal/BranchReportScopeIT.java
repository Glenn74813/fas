package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Branch-scoped access in financial reporting (Inc 163; TOR 1.6, 10.1.5, 27.2.10; F-security-model tests
 * SEC-XBRANCH-RPT-*): a branch user's statements and drill-downs cover the branch's offices only; asking for another
 * branch gives nothing, its journals are not found, and head office reports on every office. FY 2178 belongs to this test.
 */
@Tag("TOR-1.6")
@Tag("TOR-10.1.5")
@Tag("TOR-27.2.10")
class BranchReportScopeIT extends SqlServerIntegrationTest {

    static final int YEAR = 2178;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    StatementService statements;
    @Autowired
    ReportDrilldown drilldown;
    @Autowired
    PostingApi posting;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    final String sfx = Long.toString(System.nanoTime() % 1_000_000);
    final LocalDate date = LocalDate.of(YEAR, 5, 12);
    long chief, headOffice, cebuUser;
    long cebuId, satelliteId, davaoId;
    UUID cebuJournal, davaoJournal;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (BranchReportScopeIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var org = new OrgFixtures(ctx);
        var ho = org.typed(chief, "ZH" + sfx, "HEAD_OFFICE", null, AccountingFixtures.EPOCH);
        var cebu = org.typed(chief, "ZC" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        var satellite = org.typed(chief, "ZS" + sfx, "SATELLITE_OFFICE", cebu, AccountingFixtures.EPOCH);
        var davao = org.typed(chief, "ZD" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        cebuId = scopes.idOf(cebu).orElseThrow();
        satelliteId = scopes.idOf(satellite).orElseThrow();
        davaoId = scopes.idOf(davao).orElseThrow();
        var cash = acct.account(controller, "1ZR" + sfx, "ASSET", null, true, false, null);
        var sales = acct.account(controller, "4ZR" + sfx, "INCOME", null, true, false, null);
        cebuJournal = post(cebu, cash, sales);
        davaoJournal = post(davao, cash, sales);

        headOffice = fx.user("Head Office Accountant");
        fx.activeGrant(headOffice, "ACCOUNTANT");
        cebuUser = fx.user("Cebu Branch Accountant");
        fx.activeGrant(cebuUser, "ACCOUNTANT", cebuId, true);
    }

    private UUID post(UUID unit, String debit, String credit) {
        var a = new BigDecimal("300.00");
        return Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("branch-report-it", "TEST", unit + "-" + sfx,
                "ISSUED", null, date, date, false, "branch report test", List.of(
                        new PostingApi.Line(debit, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(credit, "OPERATING", unit, null, a, null, null, null)))))).journalId();
    }

    /** SEC-XBRANCH-RPT-01: a statement for "all offices" by a branch user covers the branch and its satellite only. */
    @Test
    void aBranchsStatementsCoverItsOwnOffices() {
        var all = Actors.as(cebuUser, () -> statements.narrow(null, "OPERATING"));
        assertThat(all.orgUnitIds()).containsExactlyInAnyOrder(cebuId, satelliteId);
        var asked = Actors.as(cebuUser, () -> statements.narrow(Set.of(cebuId, davaoId), "OPERATING"));
        assertThat(asked.orgUnitIds()).containsExactly(cebuId);
        assertThat(Actors.as(cebuUser, () -> statements.narrow(Set.of(davaoId), "OPERATING")).orgUnitIds()).isEmpty();
        assertThat(Actors.as(headOffice, () -> statements.narrow(null, "OPERATING")).orgUnitIds()).as("head office: every office").isNull();
    }

    /** SEC-XBRANCH-RPT-02: drilling from a report into another branch's journal finds nothing. */
    @Test
    void drillingIntoAnotherBranchsJournalIsNotFound() {
        Actors.as(cebuUser, () -> drilldown.sourcesOfJournal(cebuJournal));
        assertThatThrownBy(() -> Actors.as(cebuUser, () -> drilldown.sourcesOfJournal(davaoJournal))).isInstanceOf(Errors.NotFound.class);
        Actors.as(headOffice, () -> drilldown.sourcesOfJournal(davaoJournal));
    }
}
