package ph.gov.pcso.fas.documents.internal;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.Lifecycle;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;

/**
 * A document's history in the shared lifecycle (MP 5.2): what happened to it, when, by whom and why, from its approval
 * instances (each submission, step and outcome) and the audit trail, each event with its {@link Lifecycle.Stage}. A
 * document may be named by several references: its ID and, once numbered, its number.
 */
@Service
class DocumentTimelineService {

    static final String AUDIT = "aud:audit:read";
    private static final Set<String> ABBREVIATIONS = Set.of("DV", "IAR", "JEV", "PO", "PR", "RIS", "OR", "AR", "AP", "BIR", "FX", "ADA", "PPE", "SI");

    private final JdbcClient jdbc;
    private final List<DocumentDataSource> sources;
    private final AccessGuard access;

    DocumentTimelineService(JdbcClient jdbc, List<DocumentDataSource> sources, AccessGuard access) {
        this.jdbc = jdbc;
        this.sources = sources;
        this.access = access;
    }

    record Event(Instant at, String stage, String stageLabel, String what, String who, String note, String source) {
    }

    record Timeline(List<String> refs, String currentStage, String currentStageLabel, List<Event> events) {
    }

    /**
     * @param workflowTypes the document's approval workflows (e.g. {@code AP_DV}, {@code AP_DV_CANCEL})
     * @param refs          its ID and any number it was given
     */
    public Timeline timeline(List<String> workflowTypes, List<String> refs) {
        var types = workflowTypes == null ? List.<String>of() : workflowTypes.stream().map(t -> t.trim().toUpperCase(Locale.ROOT)).filter(t -> !t.isEmpty()).toList();
        var ids = new LinkedHashSet<String>();
        (refs == null ? List.<String>of() : refs).stream().map(String::trim).filter(r -> !r.isEmpty() && r.length() <= 100).forEach(ids::add);
        if (types.isEmpty() || ids.isEmpty() || ids.size() > 5 || types.size() > 8) {
            throw new Errors.RuleViolation("INVALID_REQUEST", "Name the document's workflow types (up to 8) and its references (up to 5)");
        }
        var scopes = requireAccess(types);
        // documents approved under their own ID that belong to this one's history (e.g. a check's void after release)
        var given = List.copyOf(ids);
        for (var t : types) {
            for (var s : sources) {
                s.relatedRefs(t, given).stream().filter(r -> r != null && !r.isBlank() && r.length() <= 100).limit(50).forEach(ids::add);
            }
        }
        var events = new ArrayList<Event>();
        var instances = jdbc.sql("""
                SELECT i.id, d.name, i.status, i.started_at, i.completed_at, i.outcome_reason, u.display_name, i.document_type,
                    i.org_unit_id, i.fund_code
                FROM wf.workflow_instance i JOIN wf.workflow_definition d ON d.id = i.definition_id JOIN iam.fas_user u ON u.id = i.initiator_user_id
                WHERE i.document_type IN (:types) AND i.document_ref IN (:refs) ORDER BY i.started_at""")
                .param("types", types).param("refs", List.copyOf(ids)).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, LocalDateTime.class), rs.getObject(5, LocalDateTime.class), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getObject(9, Long.class), rs.getString(10)}).list();
        requireInScope(scopes, instances);
        for (var i : instances) {
            events.add(event(utc(i[3]), Lifecycle.Stage.PENDING_APPROVAL, "Sent for approval: " + i[1], (String) i[6], null, "workflow"));
            jdbc.sql("""
                    SELECT t.step_no, t.step_name, t.status, t.acted_at, t.comment, a.display_name, f.display_name
                    FROM wf.approval_task t LEFT JOIN iam.fas_user a ON a.id = t.acted_by LEFT JOIN iam.fas_user f ON f.id = t.acted_for
                    WHERE t.instance_id = :i AND t.acted_at IS NOT NULL ORDER BY t.step_no""").param("i", i[0]).query(rs -> {
                        var status = rs.getString(3);
                        var who = rs.getString(6) + (rs.getString(7) == null ? "" : " for " + rs.getString(7));
                        events.add(event(rs.getObject(4, LocalDateTime.class).toInstant(ZoneOffset.UTC), stageOfTask(status),
                                "Step " + rs.getInt(1) + " (" + rs.getString(2) + "): " + status.toLowerCase(Locale.ROOT), who, rs.getString(5), "workflow"));
                    });
            if (i[4] != null && !"IN_PROGRESS".equals(i[2])) {
                events.add(event(utc(i[4]), Lifecycle.of((String) i[2]), "Approval " + ((String) i[2]).toLowerCase(Locale.ROOT).replace('_', ' '), null,
                        (String) i[5], "workflow"));
            }
        }
        jdbc.sql("""
                SELECT a.occurred_at, COALESCE(u.display_name, a.actor_name), a.action, a.reason FROM aud.audit_event a
                LEFT JOIN iam.fas_user u ON u.id = a.actor_user_id
                WHERE a.object_id IN (:refs) AND a.outcome = 'SUCCESS' ORDER BY a.seq""").param("refs", List.copyOf(ids)).query(rs -> {
                    var action = rs.getString(3);
                    events.add(event(rs.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC), Lifecycle.ofAction(action), words(action),
                            rs.getString(2), rs.getString(4), "audit"));
                });
        events.sort(Comparator.comparing(Event::at));
        var current = events.stream().map(e -> Lifecycle.Stage.valueOf(e.stage())).filter(s -> s != Lifecycle.Stage.RECORDED)
                .reduce((a, b) -> b).orElse(Lifecycle.Stage.DRAFT);
        return new Timeline(List.copyOf(ids), current.name(), current.label(), events);
    }

    /** The shared stages, for showing any module's status in one vocabulary. */
    public List<String[]> stages() {
        return java.util.Arrays.stream(Lifecycle.Stage.values()).map(s -> new String[] {s.name(), s.label()}).toList();
    }

    /** The reader's scope per workflow type, or null when every document is visible (the audit permission). */
    private Map<String, Scoped> requireAccess(List<String> types) {
        if (!access.scopeOf(AUDIT).isEmpty()) {
            return null; // SYSTEM permission: only head office holds it
        }
        var permissions = new HashMap<String, String>();
        sources.forEach(s -> permissions.putAll(s.timelinePermissions()));
        var out = new HashMap<String, Scoped>();
        for (var t : types) {
            var p = permissions.get(t);
            if (p == null) {
                access.require(AUDIT);
            } else {
                out.put(t, new Scoped(p, access.requireAny(p)));
            }
        }
        return out.values().stream().allMatch(s -> s.scope().everything()) ? null : out;
    }

    private record Scoped(String permission, DataScope scope) {
    }

    /**
     * A branch reader sees a document's history only when its approvals are of their offices (wf.workflow_instance
     * org_unit_id / fund_code); a document never sent for approval has no office here, so it answers 404 (Inc 166).
     */
    private void requireInScope(Map<String, Scoped> scopes, List<Object[]> instances) {
        if (scopes == null) {
            return;
        }
        var first = scopes.values().iterator().next();
        if (instances.isEmpty()) {
            throw access.outOfScope(first.permission(), "Document");
        }
        for (var i : instances) {
            var s = scopes.get((String) i[7]);
            if (s != null && !s.scope().allows((Long) i[8], (String) i[9])) {
                throw access.outOfScope(s.permission(), "Document");
            }
        }
    }

    private static Lifecycle.Stage stageOfTask(String status) {
        return switch (status) {
            case "APPROVED" -> Lifecycle.Stage.APPROVED;
            case "REJECTED" -> Lifecycle.Stage.REJECTED;
            case "RETURNED" -> Lifecycle.Stage.RETURNED;
            case "CANCELLED" -> Lifecycle.Stage.CANCELLED;
            default -> Lifecycle.Stage.PENDING_APPROVAL;
        };
    }

    private static Event event(Instant at, Lifecycle.Stage stage, String what, String who, String note, String source) {
        return new Event(at, stage.name(), stage.label(), what, who, note, source);
    }

    /** DV_CANCEL_REQUESTED → "DV cancel requested". */
    static String words(String action) {
        var parts = action.toLowerCase(Locale.ROOT).split("_");
        var out = new ArrayList<String>();
        for (int i = 0; i < parts.length; i++) {
            var p = parts[i];
            out.add(ABBREVIATIONS.contains(p.toUpperCase(Locale.ROOT)) ? p.toUpperCase(Locale.ROOT) : i == 0 ? Character.toUpperCase(p.charAt(0)) + p.substring(1) : p);
        }
        return String.join(" ", out);
    }

    private static Instant utc(Object localDateTime) {
        return ((LocalDateTime) localDateTime).toInstant(ZoneOffset.UTC);
    }
}
