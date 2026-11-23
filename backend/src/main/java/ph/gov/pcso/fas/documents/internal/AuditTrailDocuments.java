package ph.gov.pcso.fas.documents.internal;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The audit trail of a period as a printed report and CSV (RMC 5-2021 Annex B item 8: an activity log of all transactions
 * and activities that can be printed). Reading it needs the audit read permission; up to {@value #MAX_ROWS} events per
 * print, so a long period is printed in parts.
 */
@Component
class AuditTrailDocuments extends ReportDocuments {

    static final int MAX_ROWS = 5000;
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm:ss a", Locale.ENGLISH);

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;

    AuditTrailDocuments(JdbcClient jdbc, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("AUDIT_TRAIL", "Audit trail (activity log)", "a period, from:to (e.g. 2026-11-01:2026-11-10); module= to limit to a module",
                List.of("periodLabel", "module", "rows[seq, at, user, module, action, object, reference, outcome, reason]", "count", "limitNote", "copyLabel",
                        "printedBy", "printedAt"),
                this::trail));
    }

    private Map<String, Object> trail(Request r) {
        access.require(DocumentTimelineService.AUDIT);
        var p = r.period();
        var manila = ZoneId.of("Asia/Manila");
        var from = p[0].atStartOfDay(manila).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        var to = p[1].plusDays(1).atStartOfDay(manila).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        var module = r.param("module");
        var rows = jdbc.sql("""
                SELECT TOP (:max) a.seq, a.occurred_at, COALESCE(u.display_name, a.actor_name), a.module, a.action, a.object_type, a.object_id,
                    a.transaction_ref, a.outcome, a.reason
                FROM aud.audit_event a LEFT JOIN iam.fas_user u ON u.id = a.actor_user_id
                WHERE a.occurred_at >= :from AND a.occurred_at < :to AND (:module IS NULL OR a.module = :module)
                ORDER BY a.seq""").param("max", MAX_ROWS + 1).param("from", from).param("to", to).param("module", module)
                .query((rs, n) -> row("seq", rs.getLong(1), "at", AT.format(rs.getObject(2, LocalDateTime.class).atOffset(ZoneOffset.UTC).atZoneSameInstant(manila)),
                        "user", rs.getString(3), "module", rs.getString(4), "action", DocumentTimelineService.words(rs.getString(5)), "object",
                        text(rs.getString(6)) + (rs.getString(7) == null ? "" : " " + rs.getString(7)), "reference", rs.getString(8), "outcome",
                        rs.getString(9), "reason", rs.getString(10)))
                .list();
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("module", module == null ? "All modules" : module);
        m.put("rows", rows.size() > MAX_ROWS ? rows.subList(0, MAX_ROWS) : rows);
        m.put("count", String.valueOf(Math.min(rows.size(), MAX_ROWS)));
        m.put("limitNote", rows.size() > MAX_ROWS ? "Only the first " + MAX_ROWS + " events are shown: print a shorter period for the rest." : "");
        return m;
    }
}
