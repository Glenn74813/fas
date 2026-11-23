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
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Books and ledgers on SQL Server (MP-5.6-03, 5.6-05, 5.6-14, 5.6-16, 5.6-19): the General Journal, a subsidiary ledger
 * that agrees with its control account, the monthly trend of an account, and a cost centre's trial balance with the
 * offices below it. A year far in the future keeps the figures apart from other tests; all data is synthetic.
 */
@Tag("MP-5.6-03")
@Tag("MP-5.6-05")
@Tag("MP-5.6-19")
class BooksIT extends SqlServerIntegrationTest {

    static final int YEAR = 2196;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalReports books;
    @Autowired
    LedgerReports ledgers;
    @Autowired
    PeriodService periods;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief, viewer;
    String sfx, cash, receivable, revenue, expense, module;
    UUID parent, child;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        viewer = fx.user("No Reports");
        var acct = new AccountingFixtures(ctx);
        synchronized (BooksIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        module = "books-it-" + sfx;
        var org = new OrgFixtures(ctx);
        parent = org.unit(chief, "BP" + sfx, AccountingFixtures.EPOCH);
        child = org.child(chief, "BC" + sfx, parent, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1BK" + sfx, "ASSET", null, true, false, null);
        receivable = acct.account(controller, "1BR" + sfx, "ASSET", null, true, true, "AGENT");
        revenue = acct.account(controller, "4BK" + sfx, "INCOME", null, true, false, null);
        expense = acct.account(controller, "5BK" + sfx, "EXPENSE", null, true, false, null);
        var agent = "AG" + sfx;
        post("sale", LocalDate.of(YEAR, 2, 3), line(cash, parent, "500", null, null), line(revenue, parent, null, "500", null));
        post("credit sale", LocalDate.of(YEAR, 2, 5), line(receivable, parent, "150", null, agent), line(revenue, parent, null, "150", null));
        post("collection", LocalDate.of(YEAR, 2, 20), line(cash, parent, "100", null, null), line(receivable, parent, null, "100", agent));
        post("supplies", LocalDate.of(YEAR, 3, 4), line(expense, child, "200", null, null), line(cash, child, null, "200", null));
    }

    private PostingApi.Line line(String account, UUID unit, String debit, String credit, String agent) {
        return new PostingApi.Line(account, "OPERATING", unit, debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit),
                null, agent == null ? null : "AGENT", agent);
    }

