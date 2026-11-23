package ph.gov.pcso.fas.financialreporting.internal;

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
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Column;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Definition;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Filter;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Sort;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Ad hoc reports on SQL Server (MP-5.6-21; TOR 6.2, 6.11, 13.8(5), 25.1.15(3)): posted journal lines grouped,
 * bucketed by month and listed with totals; every dataset's fields query; each dataset's own read permission; saved
 * reports with versions and sharing; and the CSV export, recorded in the audit trail. A far-future year keeps the
 * figures apart from other tests; all data is synthetic.
 */
@Tag("MP-5.6-21")
@Tag("TOR-13.8-05")
@Tag("TOR-25.1.15-03")
class AdHocReportsIT extends SqlServerIntegrationTest {

    static final int YEAR = 2189;
    static final LocalDate FROM = LocalDate.of(YEAR, 1, 1);
    static final LocalDate TO = LocalDate.of(YEAR, 12, 31);

    @Autowired
    ApplicationContext ctx;
    @Autowired
    AdHocReportService reports;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief, accountant, arOnly, nobody;
    String sfx, cash, revenue, expense, module;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        accountant = fx.user("Accountant");
        fx.activeGrant(accountant, "ACCOUNTANT");
        arOnly = fx.user("AR Accountant");
        fx.activeGrant(arOnly, "AR_ACCOUNTANT");
        nobody = fx.user("No Reports");
        var acct = new AccountingFixtures(ctx);
        synchronized (AdHocReportsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        module = "adhoc-it-" + sfx;
        var unit = new OrgFixtures(ctx).unit(chief, "AH" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1AH" + sfx, "ASSET", null, true, false, null);
        revenue = acct.account(controller, "4AH" + sfx, "INCOME", null, true, false, null);
        expense = acct.account(controller, "5AH" + sfx, "EXPENSE", null, true, false, null);
        post("ticket sales", LocalDate.of(YEAR, 1, 10), line(cash, unit, "500", null), line(revenue, unit, null, "500"));
        post("more sales", LocalDate.of(YEAR, 1, 20), line(cash, unit, "300", null), line(revenue, unit, null, "300"));
        post("=cmd supplies", LocalDate.of(YEAR, 2, 5), line(expense, unit, "200", null), line(cash, unit, null, "200"));
    }

    private PostingApi.Line line(String account, UUID unit, String debit, String credit) {
        return new PostingApi.Line(account, "OPERATING", unit, debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit),
                null, null, null);
    }

