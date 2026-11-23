package ph.gov.pcso.fas.systemconfiguration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Maker-checker configuration with effective dating (G §7, MP §2.1) and gap-free official numbering
 * (TOR 26.3.3.1-26.3.3.4, 11.2). Values and patterns below are synthetic test data, not PCSO rules.
 */
@Tag("MP-2.1-04")
@Tag("MP-13.2-04")
@Tag("MP-13.2-05")
@Tag("MP-13.2-06")
@Tag("MP-7-01")
class ConfigAndNumberingIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ConfigService config;
    @Autowired
    ConfigLookup lookup;
    @Autowired
    NumberingService numbering;
    @Autowired
    NumberingApi numbers;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long maker, approver;
    final String suffix = Long.toString(System.nanoTime() % 100000);

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        maker = fx.user("Config Maker");
        approver = fx.user("Config Approver");
        fx.activeGrant(maker, "CONFIG_MAKER");
        fx.activeGrant(approver, "CONFIG_APPROVER");
    }

    private void approved(String key, String value, LocalDate from) {
        var v = Actors.as(maker, () -> config.propose(key, "", value, from, "test"));
        new WorkflowFixtures(ctx).approve(ConfigService.WORKFLOW, v.id(), approver);
    }

    @Test
    void approvedValuesFormAnEffectiveDatedTimeline() {
        var key = "test.rate" + suffix;
        Actors.as(maker, () -> config.define(key, "Synthetic test rate", "DECIMAL", "GLOBAL"));
        var jan = LocalDate.of(2031, 1, 1);
        var jul = LocalDate.of(2031, 7, 1);
        approved(key, "0.0100", jan);
        approved(key, "0.0200", jul);

        assertThat(lookup.effective(key, jan.minusDays(1))).isEmpty();
        assertThat(lookup.effective(key, jul.minusDays(1))).map(ConfigLookup.Value::value).contains("0.0100");
        assertThat(lookup.effective(key, jul)).map(ConfigLookup.Value::value).contains("0.0200");
    }

    @Test
    void proposerCannotApprove_SOD06() {
        var key = "test.flag" + suffix;
        Actors.as(maker, () -> config.define(key, "Synthetic flag", "BOOLEAN", "GLOBAL"));
        var v = Actors.as(maker, () -> config.propose(key, "", "true", null, "test"));
        // Give the maker approval authority too, to prove that being the initiator alone blocks them (SOD-01/06).
        new IdentityFixtures(ctx).activeGrant(maker, "CONFIG_APPROVER");
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ConfigService.WORKFLOW, v.id(), maker))
                .isInstanceOf(Errors.SodViolation.class).hasFieldOrPropertyWithValue("code", "SOD-01");
    }

    @Test
    void approvedHistoryCannotBeBackdated() {
        var key = "test.limit" + suffix;
        Actors.as(maker, () -> config.define(key, "Synthetic limit", "INTEGER", "GLOBAL"));
        approved(key, "10", LocalDate.of(2031, 6, 1));
        var earlier = Actors.as(maker, () -> config.propose(key, "", "20", LocalDate.of(2031, 5, 1), "backdate"));
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ConfigService.WORKFLOW, earlier.id(), approver))
                .isInstanceOf(Errors.Conflict.class);
        // The refusal rolled the approval back: the task is still open for a decision.
        assertThat(new WorkflowFixtures(ctx).instanceStatus(ConfigService.WORKFLOW, earlier.id())).isEqualTo("IN_PROGRESS");
    }

    @Test
    void typeAndFormatValidationHappensAtProposal() {
        var key = "test.int" + suffix;
        Actors.as(maker, () -> config.define(key, "Synthetic integer", "INTEGER", "GLOBAL"));
        assertThatThrownBy(() -> Actors.as(maker, () -> config.propose(key, "", "ten", null, "bad")))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    private String newSeriesWithApprovedFormat(String pattern) {
        var code = "TST" + suffix;
        Actors.as(maker, () -> numbering.create(code, "Test vouchers", "TEST_VOUCHER", List.of("FUND"), "YEARLY"));
        approved(NumberSeries.formatKey(code), pattern, LocalDate.of(2020, 1, 1));
        return code;
    }

    @Test
    void numbersAreUniqueAndGapFreeUnderConcurrency() throws Exception {
        var code = newSeriesWithApprovedFormat("T-{FUND}-{YYYY}-{SEQ:6}");
        var date = LocalDate.of(2031, 3, 1);
        var results = Collections.synchronizedList(new ArrayList<NumberingApi.Allocation>());
        var pool = Executors.newFixedThreadPool(8);
        var jobs = new ArrayList<Callable<Void>>();
        for (int i = 0; i < 200; i++) {
            jobs.add(() -> {
                Actors.as(maker, () -> results.add(tx.execute(s ->
                        numbers.allocate(code, Map.of("FUND", "CHARITY"), date, "TEST_VOUCHER", "doc"))));
                return null;
            });
        }
        for (var f : pool.invokeAll(jobs)) {
            f.get();
        }
        pool.shutdown();
        assertThat(results).extracting(NumberingApi.Allocation::sequence).doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(java.util.stream.LongStream.rangeClosed(1, 200).boxed().toList());
        var report = Actors.as(maker, () -> numbering.continuity(code, "FUND=CHARITY;YYYY=2031"));
        assertThat(report.missing()).isEmpty();
        assertThat(report.issued()).isEqualTo(200);
    }

    @Test
    void rolledBackDocumentsDoNotConsumeNumbers() {
        var code = newSeriesWithApprovedFormat("R-{FUND}-{YY}-{SEQ:4}");
        var date = LocalDate.of(2031, 1, 15);
        try {
            Actors.as(maker, () -> tx.executeWithoutResult(s -> {
                numbers.allocate(code, Map.of("FUND", "PRIZE"), date, "TEST", "failed-doc");
                throw new IllegalStateException("document save failed");
            }));
        } catch (IllegalStateException expected) {
            // rolled back
        }
        var next = Actors.as(maker, () -> tx.execute(s -> numbers.allocate(code, Map.of("FUND", "PRIZE"), date, "TEST", "doc")));
        assertThat(next.sequence()).isEqualTo(1);
        assertThat(next.number()).isEqualTo("R-PRIZE-31-0001");
    }

    @Test
    void separateFundsAndYearsHaveSeparateSeries() {
        var code = newSeriesWithApprovedFormat("S-{FUND}-{YYYY}-{SEQ:4}");
        var a = Actors.as(maker, () -> tx.execute(s -> numbers.allocate(code, Map.of("FUND", "CHARITY"), LocalDate.of(2031, 12, 31), "T", "x")));
        var b = Actors.as(maker, () -> tx.execute(s -> numbers.allocate(code, Map.of("FUND", "OPERATING"), LocalDate.of(2031, 12, 31), "T", "x")));
        var c = Actors.as(maker, () -> tx.execute(s -> numbers.allocate(code, Map.of("FUND", "CHARITY"), LocalDate.of(2032, 1, 1), "T", "x")));
        assertThat(List.of(a.number(), b.number(), c.number()))
                .containsExactly("S-CHARITY-2031-0001", "S-OPERATING-2031-0001", "S-CHARITY-2032-0001");
    }

    @Test
    void voidedNumbersStayInTheSequenceAndCannotBeDeleted() {
        var code = newSeriesWithApprovedFormat("V-{FUND}-{YYYY}-{SEQ:4}");
        var date = LocalDate.of(2031, 2, 1);
        var a = Actors.as(maker, () -> tx.execute(s -> numbers.allocate(code, Map.of("FUND", "CHARITY"), date, "T", "x")));
        Actors.as(maker, () -> tx.executeWithoutResult(s -> numbers.voidNumber(a.id(), "Spoiled during printing")));
        var b = Actors.as(maker, () -> tx.execute(s -> numbers.allocate(code, Map.of("FUND", "CHARITY"), date, "T", "y")));
        assertThat(b.sequence()).isEqualTo(2); // never reused

        var report = Actors.as(maker, () -> numbering.continuity(code, "FUND=CHARITY;YYYY=2031"));
        assertThat(report.voided()).isEqualTo(1);
        assertThat(report.missing()).isEmpty();
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM cfg.number_allocation WHERE public_id = :id").param("id", a.id().toString()).update())
                .hasMessageContaining("cannot be deleted");
    }

    @Test
    void allocationFailsWithoutAnApprovedFormat() {
        var code = "NOFMT" + suffix;
        Actors.as(maker, () -> numbering.create(code, "No format yet", "TEST", List.of(), "NEVER"));
        assertThatThrownBy(() -> Actors.as(maker, () -> tx.execute(s -> numbers.allocate(code, Map.of(), LocalDate.now(), "T", "x"))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "NUMBER_FORMAT_NOT_APPROVED");
    }
}