    private void post(String what, LocalDate date, PostingApi.Line... lines) {
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest(module, "TEST", what + "-" + sfx, "ISSUED", null, date, date,
                false, what, List.of(lines)))));
    }

    private UUID period(int no) {
        return Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == YEAR).findFirst().orElseThrow().periods().stream()
                .filter(p -> p.periodNo() == no).findFirst().orElseThrow().id();
    }

    @Test
    void theGeneralJournalListsEachPostedJournalWithItsLines() {
        var gj = Actors.as(chief, () -> books.generalJournal(LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 12, 31), "OPERATING", null, module));
        assertThat(gj.entries()).hasSize(4);
        assertThat(gj.entries()).extracting(JournalReports.JournalEntryRow::description).containsExactly("sale", "credit sale", "collection", "supplies");
        assertThat(gj.entries()).allSatisfy(e -> {
            assertThat(e.lines()).hasSize(2);
            assertThat(e.totalDebit()).isEqualByComparingTo(e.totalCredit());
            assertThat(e.journalNo()).isNotBlank();
        });
        assertThat(gj.totalDebit()).isEqualByComparingTo("950");
        assertThat(gj.entries().get(1).lines()).anySatisfy(l -> {
            assertThat(l.subledgerType()).isEqualTo("AGENT");
            assertThat(l.subledgerRef()).isEqualTo("AG" + sfx);
        });
        assertThat(Actors.as(chief, () -> books.generalJournal(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), null, null, module)).entries())
                .singleElement().satisfies(e -> assertThat(e.description()).isEqualTo("supplies"));
        assertThatThrownBy(() -> Actors.as(chief, () -> books.generalJournal(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 2, 1), null, null, null)))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(viewer, () -> books.generalJournal(LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 1, 2), null, null, null)))
                .isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void aSubsidiaryLedgerAgreesWithItsControlAccount() {
        var agent = "AG" + sfx;
        var summary = Actors.as(chief, () -> books.subsidiaryLedger("agent", receivable, LocalDate.of(YEAR, 2, 1), LocalDate.of(YEAR, 2, 28), "OPERATING"));
        assertThat(summary.rows()).singleElement().satisfies(r -> {
            assertThat(r.subledgerRef()).isEqualTo(agent);
            assertThat(r.opening()).isEqualByComparingTo("0");
            assertThat(r.debit()).isEqualByComparingTo("150");
            assertThat(r.credit()).isEqualByComparingTo("100");
            assertThat(r.closing()).isEqualByComparingTo("50");
        });
        var gl = Actors.as(chief, () -> ledgers.generalLedger(receivable, LocalDate.of(YEAR, 2, 1), LocalDate.of(YEAR, 2, 28), "OPERATING", null));
        assertThat(summary.closing()).isEqualByComparingTo(gl.closing()); // the subledger total is the control account

        // from March, February's movement is the opening balance
        var march = Actors.as(chief, () -> books.subsidiaryLedger("AGENT", receivable, LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), null));
        assertThat(march.rows()).singleElement().satisfies(r -> assertThat(r.opening()).isEqualByComparingTo("50"));

        var detail = Actors.as(chief, () -> books.subsidiaryLedgerDetail("AGENT", agent, receivable, LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 12, 31), null));
        assertThat(detail.lines()).extracting(JournalReports.SubledgerLine::balance).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("150"), new BigDecimal("50"));
        assertThat(Actors.as(chief, () -> books.subledgerTypes())).contains("AGENT");
    }

    @Test
    void theTrendShowsEachMonthsMovementAndTheCumulativeBalance() {
        var trend = Actors.as(chief, () -> books.trend(YEAR, "OPERATING", cash));
        assertThat(trend.periods()).hasSizeGreaterThanOrEqualTo(12);
        assertThat(trend.rows()).singleElement().satisfies(r -> {
            assertThat(r.accountCode()).isEqualTo(cash);
            assertThat(r.opening()).isEqualByComparingTo("0");
            assertThat(r.activity().get(1)).isEqualByComparingTo("600"); // February: 500 sale + 100 collection
            assertThat(r.activity().get(2)).isEqualByComparingTo("-200");
            assertThat(r.closing().get(1)).isEqualByComparingTo("600");
            assertThat(r.closing().get(11)).isEqualByComparingTo("400");
        });
        assertThatThrownBy(() -> Actors.as(chief, () -> books.trend(YEAR, null, "NO-SUCH-" + sfx))).isInstanceOf(Errors.NotFound.class);
    }

    @Test
    void aCostCentreTrialBalanceCanIncludeTheOfficesBelowIt() {
        var march = period(3);
        var own = Actors.as(chief, () -> ledgers.trialBalance(march, "OPERATING", parent, false));
        assertThat(own.rows()).noneSatisfy(r -> assertThat(r.accountCode()).isEqualTo(expense)); // posted at the child office
        var all = Actors.as(chief, () -> ledgers.trialBalance(march, "OPERATING", parent, true));
        assertThat(all.rows()).anySatisfy(r -> {
            assertThat(r.accountCode()).isEqualTo(expense);
            assertThat(r.closing()).isEqualByComparingTo("200");
        });
        assertThat(all.rows()).anySatisfy(r -> {
            assertThat(r.accountCode()).isEqualTo(cash);
            assertThat(r.closing()).isEqualByComparingTo("400"); // 600 at the parent, less 200 paid by the child
        });
        assertThat(all.balanced()).isTrue();
    }
}
