package ph.gov.pcso.fas.systemconfiguration.internal;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;

interface NumberSeriesRepository extends JpaRepository<NumberSeries, Long> {
    Optional<NumberSeries> findByCode(String code);

    List<NumberSeries> findAllByOrderByCodeAsc();
}

/**
 * Allocates official numbers (G §7). The per-scope counter row is updated with a locking MERGE inside the caller's
 * transaction, so concurrent allocations in one series serialize on that row only, and a rollback returns the number.
 * SQL Server SEQUENCE objects are deliberately not used: cached sequences can skip values.
 */
@Service
class NumberingService implements NumberingApi {

    static final String READ = "cfg:numbering:read";
    static final String MANAGE = "cfg:numbering:manage";
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{1,29}");
    private static final Pattern DIMENSION = Pattern.compile("[A-Z][A-Z_]{1,19}");
    private static final Pattern SCOPE_VALUE = Pattern.compile("[A-Z0-9_-]{1,30}");

    private final NumberSeriesRepository series;
    private final ConfigLookup config;
    private final ConfigService configService;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    NumberingService(NumberSeriesRepository series, ConfigLookup config, ConfigService configService, JdbcClient jdbc,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.series = series;
        this.config = config;
        this.configService = configService;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record SeriesView(UUID id, String code, String name, String documentType, List<String> scopeDimensions,
            String resetPolicy, boolean active, String formatKey, String currentFormat) {
    }

    record AllocationRow(UUID id, String scopeKey, long sequence, String number, String status, LocalDate businessDate,
            String documentType, String documentRef, String voidReason) {
    }

    /**
     * One counter of a series (a fund, office, cashier, journal or period kept apart): how many numbers it issued and
     * voided, its first and last number, and how many sequence numbers are missing (the gap report, G §7).
     */
    record ScopeSummary(String scopeKey, long issued, long voided, long first, long last, String firstNumber, String lastNumber, long missing,
            LocalDate lastDate) {
    }

    record ContinuityReport(String seriesCode, String scopeKey, long issued, long voided, long first, long last,
            List<Long> missing, List<AllocationRow> rows) {
    }

    @Transactional
    public SeriesView create(String code, String name, String documentType, List<String> dimensions, String reset) {
        access.require(MANAGE);
        if (code == null || !CODE.matcher(code).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", "Series codes are 2-30 characters: A-Z, 0-9 and '_'");
        }
        if (series.findByCode(code).isPresent()) {
            throw new Errors.Conflict("SERIES_EXISTS", "Series " + code + " already exists");
        }
        var dims = new LinkedHashSet<String>();
        for (var d : dimensions == null ? List.<String>of() : dimensions) {
            var dim = d.trim().toUpperCase();
            if (!DIMENSION.matcher(dim).matches() || List.of("SEQ", "YYYY", "YY", "MM").contains(dim)) {
                throw new Errors.RuleViolation("INVALID_DIMENSION", "Invalid scope dimension " + d);
            }
            dims.add(dim);
        }
        var policy = NumberSeries.ResetPolicy.valueOf(reset == null ? "NEVER" : reset);
        if (name == null || name.isBlank() || documentType == null || documentType.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Name and document type are required");
        }
        var s = series.save(new NumberSeries(code, name.trim(), documentType.trim(), dims, policy, clock.now(),
                currentUser.requireId()));
        configService.defineInternal(NumberSeries.formatKey(code), "Number format for series " + code + " (" + name.trim()
                + "). Approved by PCSO before first use.", ConfigKey.ValueType.STRING, ConfigKey.ScopeType.GLOBAL);
        var view = view(s);
        audit.record(AuditEntry.of("systemconfiguration", "numbering", "NUMBER_SERIES_CREATED").object("NumberSeries", code)
                .after(view).build());
        return view;
    }

    @Override
    @Transactional
    public boolean ensureSeries(String code, String name, String documentType, String resetPolicy, String placeholderFormat) {
        var policy = NumberSeries.ResetPolicy.valueOf(resetPolicy);
        var problems = NumberFormat.validate(placeholderFormat, java.util.Set.of(), policy != NumberSeries.ResetPolicy.NEVER,
                policy == NumberSeries.ResetPolicy.MONTHLY);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("Invalid placeholder number format " + placeholderFormat + ": " + problems);
        }
        // the key-range lock makes a second first use wait, then find the series
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WITH (UPDLOCK, HOLDLOCK) WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            return false;
        }
        var key = NumberSeries.formatKey(code);
        var s = series.save(new NumberSeries(code, name, documentType, new LinkedHashSet<>(), policy, clock.now(), null));
        if (!configService.hasKey(key)) {
            configService.defineInternal(key, "Number format for series " + code + " (" + name + "). A placeholder format applies until PCSO approves "
                    + "its own under Settings.", ConfigKey.ValueType.STRING, ConfigKey.ScopeType.GLOBAL, null);
        }
        series.flush();
        // the placeholder format as a version in force from the start, so every number records the format it was made with;
        // set by the system (no approver), it is replaced by proposing and approving a new version under Settings
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE config_key = :k AND status = 'APPROVED'").param("k", key).query(Long.class).single() == 0) {
            var actor = RequestContext.current().actorUserId();
            jdbc.sql("""
                    INSERT INTO cfg.config_version (public_id, config_key, scope_ref, value_text, effective_from, status, proposed_by, proposed_at,
                        proposal_reason, decided_by, decided_at, decision_reason, row_version)
                    VALUES (:id, :k, '', :v, :from, 'APPROVED', :by, :at, :reason, NULL, :at, :decision, 0)""")
                    .param("id", UUID.randomUUID()).param("k", key).param("v", placeholderFormat).param("from", ConfigService.PLACEHOLDER_FROM)
                    .param("by", actor == null ? 0L : actor).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                    .param("reason", "Placeholder format set by the system when the series was first used; PCSO may replace it")
                    .param("decision", "Placeholder format in force until PCSO approves its own (set by the system, no approver)").update();
        }
        var view = view(s);
        audit.record(AuditEntry.of("systemconfiguration", "numbering", "NUMBER_SERIES_CREATED").object("NumberSeries", code)
                .reason("Created by the system on first use, with the placeholder format " + placeholderFormat).after(view).build());
        return true;
    }

    @Transactional(readOnly = true)
    public List<SeriesView> list() {
        access.require(READ);
        return series.findAllByOrderByCodeAsc().stream().map(this::view).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Allocation allocate(String seriesCode, Map<String, String> scope, LocalDate businessDate, String documentType,
            String documentRef) {
        var s = series.findByCode(seriesCode).filter(NumberSeries::isActive)
                .orElseThrow(() -> new Errors.RuleViolation("SERIES_UNAVAILABLE", "No active numbering series " + seriesCode));
        var scopeKey = scopeKey(s, scope, businessDate);
        var format = config.effective(NumberSeries.formatKey(seriesCode), businessDate)
                .orElseThrow(() -> new Errors.RuleViolation("NUMBER_FORMAT_NOT_APPROVED",
                        "No approved number format for " + seriesCode + " on " + businessDate));
        long seq = jdbc.sql("""
                MERGE cfg.number_counter WITH (HOLDLOCK) AS t
                USING (SELECT :seriesId AS series_id, :scopeKey AS scope_key) AS src
                   ON t.series_id = src.series_id AND t.scope_key = src.scope_key
                WHEN MATCHED THEN UPDATE SET next_value = t.next_value + 1
                WHEN NOT MATCHED THEN INSERT (series_id, scope_key, next_value) VALUES (src.series_id, src.scope_key, 2)
                OUTPUT ISNULL(deleted.next_value, 1);
                """).param("seriesId", s.getId()).param("scopeKey", scopeKey).query(Long.class).single();
        var number = NumberFormat.render(format.value(), seq, normalize(scope), businessDate);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO cfg.number_allocation (public_id, series_id, scope_key, seq, formatted, status, business_date,
                    document_type, document_ref, format_version_id, allocated_at, allocated_by)
                VALUES (:id, :seriesId, :scopeKey, :seq, :formatted, 'ISSUED', :businessDate, :documentType, :documentRef,
                    :formatVersion, :at, :by)
                """)
                .param("id", id.toString()).param("seriesId", s.getId()).param("scopeKey", scopeKey).param("seq", seq)
                .param("formatted", number).param("businessDate", businessDate).param("documentType", documentType)
                .param("documentRef", documentRef).param("formatVersion", format.versionId().toString())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("by", RequestContext.current().actorUserId())
                .update();
        audit.record(AuditEntry.of("systemconfiguration", "numbering", "NUMBER_ALLOCATED").object("NumberAllocation", id)
                .transactionRef(number).after(Map.of("series", seriesCode, "scopeKey", scopeKey, "sequence", seq,
                        "number", number, "documentType", String.valueOf(documentType),
                        "documentRef", String.valueOf(documentRef)))
                .build());
        return new Allocation(id, seriesCode, scopeKey, seq, number);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void voidNumber(UUID allocationId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required to void a number");
        }
        int updated = jdbc.sql("""
                UPDATE cfg.number_allocation SET status = 'VOID', void_reason = :reason, voided_at = :at, voided_by = :by
                WHERE public_id = :id AND status = 'ISSUED'
                """).param("reason", reason.trim()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("by", RequestContext.current().actorUserId()).param("id", allocationId.toString()).update();
        if (updated != 1) {
            throw new Errors.Conflict("NUMBER_NOT_ISSUED", "Number is unknown or already void");
        }
        audit.record(AuditEntry.of("systemconfiguration", "numbering", "NUMBER_VOIDED").object("NumberAllocation", allocationId)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).build());
    }

    /** Sequence-continuity report for auditors: every number, its status, and any missing sequence (G §7). */
    @Transactional(readOnly = true)
    public ContinuityReport continuity(String seriesCode, String scopeKey) {
        access.require(READ);
        var s = series.findByCode(seriesCode).orElseThrow(() -> new Errors.NotFound("Series " + seriesCode));
        var rows = jdbc.sql("""
                SELECT public_id, scope_key, seq, formatted, status, business_date, document_type, document_ref, void_reason
                FROM cfg.number_allocation WHERE series_id = :seriesId AND scope_key = :scopeKey ORDER BY seq
                """).param("seriesId", s.getId()).param("scopeKey", scopeKey == null ? "" : scopeKey)
                .query((rs, n) -> new AllocationRow(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3),
                        rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getString(7),
                        rs.getString(8), rs.getString(9)))
                .list();
        var missing = new ArrayList<Long>();
        long expected = 1;
        for (var r : rows) {
            while (expected < r.sequence()) {
                missing.add(expected++);
            }
            expected = r.sequence() + 1;
        }
        long voided = rows.stream().filter(r -> "VOID".equals(r.status())).count();
        return new ContinuityReport(seriesCode, scopeKey, rows.size() - voided, voided,
                rows.isEmpty() ? 0 : rows.get(0).sequence(), rows.isEmpty() ? 0 : rows.get(rows.size() - 1).sequence(),
                missing, rows);
    }

    /** Every counter of a series with its counts and gaps, latest first, for picking one to examine (G §7). */
    @Transactional(readOnly = true)
    public List<ScopeSummary> scopes(String seriesCode) {
        access.require(READ);
        var s = series.findByCode(seriesCode).orElseThrow(() -> new Errors.NotFound("Series " + seriesCode));
        return jdbc.sql("""
                SELECT a.scope_key, SUM(CASE WHEN a.status = 'VOID' THEN 0 ELSE 1 END), SUM(CASE WHEN a.status = 'VOID' THEN 1 ELSE 0 END),
                  MIN(a.seq), MAX(a.seq), MAX(a.business_date),
                  (SELECT f.formatted FROM cfg.number_allocation f WHERE f.series_id = a.series_id AND f.scope_key = a.scope_key AND f.seq = MIN(a.seq)),
                  (SELECT l.formatted FROM cfg.number_allocation l WHERE l.series_id = a.series_id AND l.scope_key = a.scope_key AND l.seq = MAX(a.seq)),
                  COUNT(*)
                FROM cfg.number_allocation a WHERE a.series_id = :seriesId
                GROUP BY a.series_id, a.scope_key ORDER BY MAX(a.business_date) DESC, a.scope_key""").param("seriesId", s.getId())
                .query((rs, n) -> new ScopeSummary(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getString(7),
                        rs.getString(8), rs.getLong(5) - rs.getLong(9), rs.getObject(6, LocalDate.class)))
                .list();
    }

    static String scopeKey(NumberSeries s, Map<String, String> scope, LocalDate businessDate) {
        var all = normalize(scope);
        if (!all.keySet().containsAll(s.dimensions())) {
            throw new Errors.RuleViolation("SCOPE_MISMATCH", "Series " + s.getCode() + " is kept per " + s.dimensions()
                    + "; got " + all.keySet());
        }
        // Callers pass every value they know (fund, office …); the series uses only its own dimensions.
        var given = new TreeMap<String, String>();
        s.dimensions().forEach(d -> given.put(d, all.get(d)));
        var parts = new ArrayList<String>();
        new TreeMap<>(given).forEach((k, v) -> {
            if (!SCOPE_VALUE.matcher(v).matches()) {
                throw new Errors.RuleViolation("INVALID_SCOPE_VALUE", "Invalid value for " + k);
            }
            parts.add(k + "=" + v);
        });
        if (s.getResetPolicy() != NumberSeries.ResetPolicy.NEVER) {
            parts.add("YYYY=" + businessDate.getYear());
        }
        if (s.getResetPolicy() == NumberSeries.ResetPolicy.MONTHLY) {
            parts.add("MM=" + String.format("%02d", businessDate.getMonthValue()));
        }
        return String.join(";", parts);
    }

    private static Map<String, String> normalize(Map<String, String> scope) {
        var out = new TreeMap<String, String>();
        if (scope != null) {
            scope.forEach((k, v) -> out.put(k.trim().toUpperCase(), v == null ? "" : v.trim().toUpperCase()));
        }
        return out;
    }

    private SeriesView view(NumberSeries s) {
        var format = config.effective(NumberSeries.formatKey(s.getCode()), clock.today()).map(ConfigLookup.Value::value)
                .orElse(null);
        return new SeriesView(s.getPublicId(), s.getCode(), s.getName(), s.getDocumentType(), List.copyOf(s.dimensions()),
                s.getResetPolicy().name(), s.isActive(), NumberSeries.formatKey(s.getCode()), format);
    }
}
