package localportal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;
import ph.gov.pcso.fas.documents.internal.DocumentPrinting;
import ph.gov.pcso.fas.fixedassets.internal.FaDemoSupport;
import ph.gov.pcso.fas.procurement.internal.ProcDemoSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;

/**
 * Increment 59 on the demo data: gate passes (one at a time per item, the property card shows them, the register
 * flags overdue passes), Certificates of Non-Availability of Stock recorded against approved PRs, and the letter of
 * undertaking printed only for contract-of-service and job-order workers.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class GatePassCnasUndertakingIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    private long user(String name) {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", name).query(Long.class).single();
    }

    private LocalDate today() {
        return ctx.getBean(BusinessClock.class).today();
    }

    private String print(String type, String ref, Map<String, String> params) {
        return Actors.as(user(DemoContext.ALL_ROLES_USER), () -> DocumentPrinting.print(ctx, type, ref, params));
    }

    private UUID uuid(String sql) {
        return jdbc.sql(sql).query(UUID.class).single();
    }

    @Test
    void anItemGoesOutOnOneGatePassAtATimeAndItsCardShowsIt() {
        long pat = user("Pat Property Officer");
        var fa = new FaDemoSupport(ctx);
        var asset = uuid("""
                SELECT TOP 1 a.public_id FROM fa.asset a WHERE a.status = 'IN_STORAGE'
                AND NOT EXISTS (SELECT 1 FROM fa.gate_pass g WHERE g.asset_id = a.id AND g.status = 'RELEASED') ORDER BY a.id""");
        var pass = fa.gatePass(pat, asset, today(), "IT carrier", "Integration test", today().plusDays(2));
        assertThatThrownBy(() -> fa.gatePass(pat, asset, today(), "IT carrier", "Second pass", null))
                .isInstanceOf(Errors.Conflict.class).hasMessageContaining("already out on a gate pass");
        assertThat(jdbc.sql("SELECT status FROM fa.asset WHERE public_id = :a").param("a", asset).query(String.class).single())
                .as("the item stays where it was").isEqualTo("IN_STORAGE");
        assertThatThrownBy(() -> fa.gatePassReturned(pat, pass, today().minusDays(1))).isInstanceOf(Errors.RuleViolation.class);
        fa.gatePassReturned(pat, pass, today());
        assertThatThrownBy(() -> fa.gatePassReturned(pat, pass, today())).isInstanceOf(Errors.Conflict.class);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM fa.asset_event e JOIN fa.asset a ON a.id = e.asset_id WHERE a.public_id = :a AND e.event_type = 'GATE_PASS'""")
                .param("a", asset).query(Integer.class).single()).as("out and back on the property card").isEqualTo(2);
        // unserviceable property does not go out
        var unserviceable = uuid("SELECT TOP 1 public_id FROM fa.asset WHERE status = 'UNSERVICEABLE' ORDER BY id");
        assertThatThrownBy(() -> fa.gatePass(pat, unserviceable, today(), "IT carrier", "Integration test", null))
                .isInstanceOf(Errors.Conflict.class);
    }

    @Test
    void theRegisterListsThePassesAndFlagsTheOverdue() {
        var html = print("GATE_PASS_REGISTER", today().withDayOfYear(1) + ":" + today(), Map.of());
        assertThat(html).contains("GATE PASSES ISSUED").contains("Supplier site inspection (demo)").contains("Overdue").contains("Returned");
        var out = print("GATE_PASS_REGISTER", today().withDayOfYear(1) + ":" + today(), Map.of("status", "RELEASED"));
        assertThat(out).doesNotContain("Supplier site inspection (demo)").contains("Field audit of a branch (demo)");
    }

    @Test
    void aCnasCoversItemsOfAnApprovedPrOnly() {
        long ken = user("Ken Procurement Officer");
        var proc = new ProcDemoSupport(ctx);
        var pending = uuid("SELECT TOP 1 public_id FROM procurement.purchase_request WHERE status = 'PENDING' ORDER BY id");
        assertThatThrownBy(() -> proc.cnas(ken, pending, "CNAS-IT-0001", today(), "APR-IT-0001", today(), null))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("approved purchase request");
        var existing = jdbc.sql("SELECT TOP 1 cnas_no FROM procurement.cnas ORDER BY id").query(String.class).single();
        var approved = uuid("SELECT TOP 1 public_id FROM procurement.purchase_request WHERE status = 'APPROVED' ORDER BY id");
        assertThatThrownBy(() -> proc.cnas(ken, approved, existing, today(), "APR-IT-0002", today(), null)).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> proc.cnas(ken, approved, "CNAS-IT-0002", today().minusDays(1), "APR-IT-0002", today(), null))
                .as("dated before its APR").isInstanceOf(Errors.RuleViolation.class);
        // a quantity above the PR's is refused
        assertThatThrownBy(() -> proc.cnasFirstLine(ken, approved, "CNAS-IT-0003", today(), "APR-IT-0003", new BigDecimal("999999")))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("requested");
        var html = print("CNAS", uuid("SELECT TOP 1 public_id FROM procurement.cnas ORDER BY id").toString(), Map.of());
        assertThat(html).contains("CERTIFICATE OF NON-AVAILABILITY OF STOCK").contains(existing).contains("PS-DBM Depot Officer (demo)")
                .contains("Not available");
    }

    @Test
    void theUndertakingIsForContractualWorkersOnly() {
        var cos = uuid("SELECT TOP 1 public_id FROM ar.employee WHERE employment_type = 'CONTRACT_OF_SERVICE' ORDER BY id");
        var html = print("COS_UNDERTAKING", cos.toString(), Map.of());
        assertThat(html).contains("LETTER OF UNDERTAKING").contains("Nina Castillo").contains("Contract of Service worker assigned to the")
                .contains("Office chair, mesh back (demo)").contains("6,500.00");
        var plantilla = uuid("SELECT TOP 1 public_id FROM ar.employee WHERE employment_type = 'PLANTILLA' AND employee_no = 'EMP-1002'");
        assertThatThrownBy(() -> print("COS_UNDERTAKING", plantilla.toString(), Map.of())).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("plantilla");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ar.employee WHERE employment_type NOT IN ('PLANTILLA', 'CONTRACT_OF_SERVICE', 'JOB_ORDER')")
                .query(Integer.class).single()).isZero();
    }
}
