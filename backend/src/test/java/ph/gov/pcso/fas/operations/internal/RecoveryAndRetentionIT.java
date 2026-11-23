package ph.gov.pcso.fas.operations.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Recovery checks (MP 19-04) and records retention with legal holds (MP 19-06) on SQL Server. A message left in
 * sending by a "crashed" node is found; the retention schedule counts records by year; a hold is released only by
 * someone else. All data is synthetic.
 */
@Tag("MP-19-04")
@Tag("MP-19-06")
class RecoveryAndRetentionIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    IntegrityService integrity;
    @Autowired
    RetentionService retention;
    @Autowired
    JdbcClient jdbc;

    @Test
    void theChecksRunAndFindWorkLeftHalfDone() {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("System Admin");
        fx.activeGrant(admin, "SYSTEM_ADMIN");
        var before = Actors.as(admin, () -> integrity.runAll());
        assertThat(before.results()).extracting(IntegrityService.Result::code)
                .contains("ACCT_BALANCED", "ACCT_GL_BALANCE", "INV_BALANCE", "INTG_STUCK", "INTG_DEAD", "NTF_STUCK", "OPS_IDEMPOTENCY");
        assertThat(before.results()).allSatisfy(r -> assertThat(r.error()).isNull());
        // a retry-safe request cut off 20 minutes ago by a stopped node
        jdbc.sql("""
                INSERT INTO ops.idempotency_key (user_id, idem_key, request_hash, method, path, status, created_at)
                VALUES (:u, :k, 0x00, 'POST', '/api/v1/probe/crashed', 'IN_PROGRESS', DATEADD(MINUTE, -20, SYSUTCDATETIME()))""")
                .param("u", admin).param("k", "crash-" + System.nanoTime()).update();
        var after = Actors.as(admin, () -> integrity.runAll());
        assertThat(after.results()).filteredOn(r -> r.code().equals("OPS_IDEMPOTENCY")).singleElement().satisfies(r -> {
            assertThat(r.passed()).isFalse();
            assertThat(r.examples()).contains("POST /api/v1/probe/crashed");
        });
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'INTEGRITY_CHECKED'").query(Long.class).single()).isGreaterThanOrEqualTo(2);
        jdbc.sql("DELETE FROM ops.idempotency_key WHERE path = '/api/v1/probe/crashed'").update(); // test clean-up only
        var nobody = fx.user("No Roles");
        assertThatThrownBy(() -> Actors.as(nobody, () -> integrity.runAll())).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void theScheduleCountsRecordsByYearAndHoldsNeedASecondPersonToRelease() {
        var fx = new IdentityFixtures(ctx);
        var admin = fx.user("System Admin");
        fx.activeGrant(admin, "SYSTEM_ADMIN");
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var s = Actors.as(admin, () -> retention.schedule());
        assertThat(s.effectiveYears()).isGreaterThanOrEqualTo(10);
        assertThat(s.families()).extracting(RetentionService.FamilyView::family).contains("JOURNALS", "VOUCHERS", "BILLS", "AUDIT");
        assertThat(s.families()).allSatisfy(f -> assertThat(f.records()).isEqualTo(f.years().stream().mapToLong(RetentionService.YearRow::records).sum()));

        // the period cannot be set below ten years
        var maker = fx.user("Config Maker");
        fx.activeGrant(maker, "CONFIG_MAKER");
        var checker = fx.user("Config Approver");
        fx.activeGrant(checker, "CONFIG_APPROVER");
        assertThatThrownBy(() -> new ConfigTestSupport(ctx).approved(maker, checker, RetentionService.YEARS_KEY, "7", java.time.LocalDate.of(2000, 1, 1)))
                .isInstanceOf(Errors.RuleViolation.class);

        var hold = Actors.as(chief, () -> retention.place("VOUCHERS", null, "Audit of disbursements (synthetic)", "COA notice no. 0 (synthetic)"));
        assertThat(Actors.as(admin, () -> retention.schedule()).families()).filteredOn(f -> f.family().equals("VOUCHERS")).singleElement()
                .satisfies(f -> {
                    assertThat(f.holds()).isPositive();
                    assertThat(f.years()).allSatisfy(y -> {
                        assertThat(y.held()).isTrue();
                        assertThat(y.eligible()).isFalse();
                    });
                });
        assertThatThrownBy(() -> Actors.as(chief, () -> retention.release(hold.id(), "Done"))).isInstanceOf(Errors.SodViolation.class);
        var released = Actors.as(admin, () -> retention.release(hold.id(), "Audit closed (synthetic)"));
        assertThat(released.releasedBy()).isEqualTo("System Admin");
        assertThatThrownBy(() -> Actors.as(admin, () -> retention.release(hold.id(), "again"))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> retention.place("NOPE", null, "x", "y"))).isInstanceOf(Errors.RuleViolation.class);
    }
}
