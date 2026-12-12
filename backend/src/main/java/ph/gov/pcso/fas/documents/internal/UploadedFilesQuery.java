package ph.gov.pcso.fas.documents.internal;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.UploadedFilesApi;

/** The stored files as upload records, read from the attachment table (kept for good: records retention). */
@Component
class UploadedFilesQuery implements UploadedFilesApi {

    private final JdbcClient jdbc;

    UploadedFilesQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<UploadedFile> uploads(Instant from, Instant to, String ownerType, Long uploadedBy, String text, int limit) {
        var sql = new StringBuilder("""
                SELECT TOP (:limit) a.public_id, a.owner_type, a.owner_ref, a.file_name, a.content_type, a.size_bytes, a.sha256, a.uploaded_by,
                       u.display_name, a.uploaded_at
                FROM doc.attachment a LEFT JOIN iam.fas_user u ON u.id = a.uploaded_by WHERE 1 = 1""");
        if (from != null) {
            sql.append(" AND a.uploaded_at >= :from");
        }
        if (to != null) {
            sql.append(" AND a.uploaded_at < :to");
        }
        if (ownerType != null && !ownerType.isBlank()) {
            sql.append(" AND a.owner_type = :ownerType");
        }
        if (uploadedBy != null) {
            sql.append(" AND a.uploaded_by = :by");
        }
        if (text != null && !text.isBlank()) {
            sql.append(" AND a.file_name LIKE :text");
        }
        sql.append(" ORDER BY a.uploaded_at DESC, a.id DESC");
        var q = jdbc.sql(sql.toString()).param("limit", Math.max(1, Math.min(limit, 5000)));
        if (from != null) {
            q = q.param("from", LocalDateTime.ofInstant(from, ZoneOffset.UTC));
        }
        if (to != null) {
            q = q.param("to", LocalDateTime.ofInstant(to, ZoneOffset.UTC));
        }
        if (ownerType != null && !ownerType.isBlank()) {
            q = q.param("ownerType", ownerType.trim());
        }
        if (uploadedBy != null) {
            q = q.param("by", uploadedBy);
        }
        if (text != null && !text.isBlank()) {
            q = q.param("text", "%" + text.trim().replace("[", "[[]").replace("%", "[%]").replace("_", "[_]") + "%");
        }
        return q.query((rs, n) -> new UploadedFile(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getLong(6), rs.getString(7).trim(), (Long) rs.getObject(8, Long.class), rs.getString(9),
                rs.getObject(10, LocalDateTime.class).toInstant(ZoneOffset.UTC))).list();
    }
}
