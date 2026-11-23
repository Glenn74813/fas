package ph.gov.pcso.fas.audit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

@Tag("MP-16.3-01")
@Tag("MP-16.3-02")
@Tag("TOR-27.6.5")
class AuditTrailIT extends SqlServerIntegrationTest {

    @Autowired
    AuditTrail trail;
    @Autowired
    AuditVerifier verifier;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate tx;

    private void recordInTx(String action) {
        tx.executeWithoutResult(s -> trail.record(AuditEntry.of("test", "audit", action).object("Thing", 1)
                .after(Map.of("password", "hunter2", "amount", "100.00")).build()));
    }

    @Test
    void eventsAreChainedAndVerifiable() {
        Actors.as(42, () -> {
            recordInTx("A");
            recordInTx("B");
        });
        assertThat(verifier.verify().intact()).isTrue();
        var row = jdbc.sql("SELECT TOP 1 actor_user_id, client_ip, after_json FROM aud.audit_event WHERE action = 'B' ORDER BY seq DESC")
                .query((rs, n) -> Map.of("actor", rs.getLong(1), "ip", rs.getString(2), "after", rs.getString(3))).single();
        assertThat(row.get("actor")).isEqualTo(42L);
        assertThat(row.get("ip")).isEqualTo("127.0.0.1");
        assertThat((String) row.get("after")).contains("***").doesNotContain("hunter2");
    }

    @Test
    void recordingOutsideATransactionIsRefused() {
        assertThatThrownBy(() -> trail.record(AuditEntry.of("test", "audit", "X").build()))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test
    void auditRowsCannotBeUpdatedOrDeleted() {
        recordInTx("IMMUTABLE");
        assertThatThrownBy(() -> jdbc.sql("UPDATE aud.audit_event SET reason = 'edited' WHERE action = 'IMMUTABLE'").update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM aud.audit_event WHERE action = 'IMMUTABLE'").update())
                .hasMessageContaining("append-only");
    }

    @Test
    void tamperingBehindTheApplicationsBackIsDetected() {
        recordInTx("TAMPER-TARGET");
        recordInTx("AFTER-TARGET");
        // Simulate a privileged actor bypassing the trigger; put the row back afterwards so other tests see an
        // intact chain.
        setReason("TAMPER-TARGET", "covered up");
        try {
            var result = verifier.verify();
            assertThat(result.intact()).isFalse();
            assertThat(result.problem()).contains("modified");
        } finally {
            setReason("TAMPER-TARGET", null);
        }
        assertThat(verifier.verify().intact()).isTrue();
    }

    private void setReason(String action, String reason) {
        jdbc.sql("DISABLE TRIGGER aud.trg_audit_event_append_only ON aud.audit_event").update();
        try {
            jdbc.sql("UPDATE aud.audit_event SET reason = :reason WHERE action = :action")
                    .param("reason", reason).param("action", action).update();
        } finally {
            jdbc.sql("ENABLE TRIGGER aud.trg_audit_event_append_only ON aud.audit_event").update();
        }
    }

    @Test
    void independentRecordsSurviveTheCallersRollback() {
        long before = jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'DENIED-PROBE'").query(Long.class).single();
        try {
            tx.executeWithoutResult(s -> {
                trail.record(AuditEntry.of("test", "audit", "ROLLED-BACK").build());
                trail.recordIndependently(AuditEntry.of("test", "audit", "DENIED-PROBE")
                        .outcome(AuditEntry.Outcome.DENIED).build());
                throw new IllegalStateException("business failure");
            });
        } catch (IllegalStateException expected) {
            // the business transaction rolled back
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'DENIED-PROBE'").query(Long.class).single())
                .isEqualTo(before + 1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'ROLLED-BACK'").query(Long.class).single())
                .isZero();
    }
}
