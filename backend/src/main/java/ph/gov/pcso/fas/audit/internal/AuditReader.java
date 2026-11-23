package ph.gov.pcso.fas.audit.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Read side of {@code aud.audit_event}: filtered, paged queries and an ordered scan for chain verification. */
@Component
public class AuditReader {

    private final JdbcClient jdbc;

    AuditReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Filter(Instant from, Instant to, String module, String action, Long actorUserId, String objectType,
            String objectId) {
    }

    public record Row(StoredAuditEvent event, byte[] prevHash, byte[] hash) {
    }

    public List<StoredAuditEvent> search(Filter f, int page, int size) {
        var where = new ArrayList<String>();
        var sql = new StringBuilder("SELECT * FROM aud.audit_event");
        if (f.from() != null) where.add("occurred_at >= :from");
        if (f.to() != null) where.add("occurred_at < :to");
        if (f.module() != null) where.add("module = :module");
        if (f.action() != null) where.add("action = :action");
        if (f.actorUserId() != null) where.add("actor_user_id = :actor");
        if (f.objectType() != null) where.add("object_type = :objectType");
        if (f.objectId() != null) where.add("object_id = :objectId");
        if (!where.isEmpty()) sql.append(" WHERE ").append(String.join(" AND ", where));
        sql.append(" ORDER BY seq DESC OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY");
        var spec = jdbc.sql(sql.toString());
        if (f.from() != null) spec = spec.param("from", LocalDateTime.ofInstant(f.from(), ZoneOffset.UTC));
        if (f.to() != null) spec = spec.param("to", LocalDateTime.ofInstant(f.to(), ZoneOffset.UTC));
        if (f.module() != null) spec = spec.param("module", f.module());
        if (f.action() != null) spec = spec.param("action", f.action());
        if (f.actorUserId() != null) spec = spec.param("actor", f.actorUserId());
        if (f.objectType() != null) spec = spec.param("objectType", f.objectType());
        if (f.objectId() != null) spec = spec.param("objectId", f.objectId());
        return spec.param("offset", (long) page * size).param("size", size)
                .query((rs, n) -> map(rs)).list();
    }

    /** Streams every event in chain order. Used by verification; memory use is one row at a time. */
    public void scan(Consumer<Row> consumer) {
        jdbc.sql("SELECT * FROM aud.audit_event ORDER BY seq").query(rs -> {
            consumer.accept(new Row(map(rs), rs.getBytes("prev_hash"), rs.getBytes("hash")));
        });
    }

    public long headSeq() {
        return jdbc.sql("SELECT last_seq FROM aud.audit_chain_head WHERE id = 1").query(Long.class).single();
    }

    public byte[] headHash() {
        return jdbc.sql("SELECT last_hash FROM aud.audit_chain_head WHERE id = 1").query((rs, n) -> rs.getBytes(1)).single();
    }

    static UUID uuid(String s) {
        return s == null ? null : UUID.fromString(s);
    }

    static StoredAuditEvent map(ResultSet rs) throws SQLException {
        return new StoredAuditEvent(
                rs.getLong("seq"),
                uuid(rs.getString("public_id")),
                rs.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                (Long) rs.getObject("actor_user_id", Long.class),
                uuid(rs.getString("actor_oid")),
                rs.getString("actor_name"),
                rs.getString("client_ip"),
                rs.getString("user_agent"),
                rs.getString("session_ref"),
                rs.getString("correlation_id"),
                rs.getString("module"),
                rs.getString("submodule"),
                rs.getString("action"),
                rs.getString("object_type"),
                rs.getString("object_id"),
                rs.getString("transaction_ref"),
                rs.getString("outcome"),
                rs.getString("severity"),
                rs.getString("reason"),
                rs.getBoolean("alert"),
                rs.getString("before_json"),
                rs.getString("after_json"));
    }
}
