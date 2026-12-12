package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 102 (CL-022, CL-057): journal entry vouchers numbered per fund and book of original entry, restarting every
 * month, e.g. JEV-CF-GJ-2175-03-0001, and the gap report per month. The setting is in force in 2175 only (and the
 * default series from 2176), so other tests keep their numbers. Synthetic accounts.
 */
@Tag("TOR-4.1")
class JevNumberingIT extends SqlServerIntegrationTest {

    static final int YEAR = 2175;
    static final String SERIES = "JEV_FB_IT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief, maker;
    String sfx, expense, liability, bank, income;
    java.util.UUID unit;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("JEV Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        long controller = fx.user("JEV Controller");
        fx.activeGrant(controller, "CONTROLLER");
        maker = fx.user("JEV Config Maker");
        fx.activeGrant(maker, "CONFIG_MAKER");
        long approver = fx.user("JEV Config Approver");
        fx.activeGrant(approver, "CONFIG_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (JevNumberingIT.class) {
            for (var y : List.of(YEAR, YEAR + 1)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", SERIES).query(Long.class).single() == 0) {
                var cfg = new ConfigTestSupport(ctx);
                cfg.series(maker, approver, SERIES, "JEVs per fund and book (test)", "JOURNAL", List.of("FUNDPREFIX", "BOOK"),
                        "JEV-{FUNDPREFIX}-{BOOK}-{YYYY}-{MM}-{SEQ:4}", LocalDate.of(YEAR, 1, 1), "MONTHLY");
                cfg.approved(maker, approver, JevNumbering.KEY, "{\"series\":\"" + SERIES + "\",\"fundPrefixes\":{\"PRIZE\":\"PF\",\"CHARITY\":\"CF\","
                        + "\"OPERATING\":\"OF\"},\"multiFundPrefix\":\"MF\",\"basis\":\"test\"}", LocalDate.of(YEAR, 1, 1));
                cfg.approved(maker, approver, JevNumbering.KEY, "{\"series\":\"" + PostingService.SERIES + "\"}", LocalDate.of(YEAR + 1, 1, 1));
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new ph.gov.pcso.fas.organization.internal.OrgFixtures(ctx).unit(chief, "JV" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5J" + sfx, "EXPENSE", null, true, false, null);
        liability = acct.account(controller, "2J" + sfx, "LIABILITY", null, true, false, null);
        bank = acct.account(controller, "10102" + sfx, "ASSET", null, true, false, null);
        income = acct.account(controller, "4J" + sfx, "INCOME", null, true, false, null);
    }

    @Test
    void numbersShowTheFundAndBookAndRestartEveryMonth() {
        var march = post("CHARITY", LocalDate.of(YEAR, 3, 10), expense, liability);
        var receipt = post("OPERATING", LocalDate.of(YEAR, 3, 11), bank, income);
        var april = post("CHARITY", LocalDate.of(YEAR, 4, 2), expense, liability);
        var both = Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("jev-it", "TEST", "multi-" + sfx, "ISSUED", null,
                LocalDate.of(YEAR, 4, 3), LocalDate.of(YEAR, 4, 3), false, "two funds", List.of(
                        line(expense, "CHARITY", "10", null), line(liability, "CHARITY", null, "10"),
                        line(expense, "PRIZE", "5", null), line(liability, "PRIZE", null, "5")), null)))).journalNo();

        assertThat(march).matches("JEV-CF-GJ-" + YEAR + "-03-\\d{4}");
        assertThat(receipt).matches("JEV-OF-CRJ-" + YEAR + "-03-\\d{4}");
        assertThat(both).matches("JEV-MF-GJ-" + YEAR + "-04-\\d{4}");
        // April restarts: its number is the count of April's Charity Fund General Journal entries
        long inApril = jdbc.sql("SELECT COUNT(*) FROM acct.journal WHERE journal_no LIKE :p").param("p", "JEV-CF-GJ-" + YEAR + "-04-%").query(Long.class).single();
        assertThat(april).isEqualTo("JEV-CF-GJ-" + YEAR + "-04-" + String.format("%04d", inApril));

        // the gap report lists each month and fund-book scope with its first and last numbers
        assertThat(new ConfigTestSupport(ctx).scopes(maker, SERIES)).anyMatch(s -> s.contains("MM=04") && s.endsWith("|" + april + "|0"));
        // after the setting's period the default series numbers journals again
        var next = post("CHARITY", LocalDate.of(YEAR + 1, 1, 5), expense, liability);
        assertThat(next).doesNotStartWith("JEV-CF-");
    }

    private String post(String fund, LocalDate date, String debit, String credit) {
        return Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("jev-it", "TEST", fund + date + "-" + sfx, "ISSUED", null, date, date,
                false, "JEV numbering test", List.of(line(debit, fund, "100", null), line(credit, fund, null, "100")), null)))).journalNo();
    }

    private PostingApi.Line line(String account, String fund, String debit, String credit) {
        return new PostingApi.Line(account, fund, unit, debit == null ? null : new BigDecimal(debit), credit == null ? null : new BigDecimal(credit), null, null,
                null, null, null);
    }
}
