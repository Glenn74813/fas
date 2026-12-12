package ph.gov.pcso.fas.integration.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The connectors to PCSO's own systems (increment 100; TOR 9.1, 27.3.1, 27.3.2; CL-033, CL-034, CL-047): CSIS, the HRIS
 * and the lottery sales system. Each feed is pulled for a business date, on its daily schedule or on demand, from its
 * source (the system's endpoint or, until PCSO supplies the interfaces, the built-in simulator). Every record is checked
 * against the published format and the feed's rules, kept once by the sender's record ID (a record received again is a
 * duplicate and is not posted twice), handed to its module through the module's published API, or put in the rejected
 * queue with the reasons, where it is retried after the master data is corrected or closed with a reason. Each run keeps
 * the sender's control figures and reconciles them with what was received, posted, rejected and skipped. Records are
 * posted as the feed's account, so the uploads and vouchers show who sent them and another person approves them.
 */
@Service
class PcsoFeedService {

    private static final Logger log = LoggerFactory.getLogger(PcsoFeedService.class);

    static final String READ = "intg:feed:read";
    static final String RUN = "intg:feed:run";
    static final String MANAGE = "intg:feed:manage";
    static final String MODULE = "integration";

    /** The permissions the feed's account needs to post each feed's records. */
    static final Map<String, List<String>> POSTING_PERMISSIONS = Map.of(
            "CSIS", List.of("ap:dv:create"),
            "HRIS", List.of("imp:job:upload", "acct:journal:create"),
            "LOTTERY", List.of("imp:job:upload", "rev:sales:upload", "rev:prize:upload"));

    record FeedView(String code, String name, String systemName, String sourceKind, String endpointUrl, String messageFormat, boolean enabled,
            String pullTime, int lookbackDays, UUID runAsUserId, String runAsName, LocalDate lastBusinessDate, Instant lastRunAt, long openRejected,
            BigDecimal openRejectedAmount, String lastRunStatus, String lastReconciliation, long runs30, long posted30, String frequency, String postsTo,
            boolean simulatorAvailable, List<String> missingPermissions) {
    }

    record Settings(Boolean enabled, String sourceKind, String endpointUrl, String messageFormat, String pullTime, Integer lookbackDays, UUID runAsUserId,
            String reason) {
    }

    record RunView(UUID id, String feedCode, String trigger, LocalDate businessDate, String messageId, Instant startedAt, Instant finishedAt, String status,
            Integer declaredCount, BigDecimal declaredTotal, int receivedCount, BigDecimal receivedTotal, int postedCount, BigDecimal postedTotal,
            int rejectedCount, BigDecimal rejectedTotal, int duplicateCount, String reconciliation, String reconciliationNote, String errorMessage,
            String triggeredBy, String runAs) {
    }

    record RecordView(UUID id, String feedCode, String recordType, String recordTypeName, String sourceKey, LocalDate businessDate, BigDecimal amount,
            String summary, String status, String errors, String targetKind, String targetRef, String targetState, String targetPath, boolean targetRefused,
            int attempts, Instant receivedAt, Instant updatedAt, String resolvedBy, String resolution, Map<String, String> payload) {
    }

    record PullRequest(LocalDate from, LocalDate to) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final List<PcsoFeedSource> sources;
    private final PcsoFeedPosting posting;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final UserDirectory users;
    private final ErrorRecorder errors;
    private final org.springframework.transaction.support.TransactionTemplate tx;

    PcsoFeedService(JdbcClient jdbc, ObjectMapper json, List<PcsoFeedSource> sources, PcsoFeedPosting posting, AccessGuard access, BusinessClock clock,
            AuditTrail audit, UserDirectory users, ErrorRecorder errors, org.springframework.transaction.PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.json = json;
        this.sources = sources;
        this.posting = posting;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
        this.users = users;
        this.errors = errors;
        this.tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
    }

    /** Records an audit entry in the current transaction, or in its own when the feed runs outside one (each posting commits by itself). */
    private void audited(AuditEntry entry) {
        tx.executeWithoutResult(s -> audit.record(entry));
    }

    // --- reading ---

    private record FeedRow(String code, String name, String systemName, String sourceKind, String endpointUrl, String messageFormat, boolean enabled,
            LocalTime pullTime, int lookbackDays, Long runAs, LocalDate lastBusinessDate, LocalDateTime lastRunAt) {
    }

    private List<FeedRow> rows() {
        return jdbc.sql("""
                SELECT code, name, system_name, source_kind, endpoint_url, message_format, enabled, pull_time, lookback_days, run_as_user_id,
                       last_business_date, last_run_at FROM intg.pcso_feed ORDER BY CASE code WHEN 'LOTTERY' THEN 1 WHEN 'CSIS' THEN 2 ELSE 3 END""")
                .query((rs, n) -> new FeedRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getBoolean(7), rs.getObject(8, LocalTime.class), rs.getInt(9), (Long) rs.getObject(10, Long.class),
                        rs.getObject(11, LocalDate.class), rs.getObject(12, LocalDateTime.class)))
                .list();
    }

    private FeedRow row(String code) {
        return rows().stream().filter(r -> r.code().equals(code)).findFirst().orElseThrow(() -> new Errors.NotFound("Feed " + code));
    }

    public List<FeedView> feeds() {
        access.require(READ);
        return rows().stream().map(this::view).toList();
    }

    public FeedView feed(String code) {
        access.require(READ);
        return view(row(norm(code)));
    }

    private FeedView view(FeedRow r) {
        var since = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC).minusDays(IntegrationMapService.WINDOW_DAYS);
        var open = jdbc.sql("SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM intg.pcso_feed_record WHERE feed_code = :f AND status = 'REJECTED'")
                .param("f", r.code()).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).single();
        var last = jdbc.sql("SELECT TOP 1 status, reconciliation FROM intg.pcso_feed_run WHERE feed_code = :f ORDER BY started_at DESC, id DESC")
                .param("f", r.code()).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional();
        var activity = jdbc.sql("SELECT COUNT(*), COALESCE(SUM(posted_count), 0) FROM intg.pcso_feed_run WHERE feed_code = :f AND started_at >= :s")
                .param("f", r.code()).param("s", since).query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
        var runAs = r.runAs() == null ? Optional.<UserDirectory.UserRef>empty() : users.find(r.runAs());
        var format = PcsoFeedFormats.format(r.code());
        var missing = new ArrayList<String>();
        if (r.runAs() != null) {
            for (var p : POSTING_PERMISSIONS.getOrDefault(r.code(), List.of())) {
                if (users.holders(p, AccessGuard.Scope.ANY).stream().noneMatch(u -> u.id() == r.runAs())) {
                    missing.add(p);
                }
            }
        }
        return new FeedView(r.code(), r.name(), r.systemName(), r.sourceKind(), r.endpointUrl(), r.messageFormat(), r.enabled(), r.pullTime().toString(),
                r.lookbackDays(), runAs.map(UserDirectory.UserRef::publicId).orElse(null), runAs.map(UserDirectory.UserRef::displayName).orElse(null),
                r.lastBusinessDate(), utc(r.lastRunAt()), (long) open[0], ((BigDecimal) open[1]).setScale(2, RoundingMode.HALF_UP),
                last.map(x -> x[0]).orElse(null), last.map(x -> x[1]).orElse(null), activity[0], activity[1],
                format.map(PcsoFeedFormats.FeedFormat::frequency).orElse(""), format.map(PcsoFeedFormats.FeedFormat::postsTo).orElse(""),
                source("SIMULATOR").isPresent(), missing);
    }

    public List<PcsoFeedFormats.FeedFormat> formats() {
        access.require(READ);
        return PcsoFeedFormats.FORMATS;
    }

    /** An example message of the feed (the simulator's message of the date), in JSON or CSV. */
    public String example(String code, LocalDate date, String format) {
        access.require(READ);
        var feed = row(norm(code));
        var sim = source("SIMULATOR").orElseThrow(() -> new Errors.RuleViolation("NO_SIMULATOR", "The simulator is not available on this server"));
        try {
            return sim.fetch(feed.code(), "CSV".equalsIgnoreCase(format) ? "CSV" : "JSON", null, date == null ? clock.today().minusDays(1) : date);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public List<RunView> runs(String code, int limit) {
        access.require(READ);
        var where = code == null || code.isBlank() ? "" : " WHERE r.feed_code = :f";
        var q = jdbc.sql("SELECT TOP (:n) " + RUN_COLUMNS + " FROM intg.pcso_feed_run r" + where + " ORDER BY r.started_at DESC, r.id DESC")
                .param("n", Math.max(1, Math.min(limit, 500)));
        if (!where.isEmpty()) {
            q = q.param("f", norm(code));
        }
        return q.query((rs, n) -> runView(rs)).list();
    }

    private static final String RUN_COLUMNS = """
            r.public_id, r.feed_code, r.trigger_kind, r.business_date, r.message_id, r.started_at, r.finished_at, r.status, r.declared_count,
            r.declared_total, r.received_count, r.received_total, r.posted_count, r.posted_total, r.rejected_count, r.rejected_total, r.duplicate_count,
            r.reconciliation, r.reconciliation_note, r.error_message,
            (SELECT display_name FROM iam.fas_user u WHERE u.id = r.triggered_by), (SELECT display_name FROM iam.fas_user u WHERE u.id = r.run_as_user_id)""";

    private static RunView runView(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RunView(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                utc(rs.getObject(6, LocalDateTime.class)), utc(rs.getObject(7, LocalDateTime.class)), rs.getString(8), (Integer) rs.getObject(9, Integer.class),
                money(rs.getBigDecimal(10)), rs.getInt(11), money(rs.getBigDecimal(12)), rs.getInt(13), money(rs.getBigDecimal(14)), rs.getInt(15),
                money(rs.getBigDecimal(16)), rs.getInt(17), rs.getString(18), rs.getString(19), rs.getString(20), rs.getString(21), rs.getString(22));
    }

    public RunView run(UUID id) {
        access.require(READ);
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM intg.pcso_feed_run r WHERE r.public_id = :id").param("id", id).query((rs, n) -> runView(rs))
                .optional().orElseThrow(() -> new Errors.NotFound("Feed run"));
    }

    /** The feed's records, newest first; {@code status} REJECTED is the rejected queue; {@code runId} the records of one run. */
    public List<RecordView> records(String code, String status, UUID runId, int limit) {
        access.require(READ);
        var sql = new StringBuilder("""
                SELECT TOP (:n) x.public_id, x.feed_code, x.record_type, x.source_key, x.business_date, x.amount, x.summary, x.status, x.errors,
                       x.target_kind, x.target_id, x.target_ref, x.attempts, x.received_at, x.updated_at,
                       (SELECT display_name FROM iam.fas_user u WHERE u.id = x.resolved_by), x.resolution, x.payload
                FROM intg.pcso_feed_record x WHERE 1 = 1""");
        var params = new LinkedHashMap<String, Object>();
        params.put("n", Math.max(1, Math.min(limit, 1000)));
        if (code != null && !code.isBlank()) {
            sql.append(" AND x.feed_code = :f");
            params.put("f", norm(code));
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND x.status = :s");
            params.put("s", status.trim().toUpperCase(java.util.Locale.ROOT));
        }
        if (runId != null) {
            sql.append(" AND x.run_id = (SELECT id FROM intg.pcso_feed_run WHERE public_id = :r)");
            params.put("r", runId);
        }
        sql.append(" ORDER BY x.business_date DESC, x.id DESC");
        var q = jdbc.sql(sql.toString());
        for (var e : params.entrySet()) {
            q = q.param(e.getKey(), e.getValue());
        }
        return q.query((rs, n) -> {
            var feed = rs.getString(2);
            var type = rs.getString(3);
            var kind = rs.getString(10);
            var target = rs.getString(11);
            var st = posting.state(kind, target);
            return new RecordView(UUID.fromString(rs.getString(1)), feed, type,
                    PcsoFeedFormats.spec(feed, type).map(PcsoFeedFormats.RecordSpec::name).orElse(IntegrationMapService.readable(type)), rs.getString(4),
                    rs.getObject(5, LocalDate.class), money(rs.getBigDecimal(6)), rs.getString(7), rs.getString(8), rs.getString(9), kind, rs.getString(12),
                    st.map(PcsoFeedPosting.TargetState::state).orElse(null), st.map(PcsoFeedPosting.TargetState::path).orElse(null),
                    st.map(PcsoFeedPosting.TargetState::refused).orElse(false), rs.getInt(13), utc(rs.getObject(14, LocalDateTime.class)),
                    utc(rs.getObject(15, LocalDateTime.class)), rs.getString(16), rs.getString(17), payload(rs.getString(18)));
        }).list();
    }

    private Map<String, String> payload(String s) {
        try {
            return json.readValue(s, new TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (java.io.IOException e) {
            return Map.of();
        }
    }

    // --- settings ---

    public FeedView update(String code, Settings s) {
        access.require(MANAGE);
        var feed = row(norm(code));
        if (s == null) {
            throw new Errors.RuleViolation("SETTINGS_REQUIRED", "Give the settings");
        }
        var source = s.sourceKind() == null ? feed.sourceKind() : s.sourceKind().trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("SIMULATOR", "HTTP").contains(source)) {
            throw new Errors.RuleViolation("SOURCE_INVALID", "The source is the simulator or the system's HTTPS endpoint");
        }
        var endpoint = s.endpointUrl() == null ? feed.endpointUrl() : s.endpointUrl().isBlank() ? null : s.endpointUrl().trim();
        if ("HTTP".equals(source)) {
            if (endpoint == null || !endpoint.toLowerCase(java.util.Locale.ROOT).startsWith("https://") || endpoint.length() > 500) {
                throw new Errors.RuleViolation("ENDPOINT_INVALID", "Give the system's HTTPS address (https://…)");
            }
        }
        var format = s.messageFormat() == null ? feed.messageFormat() : s.messageFormat().trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("JSON", "CSV").contains(format)) {
            throw new Errors.RuleViolation("FORMAT_INVALID", "The format is JSON or CSV");
        }
        LocalTime pull;
        try {
            pull = s.pullTime() == null || s.pullTime().isBlank() ? feed.pullTime() : LocalTime.parse(s.pullTime().trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new Errors.RuleViolation("PULL_TIME_INVALID", "Give the time of the daily pull as hh:mm");
        }
        int lookback = s.lookbackDays() == null ? feed.lookbackDays() : s.lookbackDays();
        if (lookback < 1 || lookback > 31) {
            throw new Errors.RuleViolation("LOOKBACK_INVALID", "A scheduled pull catches up 1 to 31 business days");
        }
        Long runAs = feed.runAs();
        if (s.runAsUserId() != null) {
            var u = users.findByPublicId(s.runAsUserId()).filter(UserDirectory.UserRef::active)
                    .orElseThrow(() -> new Errors.RuleViolation("RUN_AS_INVALID", "Choose an active account for the feed"));
            runAs = u.id();
        }
        boolean enabled = s.enabled() == null ? feed.enabled() : s.enabled();
        if (enabled && runAs == null) {
            throw new Errors.RuleViolation("RUN_AS_REQUIRED", "Choose the account the feed posts as before turning on its schedule");
        }
        if (s.reason() == null || s.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give a reason for the change");
        }
        jdbc.sql("""
                UPDATE intg.pcso_feed SET enabled = :e, source_kind = :sk, endpoint_url = :u, message_format = :fmt, pull_time = :pt, lookback_days = :lb,
                       run_as_user_id = :ra, updated_by = :by, updated_at = :at, row_version = row_version + 1 WHERE code = :c""")
                .param("e", enabled).param("sk", source).param("u", endpoint).param("fmt", format).param("pt", pull).param("lb", lookback).param("ra", runAs)
                .param("by", RequestContext.current().actorUserId()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("c", feed.code())
                .update();
        var before = new LinkedHashMap<String, Object>();
        before.put("enabled", feed.enabled());
        before.put("source", feed.sourceKind());
        before.put("endpoint", feed.endpointUrl());
        before.put("format", feed.messageFormat());
        before.put("pullTime", feed.pullTime().toString());
        before.put("lookbackDays", feed.lookbackDays());
        before.put("runAs", feed.runAs());
        var after = new LinkedHashMap<String, Object>();
        after.put("enabled", enabled);
        after.put("source", source);
        after.put("endpoint", endpoint);
        after.put("format", format);
        after.put("pullTime", pull.toString());
        after.put("lookbackDays", lookback);
        after.put("runAs", runAs);
        audited(AuditEntry.of(MODULE, "feed", "PCSO_FEED_SETTINGS_CHANGED").object("PcsoFeed", feed.code()).before(before).after(after)
                .reason(s.reason().trim()).severity(AuditEntry.Severity.MEDIUM).build());
        return view(row(feed.code()));
    }

    // --- pulling ---

    /** Pulls each business date from {@code from} to {@code to} (at most 31 days, none after yesterday's), on demand. */
    public List<RunView> pull(String code, PullRequest req) {
        access.require(RUN);
        var feed = row(norm(code));
        var yesterday = clock.today().minusDays(1);
        var to = req == null || req.to() == null ? yesterday : req.to();
        var from = req == null || req.from() == null ? to : req.from();
        if (to.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "A feed can be pulled up to today's business date");
        }
        if (from.isAfter(to) || from.plusDays(31).isBefore(to)) {
            throw new Errors.RuleViolation("RANGE_INVALID", "Choose from 1 to 31 business days, the first not after the last");
        }
        var out = new ArrayList<RunView>();
        for (var d = from; !d.isAfter(to); d = d.plusDays(1)) {
            out.add(pullDate(feed, d, "ON_DEMAND", RequestContext.current().actorUserId()));
        }
        return out;
    }

    /** The scheduled pull: each feed that is on and due catches up the business dates since its last, up to yesterday. */
    int pullDue() {
        int runs = 0;
        var nowPh = clock.now().atZone(BusinessClock.BUSINESS_ZONE);
        var yesterday = clock.today().minusDays(1);
        for (var feed : rows()) {
            if (!feed.enabled() || feed.runAs() == null || nowPh.toLocalTime().isBefore(feed.pullTime())) {
                continue;
            }
            var first = feed.lastBusinessDate() == null ? yesterday.minusDays(feed.lookbackDays() - 1L) : feed.lastBusinessDate().plusDays(1);
            var floor = yesterday.minusDays(feed.lookbackDays() - 1L);
            if (first.isBefore(floor)) {
                first = floor;
            }
            for (var d = first; !d.isAfter(yesterday); d = d.plusDays(1)) {
                try {
                    pullDate(feed, d, "SCHEDULED", null);
                    runs++;
                } catch (RuntimeException e) {
                    log.error("Scheduled pull of {} for {} failed", feed.code(), d, e);
                }
            }
        }
        return runs;
    }

    private Optional<PcsoFeedSource> source(String kind) {
        return sources.stream().filter(s -> s.kind().equals(kind)).findFirst();
    }

    private RunView pullDate(FeedRow feed, LocalDate date, String trigger, Long triggeredBy) {
        if (feed.runAs() == null) {
            throw new Errors.RuleViolation("RUN_AS_REQUIRED", "Choose the account the " + feed.name() + " feed posts as (Settings) before pulling it");
        }
        var runId = UUID.randomUUID();
        var started = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        long run = jdbc.sql("""
                INSERT INTO intg.pcso_feed_run (public_id, feed_code, trigger_kind, business_date, started_at, status, triggered_by, run_as_user_id)
                OUTPUT inserted.id VALUES (:id, :f, :t, :d, :s, 'RUNNING', :by, :ra)""")
                .param("id", runId).param("f", feed.code()).param("t", trigger).param("d", date).param("s", started).param("by", triggeredBy)
                .param("ra", feed.runAs()).query(Long.class).single();
        PcsoFeedFormats.Message message;
        try {
            var source = source(feed.sourceKind()).orElseThrow(() -> new IllegalStateException(
                    "SIMULATOR".equals(feed.sourceKind()) ? "The simulator is not allowed on this server: set the system's endpoint" : "No HTTP source"));
            var body = source.fetch(feed.code(), feed.messageFormat(), feed.endpointUrl(), date);
            message = "CSV".equals(feed.messageFormat()) ? PcsoFeedFormats.fromCsv(body) : PcsoFeedFormats.fromJson(json, body);
            if (!date.equals(message.businessDate())) {
                throw new IllegalArgumentException("The message is for " + message.businessDate() + ", not " + date);
            }
        } catch (Exception e) {
            var why = PcsoFeedPosting.clip(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            jdbc.sql("UPDATE intg.pcso_feed_run SET status = 'FAILED', finished_at = :at, error_message = :m WHERE id = :id")
                    .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("m", why).param("id", run).update();
            touch(feed.code(), null);
            audited(AuditEntry.of(MODULE, "feed", "PCSO_FEED_FAILED").object("PcsoFeed", feed.code()).transactionRef(runId.toString())
                    .outcome(AuditEntry.Outcome.FAILED).severity(AuditEntry.Severity.MEDIUM).reason(date + ": " + why).alert().build());
            errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "PCSO_FEED_FAILED", why, "pcso-feed-" + feed.code().toLowerCase(java.util.Locale.ROOT),
                    "Feed " + feed.code() + " for " + date, "Run logged as failed; pull it again once the source answers", null));
            return run(runId, true);
        }
        var stored = new ArrayList<Stored>();
        int duplicates = 0;
        BigDecimal received = BigDecimal.ZERO;
        int n = 0;
        var candidates = new ArrayList<PcsoFeedPosting.Candidate>();
        var rejectedNow = new LinkedHashMap<Long, String>();
        var seen = new java.util.HashSet<String>();
        for (var r : message.records()) {
            n++;
            var amount = PcsoFeedFormats.amount(feed.code(), r);
            received = received.add(amount == null ? BigDecimal.ZERO : amount);
            var type = blank(r.get("recordType"), "UNKNOWN");
            var key = blank(r.get("recordId"), "ROW-" + runId + "-" + n);
            var existing = jdbc.sql("SELECT id, status FROM intg.pcso_feed_record WHERE feed_code = :f AND record_type = :t AND source_key = :k")
                    .param("f", feed.code()).param("t", clip(type, 20)).param("k", clip(key, 100))
                    .query((rs, i) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional();
            if (!seen.add(type + "|" + key) || existing.isPresent() && !"REJECTED".equals(existing.get()[1])) {
                duplicates++;
                continue;
            }
            var problems = new ArrayList<>(PcsoFeedFormats.check(feed.code(), r));
            if (problems.isEmpty()) {
                problems.addAll(posting.precheck(feed.code(), r));
            }
            long id = save(existing.map(x -> (Long) x[0]).orElse(null), feed.code(), clip(type, 20), clip(key, 100), run, date, r, amount, summary(feed.code(), r));
            stored.add(new Stored(id, amount));
            if (!problems.isEmpty()) {
                rejectedNow.put(id, String.join("; ", problems));
            } else {
                var fields = new LinkedHashMap<>(r);
                fields.put("businessDate", date.toString());
                candidates.add(new PcsoFeedPosting.Candidate(id, type, fields, amount));
            }
        }
        var outcomes = new LinkedHashMap<Long, PcsoFeedPosting.Outcome>();
        rejectedNow.forEach((id, why) -> outcomes.put(id, PcsoFeedPosting.Outcome.rejected(PcsoFeedPosting.clip(why))));
        outcomes.putAll(asRunAs(feed.runAs(), () -> posting.post(feed.code(), "feed:" + feed.code() + ":" + runId, message.messageId(), date, candidates, false)));
        apply(outcomes, run);
        finish(run, message, stored, outcomes, duplicates, received);
        touch(feed.code(), date);
        var view = run(runId, true);
        audited(AuditEntry.of(MODULE, "feed", "PCSO_FEED_PULLED").object("PcsoFeed", feed.code()).transactionRef(runId.toString())
                .after(Map.of("businessDate", date.toString(), "messageId", String.valueOf(message.messageId()), "received", view.receivedCount(),
                        "posted", view.postedCount(), "rejected", view.rejectedCount(), "duplicates", view.duplicateCount(),
                        "reconciliation", String.valueOf(view.reconciliation())))
                .severity("AGREES".equals(view.reconciliation()) ? AuditEntry.Severity.LOW : AuditEntry.Severity.MEDIUM).build());
        return view;
    }

    private record Stored(long id, BigDecimal amount) {
    }

    /** Retries rejected records (all of the feed's, or those named) after their master data was corrected. */
    public RunView retry(String code, List<UUID> recordIds) {
        access.require(RUN);
        var feed = row(norm(code));
        if (feed.runAs() == null) {
            throw new Errors.RuleViolation("RUN_AS_REQUIRED", "Choose the account the " + feed.name() + " feed posts as (Settings) first");
        }
        var rows = jdbc.sql("""
                SELECT id, public_id, record_type, payload, amount, business_date, status, target_kind, target_id FROM intg.pcso_feed_record
                WHERE feed_code = :f AND status IN ('REJECTED', 'POSTED') ORDER BY business_date, id""").param("f", feed.code())
                .query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getBigDecimal(5),
                        rs.getObject(6, LocalDate.class), rs.getString(7), rs.getString(8), rs.getString(9)})
                .list().stream()
                .filter(x -> recordIds == null || recordIds.isEmpty() || recordIds.contains((UUID) x[1]))
                .filter(x -> "REJECTED".equals(x[6]) || posting.state((String) x[7], (String) x[8]).map(PcsoFeedPosting.TargetState::refused).orElse(false))
                .toList();
        if (rows.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_RETRY", "No rejected records to retry");
        }
        var runId = UUID.randomUUID();
        long run = jdbc.sql("""
                INSERT INTO intg.pcso_feed_run (public_id, feed_code, trigger_kind, started_at, status, triggered_by, run_as_user_id)
                OUTPUT inserted.id VALUES (:id, :f, 'RETRY', :s, 'RUNNING', :by, :ra)""")
                .param("id", runId).param("f", feed.code()).param("s", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("by", RequestContext.current().actorUserId()).param("ra", feed.runAs()).query(Long.class).single();
        var outcomes = new LinkedHashMap<Long, PcsoFeedPosting.Outcome>();
        var byDate = new LinkedHashMap<LocalDate, List<PcsoFeedPosting.Candidate>>();
        var stored = new ArrayList<Stored>();
        BigDecimal received = BigDecimal.ZERO;
        for (var x : rows) {
            long id = (Long) x[0];
            var fields = new LinkedHashMap<>(payload((String) x[3]));
            var amount = (BigDecimal) x[4];
            stored.add(new Stored(id, amount));
            received = received.add(amount == null ? BigDecimal.ZERO : amount);
            var problems = new ArrayList<>(PcsoFeedFormats.check(feed.code(), fields));
            if (problems.isEmpty()) {
                problems.addAll(posting.precheck(feed.code(), fields));
            }
            jdbc.sql("UPDATE intg.pcso_feed_record SET run_id = :r, attempts = attempts + 1 WHERE id = :id").param("r", run).param("id", id).update();
            if (!problems.isEmpty()) {
                outcomes.put(id, PcsoFeedPosting.Outcome.rejected(PcsoFeedPosting.clip(String.join("; ", problems))));
                continue;
            }
            var date = (LocalDate) x[5];
            fields.put("businessDate", date.toString());
            byDate.computeIfAbsent(date, k -> new ArrayList<>()).add(new PcsoFeedPosting.Candidate(id, (String) x[2], fields, amount));
        }
        for (var e : byDate.entrySet()) {
            var key = "feed:" + feed.code() + ":" + runId + ":" + e.getKey();
            outcomes.putAll(asRunAs(feed.runAs(), () -> posting.post(feed.code(), key, feed.code() + "-retry-" + e.getKey(), e.getKey(), e.getValue(), true)));
        }
        apply(outcomes, run);
        finish(run, null, stored, outcomes, 0, received);
        touch(feed.code(), null);
        var view = run(runId, true);
        audited(AuditEntry.of(MODULE, "feed", "PCSO_FEED_RETRIED").object("PcsoFeed", feed.code()).transactionRef(runId.toString())
                .after(Map.of("retried", rows.size(), "posted", view.postedCount(), "rejected", view.rejectedCount())).build());
        return view;
    }

    /** Closes a rejected record without posting it (e.g. sent in error and cancelled at the source), with the reason. */
    public RecordView resolve(UUID recordId, String reason) {
        access.require(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the record is closed without posting");
        }
        var rec = jdbc.sql("SELECT id, feed_code, status, source_key FROM intg.pcso_feed_record WHERE public_id = :id").param("id", recordId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Feed record"));
        if (!"REJECTED".equals(rec[2])) {
            throw new Errors.Conflict("NOT_REJECTED", "Only a rejected record can be closed");
        }
        jdbc.sql("""
                UPDATE intg.pcso_feed_record SET status = 'RESOLVED', resolved_by = :by, resolution = :why, updated_at = :at WHERE id = :id""")
                .param("by", RequestContext.current().actorUserId()).param("why", clip(reason.trim(), 1000))
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("id", rec[0]).update();
        audited(AuditEntry.of(MODULE, "feed", "PCSO_FEED_RECORD_CLOSED").object("PcsoFeedRecord", rec[3]).reason(reason.trim())
                .severity(AuditEntry.Severity.MEDIUM).build());
        return records((String) rec[1], null, null, 1000).stream().filter(r -> r.id().equals(recordId)).findFirst().orElseThrow();
    }

    // --- helpers ---

    private <T> T asRunAs(long userId, java.util.function.Supplier<T> work) {
        var previous = RequestContext.current();
        var name = users.find(userId).map(UserDirectory.UserRef::displayName).orElse("feed account");
        RequestContext.set(previous.withActor(userId, null, name));
        try {
            return work.get();
        } finally {
            RequestContext.set(previous);
        }
    }

    private long save(Long existing, String feed, String type, String key, long run, LocalDate date, Map<String, String> record, BigDecimal amount,
            String summary) {
        String payload;
        try {
            payload = json.writeValueAsString(record);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        if (existing != null) {
            jdbc.sql("""
                    UPDATE intg.pcso_feed_record SET run_id = :r, business_date = :d, payload = :p, amount = :a, summary = :s, attempts = attempts + 1,
                           updated_at = :at WHERE id = :id""")
                    .param("r", run).param("d", date).param("p", payload).param("a", dec(amount)).param("s", summary).param("at", now).param("id", existing)
                    .update();
            return existing;
        }
        return jdbc.sql("""
                INSERT INTO intg.pcso_feed_record (public_id, feed_code, record_type, source_key, run_id, business_date, payload, amount, summary, status,
                    received_at, updated_at)
                OUTPUT inserted.id VALUES (:id, :f, :t, :k, :r, :d, :p, :a, :s, 'REJECTED', :at, :at)""")
                .param("id", UUID.randomUUID()).param("f", feed).param("t", type).param("k", key).param("r", run).param("d", date).param("p", payload)
                .param("a", dec(amount)).param("s", summary).param("at", now).query(Long.class).single();
    }

    private void apply(Map<Long, PcsoFeedPosting.Outcome> outcomes, long run) {
        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        outcomes.forEach((id, o) -> jdbc.sql("""
                UPDATE intg.pcso_feed_record SET status = :st, errors = :e, target_kind = :tk, target_id = :ti, target_ref = :tr, run_id = :r,
                       updated_at = :at WHERE id = :id""")
                .param("st", o.status()).param("e", o.errors() == null ? null : clip(o.errors(), 2000)).param("tk", o.targetKind()).param("ti", o.targetId())
                .param("tr", o.targetRef() == null ? null : clip(o.targetRef(), 100)).param("r", run).param("at", now).param("id", id).update());
    }

    /**
     * Totals the run and reconciles: the sender's declared count and total against what was received, and what was received
     * against what was posted or recorded, rejected and skipped as duplicates.
     */
    private void finish(long run, PcsoFeedFormats.Message message, List<Stored> stored, Map<Long, PcsoFeedPosting.Outcome> outcomes, int duplicates,
            BigDecimal received) {
        int posted = 0;
        int rejected = 0;
        BigDecimal postedTotal = BigDecimal.ZERO;
        BigDecimal rejectedTotal = BigDecimal.ZERO;
        for (var s : stored) {
            var o = outcomes.get(s.id());
            var a = s.amount() == null ? BigDecimal.ZERO : s.amount();
            if (o == null || "REJECTED".equals(o.status())) {
                rejected++;
                rejectedTotal = rejectedTotal.add(a);
            } else {
                posted++;
                postedTotal = postedTotal.add(a);
            }
        }
        int receivedCount = message == null ? stored.size() : message.records().size();
        var notes = new ArrayList<String>();
        if (message != null && message.recordCount() != null && message.recordCount() != receivedCount) {
            notes.add("the message declared " + message.recordCount() + " records but carried " + receivedCount);
        }
        if (message != null && message.controlTotal() != null && message.controlTotal().compareTo(received) != 0) {
            notes.add("the message declared a total of " + message.controlTotal().toPlainString() + " but its records add up to "
                    + received.setScale(2, RoundingMode.HALF_UP).toPlainString());
        }
        if (posted + rejected + duplicates != receivedCount) {
            notes.add(receivedCount + " received but " + posted + " posted, " + rejected + " rejected and " + duplicates + " duplicates");
        }
        String status = rejected > 0 ? "REJECTIONS" : "COMPLETED";
        jdbc.sql("""
                UPDATE intg.pcso_feed_run SET status = :st, finished_at = :at, message_id = :m, declared_count = :dc, declared_total = :dt,
                       received_count = :rc, received_total = :rt, posted_count = :pc, posted_total = :pt, rejected_count = :jc, rejected_total = :jt,
                       duplicate_count = :dup, reconciliation = :rec, reconciliation_note = :note WHERE id = :id""")
                .param("st", status).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("m", message == null ? null : clip(message.messageId(), 100)).param("dc", message == null ? null : message.recordCount())
                .param("dt", dec(message == null ? null : message.controlTotal()))
                .param("rc", receivedCount).param("rt", dec(received)).param("pc", posted).param("pt", dec(postedTotal)).param("jc", rejected)
                .param("jt", dec(rejectedTotal)).param("dup", duplicates).param("rec", notes.isEmpty() ? "AGREES" : "DIFFERS")
                .param("note", notes.isEmpty() ? null : clip(String.join("; ", notes), 1000)).param("id", run).update();
    }

    private void touch(String code, LocalDate businessDate) {
        jdbc.sql("UPDATE intg.pcso_feed SET last_run_at = :at WHERE code = :c").param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("c", code).update();
        if (businessDate != null) {
            jdbc.sql("""
                    UPDATE intg.pcso_feed SET last_business_date = :d WHERE code = :c AND (last_business_date IS NULL OR last_business_date < :d)""")
                    .param("d", businessDate).param("c", code).update();
        }
    }

    private RunView run(UUID id, boolean internal) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM intg.pcso_feed_run r WHERE r.public_id = :id").param("id", id).query((rs, n) -> runView(rs)).single();
    }

    /** What a record is about, for the lists: the payee, outlet, employee or agency. */
    private static String summary(String feed, Map<String, String> r) {
        var type = r.getOrDefault("recordType", "");
        var s = switch (feed + ":" + type) {
            case "CSIS:GUARANTEE_LETTER" -> r.getOrDefault("glNo", "") + " · " + r.getOrDefault("payeeCode", "") + " · "
                    + IntegrationMapService.readable(r.getOrDefault("assistanceType", "")) + " for " + r.getOrDefault("beneficiary", "");
            case "LOTTERY:SALES" -> "Outlet " + r.getOrDefault("outletCode", "") + " · " + r.getOrDefault("gameCode", "") + " draw " + r.getOrDefault("drawDate", "");
            case "LOTTERY:PRIZE" -> r.getOrDefault("tier", "Prize") + " · " + r.getOrDefault("gameCode", "") + " draw " + r.getOrDefault("drawDate", "");
            case "HRIS:PAYROLL" -> r.getOrDefault("employeeNo", "") + " · payroll " + r.getOrDefault("payPeriod", "");
            case "HRIS:REMITTANCE" -> r.getOrDefault("agency", "") + " · " + r.getOrDefault("forMonth", "") + " · " + r.getOrDefault("reference", "");
            case "HRIS:EMPLOYEE" -> r.getOrDefault("employeeNo", "") + " · " + r.getOrDefault("name", "") + " · " + r.getOrDefault("position", "");
            default -> type;
        };
        return clip(s, 300);
    }

    private static String norm(String code) {
        return code == null ? "" : code.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private static String blank(String v, String otherwise) {
        return v == null || v.isBlank() ? otherwise : v.trim();
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v == null ? null : v.setScale(4, RoundingMode.HALF_UP));
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    // --- for the integration map ---

    /** The feed's activity over the window: runs, the last, open rejected records and failed runs as errors. */
    IntegrationMapService.Measure measure(String code, LocalDateTime since) {
        var runs = jdbc.sql("""
                SELECT COUNT(*), MAX(started_at) FROM intg.pcso_feed_run WHERE feed_code = :f AND status <> 'FAILED' AND started_at >= :s""")
                .param("f", code).param("s", since).query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, LocalDateTime.class)}).single();
        var failed = jdbc.sql("""
                SELECT COUNT(*), MAX(error_message) FROM intg.pcso_feed_run WHERE feed_code = :f AND status = 'FAILED' AND started_at >= :s""")
                .param("f", code).param("s", since).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).single();
        var open = jdbc.sql("SELECT COUNT(*), MAX(errors) FROM intg.pcso_feed_record WHERE feed_code = :f AND status = 'REJECTED'").param("f", code)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).single();
        long errs = (long) failed[0] + (long) open[0];
        var lastError = failed[1] != null ? (String) failed[1] : open[1] == null ? null : "Rejected record: " + open[1];
        return new IntegrationMapService.Measure((long) runs[0], utc((LocalDateTime) runs[1]), runs[1] == null ? null : "Feed run", errs, lastError);
    }

    record Health(String sourceKind, boolean enabled, String pullTime, LocalDate lastBusinessDate, long openRejected) {
    }

    Optional<Health> health(String code) {
        return rows().stream().filter(r -> r.code().equals(code)).findFirst().map(r -> new Health(r.sourceKind(), r.enabled(), r.pullTime().toString(),
                r.lastBusinessDate(), jdbc.sql("SELECT COUNT(*) FROM intg.pcso_feed_record WHERE feed_code = :f AND status = 'REJECTED'").param("f", code)
                        .query(Long.class).single()));
    }
}
