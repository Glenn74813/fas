package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The general ledger and trial balance by a reporting dimension (TOR 1.2, 1.4): an office placed under a sector only from
 * mid-year counts in an earlier report "as the structure stood" but in every report "as it stands now". Synthetic data.
 */
class DimensionReportsIT extends SqlServerIntegrationTest {

    /** A past fiscal year no other test uses: the office is placed from July of it, before today, so "now" includes it. */
    static final int YEAR = 2012;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    LedgerReports ledgers;
    @Autowired
    PeriodService periods;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JournalReports books;
    @Autowired
    VarianceReport variance;
    @Autowired
    JournalService journals;

    @Test
    void reportsGroupOfficesAsTheStructureStoodOrAsItStandsNow() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var acct = new AccountingFixtures(ctx);
        synchronized (DimensionReportsIT.class) {
            if (Actors.as(chief, () -> periods.list()).stream().noneMatch(y -> y.yearNo() == YEAR)) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var org = new OrgFixtures(ctx);
        var sector = org.typed(admin, "SX" + sfx, "SECTOR", null, AccountingFixtures.EPOCH);
        var early = org.typed(admin, "EA" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        var late = org.typed(admin, "LA" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        org.place(ctx, admin, early, "SECTOR", sector, "Office order (test)", AccountingFixtures.EPOCH);
        org.place(ctx, admin, late, "SECTOR", sector, "Office order from July (test)", LocalDate.of(YEAR, 7, 1));
        var cash = acct.account(controller, "1DR" + sfx, "ASSET", null, true, false, null);
        var revenue = acct.account(controller, "4DR" + sfx, "INCOME", null, true, false, null);
        post(chief, "A-" + sfx, early, cash, revenue, "500.00");
        post(chief, "B-" + sfx, late, cash, revenue, "300.00");

        var from = LocalDate.of(YEAR, 3, 1);
        var to = LocalDate.of(YEAR, 3, 31);
        var stood = Actors.as(chief, () -> ledgers.generalLedger(cash, from, to, "OPERATING", null,
                new ReportingDimensions.By(sector, ReportingDimensions.AS_OF_REPORT_DATE)));
        assertThat(stood.lines()).extracting(LedgerReports.LedgerLine::orgUnitCode).containsExactly("EA" + sfx);
        assertThat(stood.closing()).isEqualByComparingTo("500.00");
        assertThat(stood.coverage()).contains("SX" + sfx).contains("March 31, " + YEAR);

        var now = Actors.as(chief, () -> ledgers.generalLedger(cash, from, to, "OPERATING", null,
                new ReportingDimensions.By(sector, ReportingDimensions.AS_OF_CURRENT)));
        assertThat(now.lines()).extracting(LedgerReports.LedgerLine::orgUnitCode).containsExactlyInAnyOrder("EA" + sfx, "LA" + sfx);
        assertThat(now.closing()).isEqualByComparingTo("800.00");
        assertThat(now.coverage()).contains("stands now");

        var all = Actors.as(chief, () -> ledgers.generalLedger(cash, from, to, "OPERATING", null));
        assertThat(all.coverage()).isEmpty();

        // the trial balance of March, as the structure stood at the end of the period
        var march = Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == YEAR).findFirst().orElseThrow().periods().stream()
                .filter(p -> p.periodNo() == 3).findFirst().orElseThrow().id();
        var tb = Actors.as(chief, () -> ledgers.trialBalance(march, "OPERATING", null, false, sector, ReportingDimensions.AS_OF_REPORT_DATE));
        assertThat(tb.rows()).filteredOn(r -> r.accountCode().equals(cash)).singleElement()
                .satisfies(r -> assertThat(r.closing()).isEqualByComparingTo("500.00"));
        var tbNow = Actors.as(chief, () -> ledgers.trialBalance(march, "OPERATING", null, false, sector, ReportingDimensions.AS_OF_CURRENT));
        assertThat(tbNow.rows()).filteredOn(r -> r.accountCode().equals(cash)).singleElement()
                .satisfies(r -> assertThat(r.closing()).isEqualByComparingTo("800.00"));
        assertThat(tbNow.balanced()).isTrue();
    }

    /**
     * The books and the journal inquiry by a reporting dimension (TOR 2.1.6), the journal inquiry's filters (TOR 2.1.2-2.1.8),
     * and the general ledger report's trail (TOR 2.1.7): the source document's preparer and approver and their times.
     */
    @Test
    void booksJournalInquiryAndTrailByDimension() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var preparer = fx.user("Clerk Preparer " + sfx);
        var approver = fx.user("Division Approver " + sfx);
        var acct = new AccountingFixtures(ctx);
        synchronized (DimensionReportsIT.class) {
            if (Actors.as(chief, () -> periods.list()).stream().noneMatch(y -> y.yearNo() == YEAR)) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var org = new OrgFixtures(ctx);
        var sector = org.typed(admin, "SY" + sfx, "SECTOR", null, AccountingFixtures.EPOCH);
        var early = org.typed(admin, "EB" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        var late = org.typed(admin, "LB" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        org.place(ctx, admin, early, "SECTOR", sector, "Office order (test)", AccountingFixtures.EPOCH);
        org.place(ctx, admin, late, "SECTOR", sector, "Office order from July (test)", LocalDate.of(YEAR, 7, 1));
        var payable = acct.account(controller, "2DS" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var expense = acct.account(controller, "5DS" + sfx, "EXPENSE", null, true, false, null);
        var prepared = java.time.Instant.parse(YEAR + "-03-09T01:30:00Z");
        var approved = java.time.Instant.parse(YEAR + "-03-12T06:15:00Z");
        for (var x : List.of(new Object[] {"A", early, "400.00", 10}, new Object[] {"B", late, "250.00", 14})) {
            var a = new BigDecimal((String) x[2]);
            var unit = (UUID) x[1];
            var docDate = LocalDate.of(YEAR, 3, (Integer) x[3]);
            var date = LocalDate.of(YEAR, 3, 15);
            Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("dimension-it", "TEST", x[0] + "-BK-" + sfx, "ISSUED", null,
                    docDate, date, false, "Supplies bought (test) " + sfx, List.of(new PostingApi.Line(expense, "OPERATING", unit, a, null, null, null, null),
                            new PostingApi.Line(payable, "OPERATING", unit, null, a, null, "SUPPLIER", "SUP-" + sfx)))
                    .approvedBy(preparer, prepared, approver, approved))));
        }
        var from = LocalDate.of(YEAR, 3, 1);
        var to = LocalDate.of(YEAR, 3, 31);
        var stood = new ReportingDimensions.By(sector, ReportingDimensions.AS_OF_REPORT_DATE);
        var now = new ReportingDimensions.By(sector, ReportingDimensions.AS_OF_CURRENT);

        // the General Journal: only the journal of the office under the sector on March 31, the heading naming it
        var gj = Actors.as(chief, () -> books.generalJournal(from, to, "OPERATING", null, "dimension-it", stood));
        assertThat(gj.entries()).extracting(JournalReports.JournalEntryRow::sourceRef).containsExactly("A-BK-" + sfx);
        assertThat(gj.entries().get(0).lines()).extracting(JournalReports.JournalLineRow::orgUnitName).doesNotContainNull();
        assertThat(gj.coverage()).contains("SY" + sfx).contains("March 31, " + YEAR);
        assertThat(Actors.as(chief, () -> books.generalJournal(from, to, "OPERATING", null, "dimension-it", now)).entries())
                .extracting(JournalReports.JournalEntryRow::sourceRef).contains("A-BK-" + sfx, "B-BK-" + sfx);

        // the subsidiary ledger and one party's detail
        var sl = Actors.as(chief, () -> books.subsidiaryLedger("SUPPLIER", payable, from, to, "OPERATING", stood));
        assertThat(sl.closing()).isEqualByComparingTo("-400.00");
        assertThat(sl.accountName()).isEqualTo(payable + " test account");
        assertThat(sl.coverage()).isNotEmpty();
        assertThat(Actors.as(chief, () -> books.subsidiaryLedger("SUPPLIER", payable, from, to, "OPERATING", now)).closing()).isEqualByComparingTo("-650.00");
        var detail = Actors.as(chief, () -> books.subsidiaryLedgerDetail("SUPPLIER", "SUP-" + sfx, payable, from, to, "OPERATING", stood));
        assertThat(detail.lines()).singleElement().satisfies(l -> {
            assertThat(l.accountName()).isEqualTo(payable + " test account");
            assertThat(l.orgUnitCode()).isEqualTo("EB" + sfx);
            assertThat(l.documentDate()).isEqualTo(LocalDate.of(YEAR, 3, 10));
        });

        // the account trend (offices as the structure stood at the year end: both) and the variance report (March 31: one)
        var trend = Actors.as(chief, () -> books.trend(YEAR, "OPERATING", expense, stood));
        assertThat(trend.rows()).singleElement().satisfies(r -> assertThat(r.activity().get(2)).isEqualByComparingTo("650.00"));
        assertThat(trend.coverage()).contains("December 31, " + YEAR);
        var v = Actors.as(chief, () -> variance.run(new VarianceReport.Query(from, to, "PRIOR_YEAR", null, null, "ACTIVITY", "OPERATING", expense, null,
                null, null, false, stood)));
        assertThat(v.rows()).singleElement().satisfies(r -> assertThat(r.current()).isEqualByComparingTo("400.00"));
        assertThat(v.coverage()).isNotEmpty();

        // the general ledger report's trail
        var gl = Actors.as(chief, () -> ledgers.generalLedger(expense, from, to, "OPERATING", null, now));
        assertThat(gl.lines()).hasSize(2).allSatisfy(l -> {
            assertThat(l.preparedBy()).isEqualTo("Clerk Preparer " + sfx);
            assertThat(l.preparedAt()).isEqualTo(prepared);
            assertThat(l.approvedBy()).isEqualTo("Division Approver " + sfx);
            assertThat(l.approvedAt()).isEqualTo(approved);
            assertThat(l.postedAt()).isNotNull();
            assertThat(l.sourceModule()).isEqualTo("dimension-it");
            assertThat(l.sourceRef()).endsWith("-BK-" + sfx);
            assertThat(l.orgUnitName()).isNotBlank();
        });

        // the journal inquiry's filters and trail columns
        java.util.function.Function<JournalService.SearchFilter, List<String>> refs = f -> Actors.as(chief, () -> journals.search(f)).stream()
                .map(JournalService.JournalSummary::description).toList();
        var text = "Supplies bought (test) " + sfx;
        assertThat(refs.apply(filter(text, null, null, null, null, null, null, null, null, null))).hasSize(2);
        assertThat(refs.apply(filter(text, null, sector, ReportingDimensions.AS_OF_REPORT_DATE, to, null, null, null, null, null))).hasSize(1);
        assertThat(refs.apply(filter(text, null, sector, ReportingDimensions.AS_OF_CURRENT, to, null, null, null, null, null))).hasSize(2);
        assertThat(refs.apply(filter(text, late, null, null, null, null, null, null, null, null))).hasSize(1);
        assertThat(refs.apply(filter(text, null, null, null, null, "OPERATING", "dimension-it", null, null, null))).hasSize(2);
        assertThat(refs.apply(filter(text, null, null, null, null, "CHARITY", null, null, null, null))).isEmpty();
        assertThat(refs.apply(filter(text, null, null, null, null, null, "accounting", null, null, null))).isEmpty();
        assertThat(refs.apply(filter(text, null, null, null, null, null, null, "Preparer " + sfx, null, null))).hasSize(2);
        assertThat(refs.apply(filter(text, null, null, null, null, null, null, "Nobody " + sfx, null, null))).isEmpty();
        assertThat(refs.apply(filter(text, null, null, null, null, null, null, null, "Approver " + sfx, null))).hasSize(2);
        assertThat(refs.apply(filter(text, null, null, null, null, null, null, null, null, LocalDate.of(YEAR, 3, 12)))).hasSize(1);
        var row = Actors.as(chief, () -> journals.search(filter(text, early, null, null, null, null, null, null, null, null))).get(0);
        assertThat(row.documentDate()).isEqualTo(LocalDate.of(YEAR, 3, 10));
        assertThat(row.preparedBy()).isEqualTo("Clerk Preparer " + sfx);
        assertThat(row.approvedBy()).isEqualTo("Division Approver " + sfx);
        assertThat(row.approvedAt()).isEqualTo(approved);
        assertThat(row.postedAt()).isNotNull();
    }

    /** A search by journal text and the given filters; {@code documentFrom} limits document dates from that day. */
    private static JournalService.SearchFilter filter(String text, UUID office, UUID dimension, String basis, LocalDate to, String fund, String module,
            String preparer, String approver, LocalDate documentFrom) {
        return new JournalService.SearchFilter(null, null, module, null, to, text, null, fund, office, dimension, basis, preparer, approver,
                documentFrom, null);
    }

    private void post(long actor, String ref, UUID unit, String debit, String credit, String amount) {
        var a = new BigDecimal(amount);
        var date = LocalDate.of(YEAR, 3, 15);
        Actors.as(actor, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("dimension-it", "TEST", ref, "ISSUED", null, date, date, false,
                "Sales (test)", List.of(new PostingApi.Line(debit, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(credit, "OPERATING", unit, null, a, null, null, null))))));
    }
}
