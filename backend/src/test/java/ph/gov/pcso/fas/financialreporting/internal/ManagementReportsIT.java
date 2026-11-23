package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The accomplishment report across modules (TOR 10.1.14(1)): every module's section is there, and the figures are what
 * was done in the period. A month far in the future, used by no other test, holds this test's journals.
 */
@Tag("TOR-10.1.14")
class ManagementReportsIT extends SqlServerIntegrationTest {

    static final int YEAR = 2197;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    AccomplishmentReport report;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    @Test
    void everyModuleReportsWhatItDidInThePeriod() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var clerk = fx.user("AP Clerk");
        fx.activeGrant(clerk, "AP_CLERK");
        var acct = new AccountingFixtures(ctx);
        synchronized (ManagementReportsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        UUID unit = new OrgFixtures(ctx).unit(chief, "MR" + sfx, AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1MR" + sfx, "ASSET", null, true, false, null);
        var revenue = acct.account(controller, "4MR" + sfx, "INCOME", null, true, false, null);
        for (var amount : List.of("300.00", "200.00")) {
            var a = new BigDecimal(amount);
            var date = LocalDate.of(YEAR, 3, 10);
            Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("report-it", "TEST", "MR" + sfx + amount, "ISSUED", null,
                    date, date, false, "sale", List.of(new PostingApi.Line(cash, "OPERATING", unit, a, null, null, null, null),
                            new PostingApi.Line(revenue, "OPERATING", unit, null, a, null, null, null))))));
        }

        var r = Actors.as(chief, () -> report.run(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), null));
        assertThat(r.sections()).extracting(AccomplishmentReport.Section::area).containsExactly("Journal entries and ledgers", "Financial statements",
                "Cash management", "Checks", "Accounts payable", "Procurement", "Inventory", "Property", "Billing", "Receivables", "Budget");
        var journals = r.sections().getFirst().lines();
        assertThat(journals).filteredOn(l -> l.item().equals("Journals posted · system")).singleElement().satisfies(l -> {
            assertThat(l.count()).isEqualTo(2);
            assertThat(l.amount()).isEqualByComparingTo("500.00");
        });
        assertThat(journals).filteredOn(l -> l.item().equals("Ledger accounts with postings")).singleElement()
                .satisfies(l -> assertThat(l.count()).isEqualTo(2));
        // nothing else happened in that month (what stands open at its end, e.g. orders awaiting delivery, includes earlier documents)
        assertThat(r.sections().stream().skip(1).flatMap(s -> s.lines().stream())
                .filter(l -> !l.item().contains("in force") && !l.item().contains("at the end of the period")))
                .allSatisfy(l -> assertThat(l.count()).as(l.item()).isZero());
        // the fund filter applies: nothing was posted to the Charity Fund
        assertThat(Actors.as(chief, () -> report.run(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), "CHARITY")).sections().getFirst().lines())
                .filteredOn(l -> l.item().equals("Journals posted · system")).singleElement().satisfies(l -> assertThat(l.count()).isZero());

        assertThatThrownBy(() -> Actors.as(chief, () -> report.run(LocalDate.of(YEAR, 3, 31), LocalDate.of(YEAR, 3, 1), null)))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> report.run(LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR + 1, 6, 1), null)))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> report.run(LocalDate.of(YEAR, 3, 1), LocalDate.of(YEAR, 3, 31), null)))
                .isInstanceOf(Errors.Forbidden.class);
    }
}
