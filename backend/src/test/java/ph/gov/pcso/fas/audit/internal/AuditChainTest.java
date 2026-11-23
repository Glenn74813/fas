package ph.gov.pcso.fas.audit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Tamper evidence of the audit hash chain (F §7, TOR 27.6.5, MP §22.3 "audit-log integrity"). */
@Tag("MP-16.3-01")
@Tag("TOR-27.6.5")
class AuditChainTest {

    private static StoredAuditEvent event(long seq, String action, String reason) {
        return new StoredAuditEvent(seq, UUID.nameUUIDFromBytes(("e" + seq).getBytes()),
                Instant.parse("2027-01-01T00:00:00Z").plusSeconds(seq), 7L, null, "Juan Dela Cruz", "10.0.0.1", "UA",
                "abc", "corr", "identity", "grants", action, "RoleGrant", "g-" + seq, null, "SUCCESS", "INFO", reason,
                false, null, "{\"x\":" + seq + "}");
    }

    private static List<AuditReader.Row> chain(int n) {
        var rows = new ArrayList<AuditReader.Row>();
        byte[] prev = AuditHashing.GENESIS;
        for (int i = 1; i <= n; i++) {
            var e = event(i, "GRANT_APPROVED", "ok");
            var h = AuditHashing.chain(prev, e);
            rows.add(new AuditReader.Row(e, prev, h));
            prev = h;
        }
        return rows;
    }

    private static AuditVerifier.Result verify(List<AuditReader.Row> rows, long headSeq, byte[] headHash) {
        var reader = mock(AuditReader.class);
        doAnswer(inv -> {
            Consumer<AuditReader.Row> c = inv.getArgument(0);
            rows.forEach(c);
            return null;
        }).when(reader).scan(any());
        when(reader.headSeq()).thenReturn(headSeq);
        when(reader.headHash()).thenReturn(headHash);
        return new AuditVerifier(reader).verify();
    }

    @Test
    void intactChainVerifies() {
        var rows = chain(5);
        var r = verify(rows, 5, rows.get(4).hash());
        assertThat(r.intact()).isTrue();
        assertThat(r.eventsChecked()).isEqualTo(5);
    }

    @Test
    void modifiedEventIsDetected() {
        var rows = chain(5);
        var original = rows.get(2);
        var tampered = event(3, "GRANT_APPROVED", "changed by DBA");
        rows.set(2, new AuditReader.Row(tampered, original.prevHash(), original.hash()));
        var r = verify(rows, 5, rows.get(4).hash());
        assertThat(r.intact()).isFalse();
        assertThat(r.firstBrokenSeq()).isEqualTo(3);
        assertThat(r.problem()).contains("modified");
    }

    @Test
    void deletedEventIsDetected() {
        var rows = chain(5);
        rows.remove(1);
        var r = verify(rows, 5, rows.get(3).hash());
        assertThat(r.intact()).isFalse();
        assertThat(r.firstBrokenSeq()).isEqualTo(2);
    }

    @Test
    void truncatedTailIsDetectedThroughTheHead() {
        var rows = chain(5);
        var head = rows.get(4).hash();
        var r = verify(rows.subList(0, 3), 5, head);
        assertThat(r.intact()).isFalse();
        assertThat(r.problem()).contains("head");
    }

    @Test
    void nullAndEmptyFieldsHashDifferently() {
        var withNull = event(1, "A", null);
        var withEmpty = event(1, "A", "");
        assertThat(AuditHashing.chain(AuditHashing.GENESIS, withNull))
                .isNotEqualTo(AuditHashing.chain(AuditHashing.GENESIS, withEmpty));
    }
}
