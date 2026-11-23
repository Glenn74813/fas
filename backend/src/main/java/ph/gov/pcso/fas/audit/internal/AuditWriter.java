package ph.gov.pcso.fas.audit.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Appends to the audit hash chain. The chain head row is locked ({@code UPDLOCK, HOLDLOCK}) for the rest of the
 * caller's transaction, which serializes audit writes and gives every event a gap-free sequence number. That is
 * a deliberate throughput limit: it is measured in load tests (RK-T04) and can be split into per-module chains
 * if it becomes a bottleneck.
 *
 * <p>UUIDs are bound as strings (SQL Server converts them to {@code uniqueidentifier}) so the code does not depend on
 * JDBC driver support for {@code java.util.UUID}.
 */
@Component
public class AuditWriter {

    private static final Pattern SECRET_KEY = Pattern.compile("(?i).*(password|secret|token|credential|apikey|api_key).*");

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final BusinessClock clock;

    AuditWriter(JdbcClient jdbc, ObjectMapper json, BusinessClock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public void append(AuditEntry entry) {
        var head = jdbc.sql("SELECT last_seq, last_hash FROM aud.audit_chain_head WITH (UPDLOCK, HOLDLOCK) WHERE id = 1")
                .query((rs, n) -> Map.entry(rs.getLong(1), rs.getBytes(2))).single();
        var ctx = RequestContext.current();
        var event = new StoredAuditEvent(
                head.getKey() + 1,
                UUID.randomUUID(),
                clock.now().truncatedTo(ChronoUnit.MILLIS), // datetime2(3) precision, so the hash re-verifies
                ctx.actorUserId(), ctx.actorOid(), ctx.actorName(), ctx.clientIp(), ctx.userAgent(), ctx.sessionRef(),
                ctx.correlationId(),
                entry.module(), entry.submodule(), entry.action(), entry.objectType(), entry.objectId(),
                entry.transactionRef(), entry.outcome().name(), entry.severity().name(), entry.reason(), entry.alert(),
                toJson(entry.before()), toJson(entry.after()));
        var hash = AuditHashing.chain(head.getValue(), event);

        jdbc.sql("""
                INSERT INTO aud.audit_event (seq, public_id, occurred_at, actor_user_id, actor_oid, actor_name, client_ip,
                    user_agent, session_ref, correlation_id, module, submodule, action, object_type, object_id,
                    transaction_ref, outcome, severity, reason, alert, before_json, after_json, prev_hash, hash)
                VALUES (:seq, :publicId, :occurredAt, :actorUserId, :actorOid, :actorName, :clientIp, :userAgent,
                    :sessionRef, :correlationId, :module, :submodule, :action, :objectType, :objectId, :transactionRef,
                    :outcome, :severity, :reason, :alert, :beforeJson, :afterJson, :prevHash, :hash)
                """)
                .param("seq", event.seq())
                .param("publicId", event.publicId().toString())
                .param("occurredAt", LocalDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC))
                .param("actorUserId", event.actorUserId())
                .param("actorOid", event.actorOid() == null ? null : event.actorOid().toString())
                .param("actorName", event.actorName())
                .param("clientIp", event.clientIp())
                .param("userAgent", event.userAgent())
                .param("sessionRef", event.sessionRef())
                .param("correlationId", event.correlationId())
                .param("module", event.module())
                .param("submodule", event.submodule())
                .param("action", event.action())
                .param("objectType", event.objectType())
                .param("objectId", event.objectId())
                .param("transactionRef", event.transactionRef())
                .param("outcome", event.outcome())
                .param("severity", event.severity())
                .param("reason", event.reason())
                .param("alert", event.alert())
                .param("beforeJson", event.beforeJson())
                .param("afterJson", event.afterJson())
                .param("prevHash", head.getValue())
                .param("hash", hash)
                .update();
        jdbc.sql("UPDATE aud.audit_chain_head SET last_seq = :seq, last_hash = :hash WHERE id = 1")
                .param("seq", event.seq()).param("hash", hash).update();
    }

    String toJson(Object snapshot) {
        if (snapshot == null) {
            return null;
        }
        try {
            JsonNode tree = json.valueToTree(snapshot);
            mask(tree);
            return json.writeValueAsString(tree);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Audit snapshot is not serializable: " + snapshot.getClass(), ex);
        }
    }

    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            for (Iterator<Map.Entry<String, JsonNode>> it = obj.fields(); it.hasNext(); ) {
                var field = it.next();
                if (SECRET_KEY.matcher(field.getKey()).matches()) {
                    field.setValue(obj.textNode("***"));
                } else {
                    mask(field.getValue());
                }
            }
        } else if (node != null && node.isArray()) {
            node.forEach(AuditWriter::mask);
        }
    }
}
