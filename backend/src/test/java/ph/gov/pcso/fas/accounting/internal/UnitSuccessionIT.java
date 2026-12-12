package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Closing a financial unit (TOR 1.3, 1.6): refused while it holds GL balances or open journals; its successor named and
 * its balances moved by a balance-transfer journal approved like any other; then it closes. The structure is synthetic.
 */
class UnitSuccessionIT extends SqlServerIntegrationTest {

    /** A fiscal year no other test uses. */
    static final int YEAR = 2177;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PostingApi posting;
    @Autowired
    LedgerApi ledger;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    @Test
    void aUnitClosesOnlyAfterItsBalancesMoveToItsSuccessor() {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var accountant = fx.user("Accountant");
        fx.activeGrant(accountant, "ACCOUNTANT");
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        synchronized (UnitSuccessionIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var org = new OrgFixtures(ctx);
        var closing = org.typed(admin, "CL" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        var successor = org.typed(admin, "SU" + sfx, "UNIT", null, AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1SC" + sfx, "ASSET", null, true, false, null);
        var expense = acct.account(controller, "5SC" + sfx, "EXPENSE", null, true, false, null);
        var amount = new BigDecimal("1000.00");
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("succession-it", "TEST", "S-" + sfx, "ISSUED", null,
                LocalDate.of(YEAR, 3, 10), LocalDate.of(YEAR, 3, 10), false, "Supplies (test)",
                List.of(new PostingApi.Line(expense, "OPERATING", closing, amount, null, null, null, null),
                        new PostingApi.Line(cash, "OPERATING", closing, null, amount, null, null, null))))));
        var lastDay = LocalDate.of(YEAR, 3, 31);

        // refused while it holds balances, and the refusal says what holds it
        assertThatThrownBy(() -> org.close(admin, closing, lastDay, "Merged (test)")).isInstanceOfSatisfying(Errors.RuleViolation.class, e -> {
            assertThat(e.code()).isEqualTo("UNIT_HOLDS_RECORDS");
            assertThat(e.violations()).extracting(DomainException.Violation::field).contains("General ledger");
        });
        var check = org.closure(ctx, admin, closing, lastDay);
        assertThat(check.canClose()).isFalse();
        assertThat(check.blockers()).containsEntry("Accounts with a balance", 2L);

        // no transfer without a successor; the successor takes over from the day after the last day
        assertThatThrownBy(() -> acct.unitTransfer(accountant, closing)).isInstanceOf(Errors.RuleViolation.class);
        org.successor(ctx, admin, closing, successor, lastDay.plusDays(1), "Board resolution (test)");
        var journal = acct.unitTransfer(accountant, closing);
        assertThat(org.closure(ctx, admin, closing, lastDay).transferJournalId()).isEqualTo(journal);
        assertThat(org.closure(ctx, admin, closing, lastDay).blockers()).containsKey("Journals not yet posted");
        assertThatThrownBy(() -> acct.unitTransfer(accountant, closing)).as("prepared once").isInstanceOf(Errors.Conflict.class);

        // approved by another person through the journal approval; the balances are now the successor's
        acct.submitAndApprove(accountant, chief, journal);
        assertThat(balance(closing)).isZero();
        assertThat(jdbc.sql("SELECT status, posting_date FROM acct.journal WHERE public_id = :j").param("j", journal)
                .query((rs, n) -> rs.getString(1) + " " + rs.getObject(2, LocalDate.class)).single()).isEqualTo("POSTED " + lastDay);
        assertThat(ledger.balances(YEAR, 12, "OPERATING", List.of(id(successor)))).filteredOn(b -> b.code().equals(expense)).singleElement()
                .satisfies(b -> assertThat(b.closingBalance()).isEqualByComparingTo(amount));
        assertThat(ledger.balances(YEAR, 12, "OPERATING", List.of(id(closing)))).filteredOn(b -> b.code().equals(expense)).singleElement()
                .satisfies(b -> assertThat(b.closingBalance()).isZero());

        // it closes the day before its successor takes over, and only then
        assertThatThrownBy(() -> org.close(admin, closing, lastDay.minusDays(1), "Merged (test)"))
                .isInstanceOfSatisfying(Errors.RuleViolation.class, e -> assertThat(e.code()).isEqualTo("SUCCESSION_DATE"));
        org.close(admin, closing, lastDay, "Merged (test)");
        assertThat(org.successorCode(ctx, admin, "CL" + sfx)).contains("SU" + sfx);
    }

    @Test
    void aUnitWithUnitsUnderItOrOfficesPlacedUnderItDoesNotClose() {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("Org Admin");
        fx.activeGrant(admin, "ORG_STRUCTURE_ADMIN");
        var org = new OrgFixtures(ctx);
        var from = LocalDate.of(2020, 1, 1);
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var region = org.typed(admin, "RG" + sfx, "REGION", null, from);
        var branch = org.typed(admin, "BR" + sfx, "BRANCH", null, from);
        org.place(ctx, admin, branch, "REGION", region, "Office order (test)", from);
        assertThat(org.closure(ctx, admin, region, null).blockers()).containsKey("Offices placed under it for reporting");
        assertThatThrownBy(() -> org.close(admin, region, null, "Merged (test)")).isInstanceOf(Errors.RuleViolation.class);
        // a successor cannot be itself
        assertThatThrownBy(() -> org.successor(ctx, admin, region, region, null, "x")).isInstanceOf(Errors.RuleViolation.class);
    }

    private BigDecimal balance(UUID unit) {
        return jdbc.sql("SELECT COALESCE(SUM(ABS(x.b)), 0) FROM (SELECT SUM(debit_total - credit_total) b FROM acct.gl_balance WHERE org_unit_id = :u "
                + "GROUP BY account_id, fund_code) x").param("u", id(unit)).query(BigDecimal.class).single();
    }

    private long id(UUID publicId) {
        return jdbc.sql("SELECT id FROM org.org_unit WHERE public_id = :id").param("id", publicId).query(Long.class).single();
    }
}
