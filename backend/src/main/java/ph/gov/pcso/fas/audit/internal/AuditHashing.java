package ph.gov.pcso.fas.audit.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.StringJoiner;

/**
 * Hash chain for tamper evidence (F §7): {@code hash = SHA-256(prev_hash || canonical(event))}. Changing,
 * deleting or reordering any stored event breaks every later hash, which {@link AuditVerifier} detects.
 *
 * <p>The canonical form is a fixed field order joined by the ASCII unit separator, with an explicit null
 * marker, so {@code null} and {@code ""} hash differently.
 */
public final class AuditHashing {

    public static final byte[] GENESIS = new byte[32];
    private static final String SEP = "\u001F";
    private static final String NULL = "␀";

    private AuditHashing() {
    }

    public static String canonical(StoredAuditEvent e) {
        var j = new StringJoiner(SEP);
        for (Object field : new Object[] {
                e.seq(), e.publicId(), e.occurredAt(), e.actorUserId(), e.actorOid(), e.actorName(), e.clientIp(),
                e.userAgent(), e.sessionRef(), e.correlationId(), e.module(), e.submodule(), e.action(), e.objectType(),
                e.objectId(), e.transactionRef(), e.outcome(), e.severity(), e.reason(), e.alert(), e.beforeJson(),
                e.afterJson() }) {
            j.add(field == null ? NULL : field.toString());
        }
        return j.toString();
    }

    public static byte[] chain(byte[] prevHash, StoredAuditEvent event) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            md.update(prevHash);
            md.update(canonical(event).getBytes(StandardCharsets.UTF_8));
            return md.digest();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
