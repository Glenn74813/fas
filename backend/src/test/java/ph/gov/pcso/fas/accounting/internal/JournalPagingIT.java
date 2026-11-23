package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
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
import ph.gov.pcso.fas.shared.web.PageView;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** Paged, sorted journal search in the database (MP 17-03, 21-02): totals, pages and sort order. */
@Tag("MP-17-03")
class JournalPagingIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    @Test
    void searchesComeAPageAtATimeInTheChosenOrder() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var today = LocalDate.now(ZoneId.of("Asia/Manila"));
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (JournalPagingIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var unit = new OrgFixtures(ctx).unit(chief, "PG" + sfx, AccountingFixtures.EPOCH);
        var dr = acct.account(controller, "1PG" + sfx, "ASSET", null, true, false, null);
        var cr = acct.account(controller, "3PG" + sfx, "EQUITY", null, true, false, null);
        var token = "PAGING-" + sfx;
        for (var amount : List.of("300.00", "100.00", "200.00")) {
            var ref = token + "-" + amount;
            Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "TEST", ref, "POSTED", ref, today, today, false,
                    token + " journal of " + amount, List.of(new PostingApi.Line(dr, "OPERATING", unit, new BigDecimal(amount), null, null, null, null),
                            new PostingApi.Line(cr, "OPERATING", unit, null, new BigDecimal(amount), null, null, null))))));
        }
        var filter = new JournalService.SearchFilter(null, null, null, null, null, token, null);
        var first = Actors.as(chief, () -> journals.searchPage(filter, PageView.request(0, 2, "amount", "asc", JournalService.SORTABLE, "postingDate")));
        assertThat(first.total()).isEqualTo(3);
        assertThat(first.items()).extracting(JournalService.JournalSummary::totalDebit).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("100.00"), new BigDecimal("200.00"));
        var second = Actors.as(chief, () -> journals.searchPage(filter, PageView.request(1, 2, "amount", "asc", JournalService.SORTABLE, "postingDate")));
        assertThat(second.items()).extracting(JournalService.JournalSummary::totalDebit).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("300.00"));
        var down = Actors.as(chief, () -> journals.searchPage(filter, PageView.request(0, 50, "amount", "desc", JournalService.SORTABLE, "postingDate")));
        assertThat(down.items().get(0).totalDebit()).isEqualByComparingTo("300.00");
        assertThat(down.direction()).isEqualTo("desc");
        // the plain search still returns the same journals
        assertThat(Actors.as(chief, () -> journals.search(filter))).hasSize(3);
        assertThatThrownBy(() -> PageView.request(0, 10, "description", null, JournalService.SORTABLE, "postingDate")).isInstanceOf(Errors.RuleViolation.class);
    }
}
