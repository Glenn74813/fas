package ph.gov.pcso.fas.audit.internal;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recomputes the hash chain from the first event and reports the first break. Detects edits (hash mismatch),
 * deletions and reordering (sequence gap or prev-hash mismatch), and truncation of the newest events (the head
 * row no longer matches the last stored event).
 */
@Component
public class AuditVerifier {

    private final AuditReader reader;

    AuditVerifier(AuditReader reader) {
        this.reader = reader;
    }

    public record Result(boolean intact, long eventsChecked, Long firstBrokenSeq, String problem) {
    }

    @Transactional(readOnly = true)
    public Result verify() {
        var expectedPrev = new AtomicReference<>(AuditHashing.GENESIS);
        var expectedSeq = new long[] {1};
        var broken = new AtomicReference<Result>();
        reader.scan(row -> {
            if (broken.get() != null) {
                return;
            }
            var e = row.event();
            if (e.seq() != expectedSeq[0]) {
                broken.set(new Result(false, expectedSeq[0] - 1, expectedSeq[0], "Missing or reordered event: expected seq "
                        + expectedSeq[0] + ", found " + e.seq()));
            } else if (!Arrays.equals(row.prevHash(), expectedPrev.get())) {
                broken.set(new Result(false, e.seq() - 1, e.seq(), "Previous-hash link does not match the preceding event"));
            } else if (!Arrays.equals(row.hash(), AuditHashing.chain(row.prevHash(), e))) {
                broken.set(new Result(false, e.seq() - 1, e.seq(), "Event content does not match its hash (modified)"));
            } else {
                expectedPrev.set(row.hash());
                expectedSeq[0]++;
            }
        });
        if (broken.get() != null) {
            return broken.get();
        }
        long checked = expectedSeq[0] - 1;
        if (reader.headSeq() != checked || !Arrays.equals(reader.headHash(), expectedPrev.get())) {
            return new Result(false, checked, checked + 1, "Chain head does not match the last stored event (events removed)");
        }
        return new Result(true, checked, null, null);
    }
}
