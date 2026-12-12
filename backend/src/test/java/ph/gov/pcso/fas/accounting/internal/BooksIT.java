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
    @Autowired
    BookLedgers bookLedgers;
    @Autowired
    BookDocuments bookDocuments;

    /** A year of its own for the General Journal longer than the screen's 2,000 journals. */
    static final int BIG_YEAR = 2182;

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
        post("TEST", what + "-" + sfx, what, date, lines);
    }

    private void post(String sourceType, String ref, String what, LocalDate date, PostingApi.Line... lines) {
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest(module, sourceType, ref, "ISSUED", null, date, date,
                false, what, List.of(lines)))));
    }

    @SuppressWarnings("unchecked")
    private static List<java.util.Map<String, Object>> list(java.util.Map<String, Object> m, String key) {
        return (List<java.util.Map<String, Object>>) m.get(key);
    }

    private java.util.Map<String, Object> book(String type, String ref, java.util.Map<String, String> params) {
        return Actors.as(chief, () -> bookDocuments.data(type, ref, params));
    }

    private static BigDecimal amount(Object s) {
        return s == null || s.toString().isBlank() ? BigDecimal.ZERO : new BigDecimal(s.toString().replace(",", "").replace("(", "-").replace(")", ""));
    }

    /** The debits and credits of an account in a cash journal's recapitulation. */
    private static BigDecimal[] recap(BookLedgers.SpecialJournal j, String account) {
        return j.recap().stream().filter(r -> r.accountCode().equals(account)).findFirst()
                .map(r -> new BigDecimal[] {r.debit(), r.credit()}).orElse(new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
    }

    @Test
    void theCashJournalsTakeEachCashEntryAndAgreeWithTheCashAccounts() {
        // cash accounts are those of the COA chart's cash on hand (10101…) and cash in bank (10102…); these are this test's own
        var controller = new IdentityFixtures(ctx).user("Controller 2");
        new IdentityFixtures(ctx).activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        var onHand = acct.account(controller, "10101" + sfx, "ASSET", null, true, false, null);
        var bank = acct.account(controller, "10102" + sfx, "ASSET", null, true, false, null);
        var bank2 = acct.account(controller, "10102" + sfx + "B", "ASSET", null, true, false, null);
        var d = LocalDate.of(YEAR, 6, 10);
        post("CASH_RECEIPT", "OR-" + sfx, "Collection from a payor (OR-" + sfx + ")", d, line(onHand, parent, "300", null, null),
                line(revenue, parent, null, "280", null), line(expense, parent, null, "20", null));
        post("DEPOSIT", "DS-" + sfx, "Deposit DS-" + sfx, d.plusDays(1), line(bank, parent, "300", null, null), line(onHand, parent, null, "300", null));
        post("CHECK", "BANK1:00" + sfx, "Check 00" + sfx + " (BANK1) for DV DV-" + sfx + " · A supplier", d.plusDays(2),
                line(expense, parent, "120", null, null), line(bank, parent, null, "120", null));
        post("FUND_TRANSFER", "ADA-" + sfx, "ADA to a supplier", d.plusDays(3), line(expense, parent, "50", null, null), line(bank, parent, null, "50", null));
        post("TRANSFER", "BT-" + sfx, "Transfer between own bank accounts", d.plusDays(4), line(bank2, parent, "40", null, null),
                line(bank, parent, null, "40", null));
        var from = LocalDate.of(YEAR, 6, 1);
        var to = LocalDate.of(YEAR, 6, 30);
        var all = ph.gov.pcso.fas.organization.ReportingDimensions.Filter.ALL;
        var crj = Actors.as(chief, () -> bookLedgers.specialJournal(CashJournals.Book.CASH_RECEIPTS, from, to, "OPERATING", all));
        var cdj = Actors.as(chief, () -> bookLedgers.specialJournal(CashJournals.Book.CASH_DISBURSEMENTS, from, to, "OPERATING", all));
        var ckdj = Actors.as(chief, () -> bookLedgers.specialJournal(CashJournals.Book.CHECK_DISBURSEMENTS, from, to, "OPERATING", all));
        assertThat(crj.entries()).extracting(BookLedgers.Entry::reference).contains("OR-" + sfx, "DS-" + sfx);
        assertThat(ckdj.entries()).filteredOn(e -> ("00" + sfx).equals(e.checkNo())).singleElement().satisfies(e -> {
            assertThat(e.reference()).isEqualTo("DV-" + sfx); // the check's voucher
            assertThat(e.totalDebit()).isEqualByComparingTo("120");
        });
        assertThat(cdj.entries()).extracting(BookLedgers.Entry::reference).contains("ADA-" + sfx).doesNotContain("BT-" + sfx);
        assertThat(crj.entries()).extracting(BookLedgers.Entry::reference).doesNotContain("BT-" + sfx);
        // the form's columns: Dr cash-collecting officers, then the bank; Cr income, …, then cash-collecting officers (the deposit)
        assertThat(crj.debitColumns().get(0).accountCode()).isEqualTo(onHand);
        assertThat(crj.debitColumns().get(1).accountCode()).isEqualTo(bank);
        assertThat(crj.creditColumns().get(3).accountCode()).isEqualTo(onHand);
        // every book balances, and its debits and credits are those of the GL cash accounts, but for the transfer between
        // the entity's own bank accounts (a General Journal entry)
        for (var j : List.of(crj, cdj, ckdj)) {
            assertThat(j.totalDebit()).isEqualByComparingTo(j.totalCredit());
            assertThat(j.recap().stream().map(BookLedgers.Recap::debit).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(j.totalDebit());
        }
        for (var code : List.of(onHand, bank)) {
            var gl = Actors.as(chief, () -> ledgers.generalLedger(code, from, to, "OPERATING", null));
            var debit = recap(crj, code)[0].add(recap(cdj, code)[0]).add(recap(ckdj, code)[0]);
            var credit = recap(crj, code)[1].add(recap(cdj, code)[1]).add(recap(ckdj, code)[1]);
            var transfer = code.equals(bank) ? new BigDecimal("40") : BigDecimal.ZERO;
            assertThat(debit).as(code + " debits").isEqualByComparingTo(gl.totalDebit());
            assertThat(credit.add(transfer)).as(code + " credits").isEqualByComparingTo(gl.totalCredit());
        }
        // printed: columns, sundry, recapitulation and the totals; the General Journal of the other entries holds the transfer
        var printed = book("BOOK_CASH_RECEIPTS_JOURNAL", from + ":" + to, java.util.Map.of("fund", "OPERATING"));
        assertThat(printed.get("dTitle1").toString()).contains(onHand);
        var receipt = list(printed, "rows").stream().filter(r -> ("OR-" + sfx).equals(r.get("reference"))).findFirst().orElseThrow();
        assertThat(amount(receipt.get("d1"))).isEqualByComparingTo("300");
        var recapRows = list(printed, "recap");
        assertThat(amount(((java.util.Map<?, ?>) printed.get("recapTotal")).get("debit"))).isEqualByComparingTo(amount(printed.get("totalDebit")));
        assertThat(recapRows).anySatisfy(r -> assertThat(r.get("accountCode")).isEqualTo(revenue));
        var ck = book("BOOK_CHECK_DISBURSEMENTS_JOURNAL", from + ":" + to, java.util.Map.of());
        assertThat(list(ck, "rows")).anySatisfy(r -> {
            assertThat(r.get("checkFrom")).isEqualTo("00" + sfx);
            assertThat(r.get("reference")).isEqualTo("DV-" + sfx);
        });
        var others = book("BOOK_GENERAL_JOURNAL", from + ":" + to, java.util.Map.of("others", "true"));
        var refs = list(others, "rows").stream().map(r -> r.get("explanation")).toList();
        assertThat(refs).contains("Transfer between own bank accounts").doesNotContain("Deposit DS-" + sfx, "ADA to a supplier");
        var everything = book("BOOK_GENERAL_JOURNAL", from + ":" + to, java.util.Map.of());
        assertThat(list(everything, "rows").stream().map(r -> r.get("explanation")).toList()).contains("Deposit DS-" + sfx, "ADA to a supplier");
        // a month's footing row when the book spans months
        var twoMonths = book("BOOK_CASH_RECEIPTS_JOURNAL", LocalDate.of(YEAR, 5, 1) + ":" + to, java.util.Map.of());
        assertThat(list(twoMonths, "rows")).anySatisfy(r -> assertThat(r.get("officer")).isEqualTo("Total for June " + YEAR));
    }

    @Test
    void theSubsidiaryLedgerBookAddsUpToTheControlAccount() {
        var agent = "AG" + sfx;
        // a second agent: one ledger each, adding up to the control account
        post("second agent", LocalDate.of(YEAR, 2, 25), line(receivable, parent, "7", null, "AH" + sfx), line(revenue, parent, null, "7", null));
        var b = Actors.as(chief, () -> bookLedgers.subsidiaryLedger(null, receivable, null, LocalDate.of(YEAR, 2, 1), LocalDate.of(YEAR, 3, 31), "OPERATING",
                ph.gov.pcso.fas.organization.ReportingDimensions.Filter.ALL));
        assertThat(b.parties()).hasSize(2);
        assertThat(b.parties()).filteredOn(x -> agent.equals(x.ref())).singleElement().satisfies(x -> {
            assertThat(x.opening()).isEqualByComparingTo("0");
            assertThat(x.lines()).extracting(BookLedgers.LedgerLine::balance).usingElementComparator(BigDecimal::compareTo)
                    .containsExactly(new BigDecimal("150"), new BigDecimal("50"));
            assertThat(x.closing()).isEqualByComparingTo("50");
        });
        var gl = Actors.as(chief, () -> ledgers.generalLedger(receivable, LocalDate.of(YEAR, 2, 1), LocalDate.of(YEAR, 3, 31), "OPERATING", null));
        assertThat(b.closing()).isEqualByComparingTo(gl.closing()).isEqualByComparingTo("57");
        assertThat(b.controlClosing()).isEqualByComparingTo(gl.closing());
        // printed per party with the balance brought forward from the month before
        var printed = book("BOOK_SUBSIDIARY_LEDGER", YEAR + "-03-01:" + YEAR + "-03-31", java.util.Map.of("account", receivable));
        assertThat(printed.get("reconciled").toString()).contains("agree with the general ledger balance of " + receivable);
        assertThat(list(printed, "groups")).anySatisfy(g -> {
            assertThat(g.get("slCode").toString()).endsWith(agent);
            assertThat(g.get("opening")).isEqualTo("50.00");
            assertThat(g.get("closing")).isEqualTo("50.00");
        });
        var one = book("BOOK_SUBSIDIARY_LEDGER", YEAR + "-01-01:" + YEAR + "-12-31", java.util.Map.of("type", "AGENT", "subledgerRef", agent));
        assertThat(list(one, "groups")).singleElement().satisfies(g -> assertThat(list(g, "rows")).hasSize(3)); // brought forward + 2
        assertThatThrownBy(() -> book("BOOK_SUBSIDIARY_LEDGER", YEAR + "-01-01:" + YEAR + "-12-31", java.util.Map.of()))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void theGeneralLedgerBookPrintsAnAccountWithABalanceButNoEntriesInThePeriod() {
        // the receivable moved in February only; April's book still carries it, with its balance brought forward
        var april = YEAR + "-04-01:" + YEAR + "-04-30";
        assertThat(Actors.as(chief, () -> bookLedgers.ledgerAccounts(LocalDate.of(YEAR, 4, 1), LocalDate.of(YEAR, 4, 30), "OPERATING",
                ph.gov.pcso.fas.organization.ReportingDimensions.Filter.ALL))).contains(receivable, cash, revenue, expense); // income and expense carry the year to date
        var printed = book("BOOK_GENERAL_LEDGER", april, java.util.Map.of("fund", "OPERATING"));
        assertThat(list(printed, "groups")).anySatisfy(g -> {
            assertThat(g.get("accountCode")).isEqualTo(receivable);
            assertThat(g.get("opening")).isEqualTo("50.00");
            assertThat(list(g, "rows")).isEmpty();
            assertThat(g.get("closing")).isEqualTo("50.00");
        });
        assertThat(printed.get("truncated")).isEqualTo("");
    }

    /** Copies a posted journal {@code times} times (numbers suffixed -C1, -C2 …) with its lines, and adds them to the balances. */
    private void copies(UUID journal, int times) {
        var id = jdbc.sql("SELECT id FROM acct.journal WHERE public_id = :p").param("p", journal).query(Long.class).single();
        var no = jdbc.sql("SELECT journal_no FROM acct.journal WHERE id = :id").param("id", id).query(String.class).single();
        java.util.function.Function<String, List<String>> columns = table -> jdbc.sql("""
                SELECT c.name FROM sys.columns c WHERE c.object_id = OBJECT_ID(:t) AND c.is_identity = 0 ORDER BY c.column_id""")
                .param("t", table).query(String.class).list();
        var jc = columns.apply("acct.journal");
        var select = jc.stream().map(c -> switch (c) {
            case "public_id" -> "NEWID()";
            case "journal_no" -> "CONCAT(j.journal_no, '-C', n.n)";
            case "idempotency_key", "workflow_instance_id" -> "NULL";
            default -> "j." + c;
        }).toList();
        tx.execute(s -> {
            jdbc.sql("""
                    WITH n AS (SELECT TOP (%d) ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS n FROM sys.all_columns a CROSS JOIN sys.all_columns b)
                    INSERT INTO acct.journal (%s) SELECT %s FROM acct.journal j CROSS JOIN n WHERE j.id = :id
                    """.formatted(times, String.join(", ", jc), String.join(", ", select))).param("id", id).update();
            var lc = columns.apply("acct.journal_line").stream().filter(c -> !c.equals("journal_id")).toList();
            jdbc.sql("""
                    INSERT INTO acct.journal_line (journal_id, %s) SELECT c.id, %s FROM acct.journal c JOIN acct.journal_line l ON l.journal_id = :id
                    WHERE c.journal_no LIKE :like
                    """.formatted(String.join(", ", lc), lc.stream().map(c -> "l." + c).collect(java.util.stream.Collectors.joining(", "))))
                    .param("id", id).param("like", no + "-C%").update();
            jdbc.sql("""
                    UPDATE b SET b.debit_total = b.debit_total + l.debit * :t, b.credit_total = b.credit_total + l.credit * :t
                    FROM acct.gl_balance b JOIN acct.journal_line l ON l.account_id = b.account_id AND l.fund_code = b.fund_code
                      AND l.org_unit_id = b.org_unit_id JOIN acct.journal j ON j.id = l.journal_id AND j.period_id = b.period_id
                    WHERE l.journal_id = :id""").param("id", id).param("t", times).update();
            return null;
        });
    }

    @Test
    void theGeneralJournalBookHoldsEveryJournalBeyondTheScreensLimit() {
        synchronized (BooksIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", BIG_YEAR).query(Long.class).single() == 0) {
                var acct = new AccountingFixtures(ctx);
                acct.year(chief, BIG_YEAR);
                acct.openYear(chief, BIG_YEAR);
            }
        }
        var day = LocalDate.of(BIG_YEAR, 1, 15);
        var n = 2_050;
        // one journal posted, then copied as posted journals with their lines and balances (posting 2,050 one by one takes minutes)
        var first = Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest(module, "TEST", "big-" + sfx, "ISSUED", null, day, day,
                false, "entry", List.of(line(cash, parent, "1", null, null), line(revenue, parent, null, "1", null))))));
        copies(first.journalId(), n - 1);
        var screen = Actors.as(chief, () -> books.generalJournal(day, day, null, null, module));
        assertThat(screen.truncated()).isTrue();
        assertThat(screen.entries()).hasSize(2_000);
        var printed = book("BOOK_GENERAL_JOURNAL", day + ":" + day, java.util.Map.of());
        assertThat(printed.get("count")).isEqualTo(String.valueOf(n));
        assertThat(list(printed, "rows")).hasSize(2 * n);
        assertThat(amount(printed.get("totalDebit"))).isEqualByComparingTo(String.valueOf(n));
        assertThat(printed.get("truncated")).isEqualTo("");
        var count = new int[1];
        Actors.as(chief, () -> {
            books.eachJournal(day, day, null, null, 7, e -> ++count[0] < 10); // stops when asked
            return null;
        });
        assertThat(count[0]).isEqualTo(10);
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
