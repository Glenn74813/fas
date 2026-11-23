package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * A load test of the posting path (MP 20-03): many clerks posting to the same accounts at once while others read the
 * trial balance. Every posting must succeed (no deadlock or lost update), the ledger must equal the entries afterwards,
 * and the throughput and latencies are written to target/load-report.md. The figures are of a test container on a
 * build machine, not of PCSO's servers; the volumes to prove there await PCSO's workload assumptions (CL-038).
 * The year 2200 is used by no other test.
 */
@Tag("MP-20-03")
class LoadIT extends SqlServerIntegrationTest {

    static final int YEAR = 2200;
    static final int WRITERS = 16;
    static final int POSTINGS_EACH = 25;
    static final int READERS = 4;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PostingApi posting;
    @Autowired
    LedgerReports ledger;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    @Test
    void concurrentPostingsAllSucceedAndTheLedgerStaysEqualToTheEntries() throws Exception {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.year(chief, YEAR);
        acct.openYear(chief, YEAR);
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        UUID unit = new OrgFixtures(ctx).unit(chief, "LD" + sfx, AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1LD" + sfx, "ASSET", null, true, false, null);
        var expense = acct.account(controller, "5LD" + sfx, "EXPENSE", null, true, false, null);
        var date = LocalDate.of(YEAR, 3, 15);
        var period = jdbc.sql("SELECT public_id FROM acct.accounting_period WHERE kind = 'REGULAR' AND :d BETWEEN start_date AND end_date")
                .param("d", date).query(UUID.class).single();

        var latencies = Collections.synchronizedList(new ArrayList<Long>());
        var readLatencies = Collections.synchronizedList(new ArrayList<Long>());
        var pool = Executors.newFixedThreadPool(WRITERS + READERS);
        var tasks = new ArrayList<Callable<Integer>>();
        for (int w = 0; w < WRITERS; w++) {
            final int writer = w;
            tasks.add(() -> {
                for (int i = 0; i < POSTINGS_EACH; i++) {
                    var ref = "LOAD-" + sfx + "-" + writer + "-" + i;
                    var started = System.nanoTime();
                    Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("load-test", "TEST", ref, "ISSUED", null, date, date, false,
                            "Load test (synthetic)", List.of(new PostingApi.Line(expense, "OPERATING", unit, new BigDecimal("10.00"), null, null, null, null),
                                    new PostingApi.Line(cash, "OPERATING", unit, null, new BigDecimal("10.00"), null, null, null))))));
                    latencies.add((System.nanoTime() - started) / 1_000_000);
                }
                return POSTINGS_EACH;
            });
        }
        for (int r = 0; r < READERS; r++) {
            tasks.add(() -> {
                for (int i = 0; i < 10; i++) {
                    var started = System.nanoTime();
                    Actors.as(chief, () -> ledger.trialBalance(period, null, null));
                    readLatencies.add((System.nanoTime() - started) / 1_000_000);
                }
                return 0;
            });
        }
        var started = System.nanoTime();
        var results = pool.invokeAll(tasks, 5, TimeUnit.MINUTES);
        for (var f : results) {
            f.get(); // rethrows the first failure
        }
        var seconds = (System.nanoTime() - started) / 1e9;
        pool.shutdown();

        var total = WRITERS * POSTINGS_EACH;
        assertThat(latencies).hasSize(total);
        // every posting is there once, and the balances equal the entries
        assertThat(jdbc.sql("SELECT COUNT(*) FROM acct.journal WHERE source_ref LIKE :r AND status = 'POSTED'").param("r", "LOAD-" + sfx + "-%")
                .query(Integer.class).single()).isEqualTo(total);
        var balance = jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id WHERE a.code = :c""")
                .param("c", expense).query(BigDecimal.class).single();
        assertThat(balance).isEqualByComparingTo(new BigDecimal("10.00").multiply(BigDecimal.valueOf(total)));

        Collections.sort(latencies);
        Collections.sort(readLatencies);
        var p50 = latencies.get(total / 2);
        var p95 = latencies.get((int) Math.ceil(total * 0.95) - 1);
        var max = latencies.get(total - 1);
        var report = """
                # Load test of the posting path (MP 20-03)

                %d clerks posted %d journals each at the same time (%d in all) to the same two accounts, while %d users read the trial balance.

                | Measure | Value |
                |---|---|
                | Postings | %d, all successful, ledger equal to the entries |
                | Elapsed | %.1f s |
                | Throughput | %.1f postings per second |
                | Posting latency p50 / p95 / max | %d / %d / %d ms |
                | Trial balance latency p50 / max | %d / %d ms |

                SQL Server in a test container on the build machine; not PCSO's servers (CL-038).
                """.formatted(WRITERS, POSTINGS_EACH, total, READERS, total, seconds, total / seconds, p50, p95, max,
                readLatencies.get(readLatencies.size() / 2), readLatencies.get(readLatencies.size() - 1));
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/load-report.md"), report);
        assertThat(p95).isLessThan(5_000L); // a generous bound: a regression guard, not a performance claim
    }
}
