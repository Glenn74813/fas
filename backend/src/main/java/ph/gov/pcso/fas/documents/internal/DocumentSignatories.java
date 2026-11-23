package ph.gov.pcso.fas.documents.internal;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.DocumentFormat;

/**
 * Who prepared, submitted, checked, approved, issued, accepted and posted a document, for its printed signature blocks:
 * from the audit trail (each action's last word: DRAFTED, SUBMITTED, APPROVED, ISSUED, ACCEPTED, POSTED …) and from its
 * latest approval (who sent it and who approved each step). With two or more approving steps the first is "checked" and
 * the last "approved". A document that posts on approval has its approver as the poster.
 */
@Component
class DocumentSignatories {

    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

    private final JdbcClient jdbc;

    DocumentSignatories(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<String, Object> of(DocumentDataSource.Trail trail) {
        var out = new HashMap<String, Object>();
        var refs = trail.refs().stream().filter(r -> r != null && !r.isBlank() && r.length() <= 100).distinct().toList();
        if (refs.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                SELECT a.occurred_at, COALESCE(u.display_name, a.actor_name), a.action FROM aud.audit_event a
                LEFT JOIN iam.fas_user u ON u.id = a.actor_user_id
                WHERE a.object_id IN (:refs) AND a.outcome = 'SUCCESS' ORDER BY a.seq""").param("refs", refs).query(rs -> {
                    var parts = rs.getString(3).toUpperCase(Locale.ROOT).split("_");
                    var field = switch (parts[parts.length - 1]) {
                        case "DRAFTED", "CREATED", "PREPARED", "OPENED", "COPIED" -> "prepared";
                        case "SUBMITTED", "REQUESTED" -> "submitted";
                        case "CHECKED", "CERTIFIED", "VERIFIED", "INSPECTED" -> "checked";
                        case "APPROVED" -> "approved";
                        case "ISSUED", "RELEASED" -> "issued";
                        case "ACCEPTED", "ACKNOWLEDGED", "RECEIVED" -> "accepted";
                        case "POSTED", "PAID" -> "posted";
                        default -> null;
                    };
                    if (field != null && rs.getString(2) != null) {
                        if (!"prepared".equals(field) || !out.containsKey("preparedBy")) {
                            put(out, field, rs.getString(2), rs.getObject(1, LocalDateTime.class));
                        }
                    }
                });
        if (!trail.workflowTypes().isEmpty()) {
            var instance = jdbc.sql("""
                    SELECT TOP 1 i.id, u.display_name, i.started_at FROM wf.workflow_instance i JOIN iam.fas_user u ON u.id = i.initiator_user_id
                    WHERE i.document_type IN (:types) AND i.document_ref IN (:refs) ORDER BY i.started_at DESC, i.id DESC""")
                    .param("types", trail.workflowTypes()).param("refs", refs)
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDateTime.class)}).optional();
            instance.ifPresent(i -> {
                put(out, "submitted", (String) i[1], (LocalDateTime) i[2]);
                var steps = jdbc.sql("""
                        SELECT t.step_name, a.display_name, f.display_name, t.acted_at FROM wf.approval_task t
                        LEFT JOIN iam.fas_user a ON a.id = t.acted_by LEFT JOIN iam.fas_user f ON f.id = t.acted_for
                        WHERE t.instance_id = :i AND t.status = 'APPROVED' AND t.acted_at IS NOT NULL ORDER BY t.step_no, t.acted_at""").param("i", i[0])
                        .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2) + (rs.getString(3) == null ? "" : " for " + rs.getString(3)),
                                rs.getObject(4, LocalDateTime.class)}).list();
                var approvals = new ArrayList<Map<String, Object>>();
                for (var s : steps) {
                    approvals.add(Map.of("step", s[0], "name", s[1], "date", date((LocalDateTime) s[2])));
                }
                out.put("approvals", approvals);
                if (!steps.isEmpty()) {
                    var last = steps.get(steps.size() - 1);
                    put(out, "approved", (String) last[1], (LocalDateTime) last[2]);
                    if (steps.size() > 1) {
                        put(out, "checked", (String) steps.get(0)[1], (LocalDateTime) steps.get(0)[2]);
                    }
                }
            });
        }
        out.putIfAbsent("preparedBy", out.get("submittedBy"));
        out.putIfAbsent("preparedOn", out.get("submittedOn"));
        out.putIfAbsent("preparedBy", out.get("issuedBy"));
        out.putIfAbsent("preparedOn", out.get("issuedOn"));
        out.putIfAbsent("postedBy", out.get("approvedBy"));
        out.putIfAbsent("postedOn", out.get("approvedOn"));
        out.values().removeIf(java.util.Objects::isNull);
        return out;
    }

    private static void put(Map<String, Object> out, String field, String name, LocalDateTime utc) {
        out.put(field + "By", name);
        out.put(field + "On", date(utc));
    }

    private static String date(LocalDateTime utc) {
        return utc == null ? "" : DocumentFormat.date(utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(MANILA).toLocalDate());
    }
}
