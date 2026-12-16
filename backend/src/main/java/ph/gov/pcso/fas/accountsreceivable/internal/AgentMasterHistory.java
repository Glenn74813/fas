package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The agent master file's history (TOR 25.1.2, increment 181): every change to an agent, from the provider's master file
 * upload or the screen, with the date it takes effect, the values before and after (in the master file's columns) and its
 * status. Changes apply prospectively: one dated today or earlier is applied when the upload is approved; one dated later
 * is kept as SCHEDULED and applied on its date by {@link AgentMasterScheduleJob}; a later change to the same agency
 * before that date SUPERSEDES it.
 */
@Component
class AgentMasterHistory {

    static final String APPLIED = "APPLIED";
    static final String SCHEDULED = "SCHEDULED";
    static final String SUPERSEDED = "SUPERSEDED";
    static final String FAILED = "FAILED";

    private static final TypeReference<LinkedHashMap<String, String>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final BusinessClock clock;

    AgentMasterHistory(JdbcClient jdbc, ObjectMapper json, BusinessClock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** One change. {@code kind}: NEW, UPDATE, DEACTIVATE or REACTIVATE; {@code source}: UPLOAD or SCREEN. */
    record Change(long id, String agencyCode, String kind, LocalDate effectiveDate, Map<String, String> values, Map<String, String> before,
            String source, String importJob, String status, String problem, Instant recordedAt, Instant appliedAt) {
    }

    /** What the change does, from the agent's values before (none: a new agent) and after. */
    static String kind(Map<String, String> before, Map<String, String> after) {
        if (before == null) {
            return "NEW";
        }
        var was = before.getOrDefault("status", "");
        var now = after.getOrDefault("status", "");
        if ("ACTIVE".equalsIgnoreCase(was) && "INACTIVE".equalsIgnoreCase(now)) {
            return "DEACTIVATE";
        }
        if ("INACTIVE".equalsIgnoreCase(was) && "ACTIVE".equalsIgnoreCase(now)) {
            return "REACTIVATE";
        }
        return "UPDATE";
    }

    long record(String agencyCode, LocalDate effective, Map<String, String> values, Map<String, String> before, String source, String importJob,
            String status) {
        var by = RequestContext.current() == null ? null : RequestContext.current().actorUserId();
        return jdbc.sql("""
                INSERT INTO ar.agent_master_change (agency_code, change_kind, effective_date, values_json, before_json, source, import_job,
                    status, recorded_by, recorded_at, applied_at)
                OUTPUT INSERTED.id
                VALUES (:c, :k, :e, :v, :b, :s, :j, :st, :by, :at, :ap)""")
                .param("c", agencyCode).param("k", kind(before, values)).param("e", effective).param("v", write(values))
                .param("b", before == null ? null : write(before)).param("s", source).param("j", importJob).param("st", status)
                .param("by", by).param("at", java.sql.Timestamp.from(clock.now()))
                .param("ap", APPLIED.equals(status) ? java.sql.Timestamp.from(clock.now()) : null)
                .query(Long.class).single();
    }

    /** Scheduled changes of the agency that a newer change replaces before their date; returns how many. */
    int supersedeScheduled(String agencyCode) {
        return jdbc.sql("UPDATE ar.agent_master_change SET status = 'SUPERSEDED' WHERE agency_code = :c AND status = 'SCHEDULED'")
                .param("c", agencyCode).update();
    }

    /** Scheduled changes whose date has come, oldest first. */
    List<Change> due(LocalDate today) {
        return select("WHERE status = 'SCHEDULED' AND effective_date <= :d ORDER BY effective_date, id", Map.of("d", today));
    }

    List<Change> scheduled() {
        return select("WHERE status = 'SCHEDULED' ORDER BY effective_date, agency_code, id", Map.of());
    }

    List<Change> forAgency(String agencyCode) {
        return select("WHERE agency_code = :c ORDER BY effective_date DESC, id DESC", Map.of("c", agencyCode));
    }

    long countForJob(String importJob) {
        return jdbc.sql("SELECT COUNT(*) FROM ar.agent_master_change WHERE import_job = :j").param("j", importJob).query(Long.class).single();
    }

    List<Change> forJob(String importJob, int limit) {
        return select("WHERE import_job = :j ORDER BY agency_code, id", Map.of("j", importJob)).stream().limit(limit).toList();
    }

    /** A scheduled change applied on its date: the values as they stood just before it, and after. */
    void applied(long id, Map<String, String> before, Map<String, String> after) {
        jdbc.sql("""
                UPDATE ar.agent_master_change SET status = 'APPLIED', applied_at = :at, before_json = :b, values_json = :v, change_kind = :k
                WHERE id = :id AND status = 'SCHEDULED'""")
                .param("at", java.sql.Timestamp.from(clock.now())).param("b", before == null ? null : write(before)).param("v", write(after))
                .param("k", kind(before, after)).param("id", id).update();
    }

    void failed(long id, String problem) {
        jdbc.sql("UPDATE ar.agent_master_change SET status = 'FAILED', problem = :p WHERE id = :id AND status = 'SCHEDULED'")
                .param("p", problem == null ? "Could not be applied" : problem.length() > 1000 ? problem.substring(0, 1000) : problem)
                .param("id", id).update();
    }

    private List<Change> select(String where, Map<String, Object> params) {
        var sql = jdbc.sql("""
                SELECT id, agency_code, change_kind, effective_date, values_json, before_json, source, import_job, status, problem, recorded_at,
                    applied_at FROM ar.agent_master_change""" + " " + where);
        for (var p : params.entrySet()) {
            sql = sql.param(p.getKey(), p.getValue());
        }
        return sql.query((rs, n) -> new Change(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class),
                read(rs.getString(5)), rs.getString(6) == null ? null : read(rs.getString(6)), rs.getString(7), rs.getString(8), rs.getString(9),
                rs.getString(10), rs.getTimestamp(11).toInstant(), rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant())).list();
    }

    private String write(Map<String, String> m) {
        try {
            return json.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> read(String s) {
        try {
            return json.readValue(s, MAP);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