    private void post(String what, LocalDate date, PostingApi.Line... lines) {
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest(module, "TEST", what + "-" + sfx, "ISSUED", null, date, date,
                false, what, List.of(lines)))));
    }

    private Filter mine() {
        return new Filter("sourceModule", "EQ", List.of(module));
    }

    private AdHocReportService.Result run(long user, Definition d) {
        return Actors.as(user, () -> reports.run(new AdHocReportService.RunRequest(d, FROM, TO)));
    }

    @Test
    void journalLinesAreSummarisedByAccountAndByMonth() {
        var byAccount = run(chief, new Definition("GL_LINES", List.of(new Column("accountCode", null, null), new Column("debit", "SUM", null),
                new Column("credit", "SUM", null), new Column(null, "COUNT", null)), List.of(mine()), List.of()));
        assertThat(byAccount.grouped()).isTrue();
        assertThat(byAccount.rows()).containsExactly(
                List.of(cash, new BigDecimal("800.00"), new BigDecimal("200.00"), 3L),
                List.of(revenue, new BigDecimal("0.00"), new BigDecimal("800.00"), 2L),
                List.of(expense, new BigDecimal("200.00"), new BigDecimal("0.00"), 1L));
        assertThat(byAccount.totals()).containsExactly(null, new BigDecimal("1000.00"), new BigDecimal("1000.00"), 6L);

        var byMonth = run(chief, new Definition("GL_LINES", List.of(new Column("postingDate", null, "MONTH"), new Column("net", "SUM", null)),
                List.of(mine(), new Filter("accountCode", "IN", List.of(cash))), List.of(new Sort(0, "DESC"))));
        assertThat(byMonth.rows()).containsExactly(List.of(YEAR + "-02", new BigDecimal("-200.00")), List.of(YEAR + "-01", new BigDecimal("800.00")));
        assertThat(byMonth.columns()).extracting(AdHocQuery.Header::label).containsExactly("Posting date (month)", "Total net (debit − credit)");
    }

    @Test
    void aListingFiltersSortsAndTotalsItsAmounts() {
        var list = run(chief, new Definition("GL_LINES", List.of(new Column("postingDate", null, null), new Column("journalDescription", null, null),
                new Column("accountCode", null, null), new Column("debit", null, null)),
                List.of(mine(), new Filter("journalDescription", "CONTAINS", List.of("sales")), new Filter("debit", "GT", List.of("0"))),
                List.of(new Sort(3, "DESC"))));
        assertThat(list.grouped()).isFalse();
        assertThat(list.truncated()).isFalse();
        assertThat(list.rows()).containsExactly(
                List.of(LocalDate.of(YEAR, 1, 10), "ticket sales", cash, new BigDecimal("500.00")),
                List.of(LocalDate.of(YEAR, 1, 20), "more sales", cash, new BigDecimal("300.00")));
        assertThat(list.totals()).containsExactly(null, null, null, new BigDecimal("800.00"));
        // a LIKE wildcard typed by the user is matched literally
        assertThat(run(chief, new Definition("GL_LINES", List.of(new Column("journalNo", null, null)),
                List.of(mine(), new Filter("journalDescription", "CONTAINS", List.of("%"))), List.of())).rows()).isEmpty();
    }

    /** TOR 22.3.4: the property register as a report, over the whole register rather than five years. */
    @Test
    @Tag("TOR-22.3.4")
    void thePropertyRegisterIsAReportOverAnyPeriod() {
        var fx = new IdentityFixtures(ctx);
        var property = fx.user("Property Officer");
        fx.activeGrant(property, "PROPERTY_OFFICER");
        var ds = Actors.as(property, () -> reports.datasets()).stream().filter(d -> d.code().equals("FA_ASSETS")).findFirst().orElseThrow();
        var columns = ds.fields().stream().map(f -> new Column(f.key(), null, null)).toList();
        var all = Actors.as(property, () -> reports.run(new AdHocReportService.RunRequest(new Definition("FA_ASSETS", columns, List.of(), List.of()),
                LocalDate.of(1950, 1, 1), LocalDate.of(2049, 12, 31))));
        assertThat(all.columns()).hasSize(ds.fields().size());
        var byClass = Actors.as(property, () -> reports.run(new AdHocReportService.RunRequest(new Definition("FA_ASSETS",
                List.of(new Column("className", null, null), new Column("cost", "SUM", null), new Column("bookValue", "SUM", null)), List.of(), List.of()),
                LocalDate.of(1950, 1, 1), LocalDate.of(2049, 12, 31))));
        assertThat(byClass.grouped()).isTrue();
        assertThatThrownBy(() -> Actors.as(property, () -> reports.run(new AdHocReportService.RunRequest(new Definition("FA_ASSETS", columns, List.of(), List.of()),
                LocalDate.of(1900, 1, 1), LocalDate.of(2049, 12, 31))))).hasFieldOrPropertyWithValue("code", "RANGE_TOO_LONG");
    }

    @Test
    void everyDatasetQueriesAndNeedsItsOwnReadPermission() {
        var all = Actors.as(chief, () -> reports.datasets());
        assertThat(all).extracting(AdHocReportService.DatasetView::code).contains("GL_LINES", "AP_VOUCHERS", "AR_RECEIVABLES");
        for (var ds : all) {
            var columns = ds.fields().stream().map(f -> new Column(f.key(), null, null)).toList();
            assertThat(run(chief, new Definition(ds.code(), columns, List.of(), List.of())).columns()).hasSize(ds.fields().size());
            var first = ds.fields().stream().filter(f -> f.kind().equals("TEXT")).findFirst().orElseThrow();
            var amount = ds.fields().stream().filter(f -> f.kind().equals("AMOUNT")).findFirst().orElseThrow();
            assertThat(run(chief, new Definition(ds.code(), List.of(new Column(first.key(), null, null), new Column(amount.key(), "SUM", null),
                    new Column(ds.periodField(), "MAX", null)), List.of(), List.of())).grouped()).isTrue();
        }
        assertThat(Actors.as(arOnly, () -> reports.datasets())).extracting(AdHocReportService.DatasetView::code).containsExactly("AR_RECEIVABLES");
        assertThatThrownBy(() -> run(arOnly, new Definition("GL_LINES", List.of(new Column("accountCode", null, null)), List.of(), List.of())))
                .isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(nobody, () -> reports.datasets())).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> run(chief, new Definition("NO_SUCH", List.of(new Column("x", null, null)), List.of(), List.of())))
                .isInstanceOf(Errors.NotFound.class);
    }

    @Test
    void savedReportsKeepVersionsAndAreSharedOnlyWithThoseWhoMayReadTheRecords() {
        var def = new Definition("GL_LINES", List.of(new Column("accountCode", null, null), new Column("debit", "SUM", null)), List.of(mine()), List.of());
        var name = "Debits by account " + sfx;
        var saved = Actors.as(accountant, () -> reports.create(new AdHocReportService.SaveRequest(name, false, def)));
        assertThat(saved.versionNo()).isEqualTo(1);
        assertThat(saved.mine()).isTrue();
        assertThat(saved.definition().filters()).singleElement().satisfies(f -> assertThat(f.values()).containsExactly(module));
        assertThatThrownBy(() -> Actors.as(accountant, () -> reports.create(new AdHocReportService.SaveRequest(name, false, def))))
                .isInstanceOf(Errors.Conflict.class);
        // the accountant may not share; the chief may not see an unshared report
        assertThatThrownBy(() -> Actors.as(accountant, () -> reports.update(saved.id(), new AdHocReportService.SaveRequest(name, true, def))))
                .isInstanceOf(Errors.Forbidden.class);
        assertThat(Actors.as(chief, () -> reports.saved())).noneMatch(s -> s.id().equals(saved.id()));
        var bad = new Definition("GL_LINES", List.of(new Column("nope", null, null)), List.of(), List.of());
        assertThatThrownBy(() -> Actors.as(accountant, () -> reports.update(saved.id(), new AdHocReportService.SaveRequest(name, false, bad))))
                .isInstanceOf(Errors.RuleViolation.class);

        var chiefs = Actors.as(chief, () -> reports.create(new AdHocReportService.SaveRequest("Shared " + sfx, true, def)));
        assertThat(Actors.as(accountant, () -> reports.saved())).anySatisfy(s -> {
            assertThat(s.id()).isEqualTo(chiefs.id());
            assertThat(s.mine()).isFalse();
            assertThat(s.owner()).isEqualTo("Chief Accountant");
        });
        assertThat(Actors.as(arOnly, () -> reports.saved())).noneMatch(s -> s.id().equals(chiefs.id())); // cannot read GL lines
        assertThatThrownBy(() -> Actors.as(accountant, () -> reports.update(chiefs.id(), new AdHocReportService.SaveRequest("Taken over", false, def))))
                .isInstanceOf(Errors.Forbidden.class);
        var renamed = Actors.as(chief, () -> reports.update(chiefs.id(), new AdHocReportService.SaveRequest("Shared and renamed " + sfx, true,
                new Definition("GL_LINES", List.of(new Column("fund", null, null), new Column("credit", "SUM", null)), List.of(mine()), List.of()))));
        assertThat(renamed.versionNo()).isEqualTo(2);
        assertThat(Actors.as(chief, () -> reports.versions(chiefs.id()))).extracting(AdHocReportService.VersionView::name)
                .containsExactly("Shared and renamed " + sfx, "Shared " + sfx);
        assertThatThrownBy(() -> Actors.as(chief, () -> reports.update(chiefs.id(), new AdHocReportService.SaveRequest("x", true,
                new Definition("AR_RECEIVABLES", List.of(new Column("fund", null, null)), List.of(), List.of()))))).isInstanceOf(Errors.RuleViolation.class);

        Actors.as(chief, () -> reports.archive(chiefs.id()));
        assertThat(Actors.as(accountant, () -> reports.saved())).noneMatch(s -> s.id().equals(chiefs.id()));
    }

    @Test
    void theExportIsCsvWithTotalsDefusedFormulasAndAnAuditRecord() {
        var before = audits();
        var csv = Actors.as(chief, () -> reports.export(new AdHocReportService.RunRequest(new Definition("GL_LINES", List.of(
                new Column("journalDescription", null, null), new Column("debit", null, null)), List.of(mine(), new Filter("debit", "GT", List.of("0"))),
                List.of(new Sort(1, "ASC"))), FROM, TO)));
        assertThat(csv.fileName()).isEqualTo("adhoc-gl-lines-" + YEAR + "-01-01-to-" + YEAR + "-12-31.csv");
        assertThat(csv.content()).isEqualTo("﻿\"Journal description\",\"Debit\"\r\n"
                + "\"'=cmd supplies\",200.00\r\n\"more sales\",300.00\r\n\"ticket sales\",500.00\r\n\"Total\",1000.00\r\n");
        assertThat(audits()).isEqualTo(before + 1);
    }

    private long audits() {
        return jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'ADHOC_REPORT_EXPORTED'").query(Long.class).single();
    }
}
