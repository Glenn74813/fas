package ph.gov.pcso.fas.audit.internal;

import java.time.Instant;
import java.util.UUID;

/** Row image of {@code aud.audit_event}, excluding the hashes. Field order matters: see {@link AuditHashing}. */
public record StoredAuditEvent(
        long seq,
        UUID publicId,
        Instant occurredAt,
        Long actorUserId,
        UUID actorOid,
        String actorName,
        String clientIp,
        String userAgent,
        String sessionRef,
        String correlationId,
        String module,
        String submodule,
        String action,
        String objectType,
        String objectId,
        String transactionRef,
        String outcome,
        String severity,
        String reason,
        boolean alert,
        String beforeJson,
        String afterJson) {
}
