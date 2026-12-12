package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Currencies and exchange rates (TOR 1.14, 2.1.14, 10.1.13). A rate is PHP per one unit of the currency, entered with
 * its source (e.g. the reference rate PCSO adopts) and its type (closing, average or transaction rate), and usable only
 * once someone else approves it ({@value #WORKFLOW}). The rate in effect on a date is the latest approved rate dated on
 * or before it, of the type the approved settings name for the use ({@link FxSettings}). An approved rate is never
 * edited: a correction is a new rate for the same date that, on approval, supersedes it; journals keep the rate they
 * used. A rate must come from an allowed source, and its change from the previous approved rate is warned of above the
 * approved tolerance and refused above its hard limit. Currencies are added, activated and deactivated only once someone
 * else approves the change ({@value #CURRENCY_WORKFLOW}).
 */
@Service
class ExchangeRateService {

    static final String READ = "acct:fx:read";
    static final String MAINTAIN = "acct:fx:maintain";
    static final String WORKFLOW = "ACCT_FX_RATE";
    static final String CURRENCY_WORKFLOW = "ACCT_FX_CURRENCY";
    static final String FUNCTIONAL = "PHP";
    static final String DEFAULT_TYPE = "TRANSACTION";

    private final JdbcClient jdbc;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final FxSettings settings;

    ExchangeRateService(JdbcClient jdbc, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit, FxSettings settings) {
        this.jdbc = jdbc;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.settings = settings;
    }

    /** {@code pendingChange}: ADD, ACTIVATE or DEACTIVATE while a change waits for approval, else null. */
    record Currency(String code, String name, int minorUnits, boolean active, String pendingChange) {
    }

    record CurrencyInput(String code, String name, Integer minorUnits, String reason) {
        CurrencyInput(String code, String name, Integer minorUnits) {
            this(code, name, minorUnits, null);
        }
    }

    record ChangeReason(String reason) {
    }

    record CurrencyChange(UUID id, String currency, String changeType, String name, Integer minorUnits, String reason, String status,
            String requestedBy, Instant requestedAt, String decidedBy, Instant decidedAt, String decisionReason, boolean mine) {
    }

    /** {@code rateType}: CLOSING, AVERAGE or TRANSACTION (the default). */
    record RateInput(String currency, LocalDate rateDate, BigDecimal rate, String source, String rateType) {
        RateInput(String currency, LocalDate rateDate, BigDecimal rate, String source) {
            this(currency, rateDate, rate, source, null);
        }
    }

    /**
     * @param previousRate the approved rate before it, of the same currency and type; {@code variancePct} the change from
     *                     it in percent; {@code varianceNote} the warning when the change is above the approved tolerance
     */
    record RateView(UUID id, String currency, LocalDate rateDate, BigDecimal rate, String source, String status, boolean correction,
            String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason, String rateType,
            BigDecimal previousRate, BigDecimal variancePct, String varianceNote) {
    }

    /** An approved rate as used for a translation. */
    record Rate(String currency, LocalDate rateDate, BigDecimal rate) {
    }

    /** The previous approved rate and the change from it, checked against the tolerance. */
    record Variance(BigDecimal previousRate, LocalDate previousDate, BigDecimal percent, String note) {
        static final Variance NONE = new Variance(null, null, null, null);
    }

    // --- currencies ---

    public List<Currency> currencies() {
        access.require(READ);
        return jdbc.sql("""
                SELECT c.code, c.name, c.minor_units, c.active,
                       (SELECT TOP 1 x.change_type FROM acct.currency_change x WHERE x.currency_code = c.code AND x.status = 'PENDING')
                FROM acct.currency c ORDER BY CASE WHEN c.code = 'PHP' THEN 0 ELSE 1 END, c.code""")
                .query((rs, n) -> new Currency(rs.getString(1).trim(), rs.getString(2), rs.getInt(3), rs.getBoolean(4), rs.getString(5))).list();
    }

    /** Requests a new currency; it is added once someone else approves (TOR 2.1.14). */
    @Transactional
    public CurrencyChange addCurrency(CurrencyInput in) {
        access.require(MAINTAIN);
        var code = in.code() == null ? "" : in.code().trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z]{3}")) {
            throw new Errors.RuleViolation("INVALID_CURRENCY", "Give the three-letter ISO 4217 code, e.g. USD");
        }
        if (in.name() == null || in.name().isBlank() || in.name().length() > 100) {
            throw new Errors.RuleViolation("REQUIRED", "Give the currency's name (up to 100 characters)");
        }
        var minor = in.minorUnits() == null ? 2 : in.minorUnits();
        if (minor < 0 || minor > 4) {
            throw new Errors.RuleViolation("INVALID_MINOR_UNITS", "Decimal places of the currency: 0 to 4 (ISO 4217)");
        }
        if (currency(code).isPresent()) {
            throw new Errors.Conflict("CURRENCY_EXISTS", code + " is already maintained");
        }
        return requestChange(code, "ADD", in.name().trim(), minor, in.reason() == null || in.reason().isBlank()
                ? "New currency " + code : in.reason());
    }

    /** Requests the activation or deactivation of a currency; it takes effect once someone else approves (TOR 2.1.14). */
    @Transactional
    public CurrencyChange setActive(String code, boolean active, String reason) {
        access.require(MAINTAIN);
        var c = currency(code == null ? "" : code.trim().toUpperCase(Locale.ROOT)).orElseThrow(() -> new Errors.NotFound("Currency " + code));
        if (c.code().equals(FUNCTIONAL)) {
            throw new Errors.RuleViolation("FUNCTIONAL_CURRENCY", "The functional currency cannot be deactivated");
        }
        if (c.active() == active) {
            throw new Errors.Conflict("CURRENCY_STATUS", c.code() + " is already " + (active ? "active" : "inactive"));
        }
        return requestChange(c.code(), active ? "ACTIVATE" : "DEACTIVATE", null, null, reason == null || reason.isBlank()
                ? (active ? "Activate " : "Deactivate ") + c.code() : reason);
    }

    private CurrencyChange requestChange(String code, String type, String name, Integer minor, String reason) {
        if (reason.length() > 500) {
            throw new Errors.RuleViolation("TOO_LONG", "The reason is limited to 500 characters");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM acct.currency_change WHERE currency_code = :c AND status = 'PENDING'").param("c", code)
                .query(Long.class).single() > 0) {
            throw new Errors.Conflict("CURRENCY_CHANGE_PENDING", "A change of " + code + " is already waiting for approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO acct.currency_change (public_id, currency_code, change_type, name, minor_units, reason, status, requested_by, requested_at)
                VALUES (:id, :c, :t, :n, :m, :r, 'PENDING', :by, :at)""")
                .param("id", id).param("c", code).param("t", type).param("n", new SqlParameterValue(Types.NVARCHAR, name))
                .param("m", new SqlParameterValue(Types.TINYINT, minor)).param("r", reason.trim()).param("by", currentUser.requireId())
                .param("at", utc(clock.now())).update();
        var label = switch (type) {
            case "ADD" -> "New currency " + code + " (" + name + ")";
            case "ACTIVATE" -> "Activate currency " + code;
            default -> "Deactivate currency " + code;
        };
        var instance = workflow.start(new WorkflowApi.StartRequest(CURRENCY_WORKFLOW, id.toString(), label, null, null, null, null, Set.of()));
        jdbc.sql("UPDATE acct.currency_change SET workflow_instance_id = :wf WHERE public_id = :id").param("wf", instance).param("id", id).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", "CURRENCY_CHANGE_REQUESTED").object("Currency", code).reason(reason.trim())
                .after(Map.of("change", type, "name", name == null ? "" : name, "minorUnits", minor == null ? "" : minor.toString())).build());
        return change(id);
    }

    @Transactional
    void completeCurrency(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("SELECT id, currency_code, change_type, name, minor_units, status, requested_by FROM acct.currency_change WHERE public_id = :id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2).trim(), rs.getString(3), rs.getString(4),
                        rs.getObject(5) == null ? null : rs.getInt(5), rs.getString(6), rs.getLong(7)}).single();
        if (!"PENDING".equals(row[5])) {
            return;
        }
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        var code = (String) row[1];
        var type = (String) row[2];
        if (approved) {
            switch (type) {
                case "ADD" -> {
                    if (currency(code).isPresent()) {
                        throw new Errors.Conflict("CURRENCY_EXISTS", code + " is already maintained");
                    }
                    jdbc.sql("INSERT INTO acct.currency (code, name, minor_units, active, created_at, created_by) VALUES (:c, :n, :m, 1, :at, :by)")
                            .param("c", code).param("n", row[3]).param("m", row[4]).param("at", utc(clock.now())).param("by", row[6]).update();
                }
                case "ACTIVATE", "DEACTIVATE" -> jdbc.sql("UPDATE acct.currency SET active = :a WHERE code = :c")
                        .param("a", "ACTIVATE".equals(type)).param("c", code).update();
                default -> throw new IllegalStateException(type);
            }
        }
        var status = switch (e.outcome()) {
            case APPROVED -> "APPLIED";
            case CANCELLED -> "CANCELLED";
            default -> "REJECTED";
        };
        jdbc.sql("UPDATE acct.currency_change SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why WHERE id = :id")
                .param("s", status).param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId())).param("at", utc(clock.now()))
                .param("why", new SqlParameterValue(Types.NVARCHAR, abbreviate500(e.reason()))).param("id", row[0]).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", approved ? switch (type) {
            case "ADD" -> "CURRENCY_ADDED";
            case "ACTIVATE" -> "CURRENCY_ACTIVATED";
            default -> "CURRENCY_DEACTIVATED";
        } : "CURRENCY_CHANGE_" + status).object("Currency", code).reason(e.reason()).build());
    }

    public List<CurrencyChange> currencyChanges() {
        access.require(READ);
        return jdbc.sql(CHANGE_SELECT + " ORDER BY x.requested_at DESC, x.id DESC OFFSET 0 ROWS FETCH NEXT 200 ROWS ONLY")
                .query((rs, n) -> changeView(rs)).list();
    }

    CurrencyChange change(UUID id) {
        return jdbc.sql(CHANGE_SELECT + " WHERE x.public_id = :id").param("id", id).query((rs, n) -> changeView(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Currency change " + id));
    }

    private static final String CHANGE_SELECT = """
            SELECT x.public_id, x.currency_code, x.change_type, x.name, x.minor_units, x.reason, x.status, x.requested_by, x.requested_at,
                   x.decided_by, x.decided_at, x.decision_reason
            FROM acct.currency_change x""";

    private CurrencyChange changeView(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedBy = rs.getObject(10) == null ? null : rs.getLong(10);
        var decidedAt = rs.getObject(11, LocalDateTime.class);
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        return new CurrencyChange(rs.getObject(1, UUID.class), rs.getString(2).trim(), rs.getString(3), rs.getString(4),
                rs.getObject(5) == null ? null : rs.getInt(5), rs.getString(6), rs.getString(7), name(rs.getLong(8)),
                rs.getObject(9, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy), decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC),
                rs.getString(12), me != null && me.longValue() == rs.getLong(8));
    }

    Optional<Currency> currency(String code) {
        return jdbc.sql("SELECT code, name, minor_units, active FROM acct.currency WHERE code = :c").param("c", code)
                .query((rs, n) -> new Currency(rs.getString(1).trim(), rs.getString(2), rs.getInt(3), rs.getBoolean(4), null)).optional();
    }

    // --- rates ---

    static String rateType(String type) {
        var t = type == null || type.isBlank() ? DEFAULT_TYPE : type.trim().toUpperCase(Locale.ROOT);
        if (!FxSettings.RATE_TYPES.contains(t)) {
            throw new Errors.RuleViolation("RATE_TYPE", "The rate type is CLOSING, AVERAGE or TRANSACTION");
        }
        return t;
    }

    /**
     * The source as the approved list names it; refused when a list is in force and the source is not on it. With no
     * list, the source as given.
     */
    String checkedSource(String source, LocalDate date) {
        var allowed = settings.sources(date);
        if (allowed.isEmpty()) {
            return source.trim();
        }
        return FxSettings.allowed(allowed, source).orElseThrow(() -> new Errors.RuleViolation("RATE_SOURCE_NOT_ALLOWED",
                "The source “" + source.trim() + "” is not an approved rate source; use one of: " + String.join(", ", allowed)));
    }

    /** The change from the previous approved rate of the currency and type; refused above the approved hard limit. */
    Variance variance(String currency, String type, LocalDate date, BigDecimal rate) {
        var previous = jdbc.sql("""
                SELECT TOP 1 rate_date, rate FROM acct.exchange_rate
                WHERE currency_code = :c AND rate_type = :t AND status = 'APPROVED' AND rate_date <= :d ORDER BY rate_date DESC""")
                .param("c", currency).param("t", type).param("d", date)
                .query((rs, n) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getBigDecimal(2)}).optional();
        if (previous.isEmpty()) {
            return Variance.NONE;
        }
        var prevDate = (LocalDate) previous.get()[0];
        var prev = (BigDecimal) previous.get()[1];
        var pct = rate.subtract(prev).multiply(BigDecimal.valueOf(100)).divide(prev, 4, RoundingMode.HALF_UP);
        var abs = pct.abs();
        var tolerance = settings.tolerance(date);
        var what = currency + " " + CostAllocationService.plain(rate).toPlainString() + " differs by " + abs.setScale(2, RoundingMode.HALF_UP).toPlainString()
                + "% from the approved rate of " + prevDate + " (" + CostAllocationService.plain(prev).toPlainString() + ")";
        if (tolerance.refusePercent() != null && abs.compareTo(tolerance.refusePercent()) > 0) {
            throw new Errors.RuleViolation("RATE_OUT_OF_TOLERANCE", what + ", above the limit of "
                    + tolerance.refusePercent().stripTrailingZeros().toPlainString() + "%; check the rate and its source");
        }
        String note = null;
        if (tolerance.warnPercent() != null && abs.compareTo(tolerance.warnPercent()) > 0) {
            note = what + ", above the tolerance of " + tolerance.warnPercent().stripTrailingZeros().toPlainString() + "%";
        }
        return new Variance(prev, prevDate, pct, note);
    }

    /** Enters a rate for approval; if an approved rate of the type exists for that date, this is its correction. */
    @Transactional
    public RateView propose(RateInput in) {
        access.require(MAINTAIN);
        var code = in.currency() == null ? "" : in.currency().trim().toUpperCase(Locale.ROOT);
        var c = currency(code).filter(Currency::active)
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CURRENCY", "Choose an active currency other than PHP"));
        if (c.code().equals(FUNCTIONAL)) {
            throw new Errors.RuleViolation("FUNCTIONAL_CURRENCY", "PHP is the functional currency; its rate is always 1");
        }
        if (in.rateDate() == null) {
            throw new Errors.RuleViolation("INVALID_RATE_DATE", "Give the date the rate applies to");
        }
        if (in.rate() == null || in.rate().signum() <= 0 || in.rate().stripTrailingZeros().scale() > 8 || in.rate().compareTo(new BigDecimal("1000000")) >= 0) {
            throw new Errors.RuleViolation("INVALID_RATE", "Give the PHP amount of one " + c.code() + ", positive, up to 8 decimal places");
        }
        if (in.source() == null || in.source().isBlank() || in.source().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the source of the rate (up to 200 characters)");
        }
        var type = rateType(in.rateType());
        var source = checkedSource(in.source(), in.rateDate());
        if (pendingExists(c.code(), in.rateDate(), type)) {
            throw new Errors.Conflict("RATE_PENDING", "A " + c.code() + " rate for " + in.rateDate() + " is already waiting for approval");
        }
        var variance = variance(c.code(), type, in.rateDate(), in.rate());
        var replaces = jdbc.sql("SELECT id FROM acct.exchange_rate WHERE currency_code = :c AND rate_date = :d AND rate_type = :t AND status = 'APPROVED'")
                .param("c", c.code()).param("d", in.rateDate()).param("t", type).query(Long.class).optional().orElse(null);
        var id = UUID.randomUUID();
        var actor = currentUser.requireId();
        jdbc.sql("""
                INSERT INTO acct.exchange_rate (public_id, currency_code, rate_date, rate, source, status, replaces_id, prepared_by, prepared_at,
                                                rate_type, previous_rate, variance_pct, variance_note)
                VALUES (:id, :c, :d, :r, :s, 'PENDING', :rep, :by, :at, :type, :prev, :pct, :note)""")
                .param("id", id).param("c", c.code()).param("d", in.rateDate()).param("r", in.rate()).param("s", source)
                .param("rep", new SqlParameterValue(Types.BIGINT, replaces)).param("by", actor).param("at", utc(clock.now())).param("type", type)
                .param("prev", new SqlParameterValue(Types.DECIMAL, variance.previousRate()))
                .param("pct", new SqlParameterValue(Types.DECIMAL, variance.percent()))
                .param("note", new SqlParameterValue(Types.NVARCHAR, variance.note())).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), abbreviate((replaces == null ? "Exchange rate " : "Corrected exchange rate ")
                + c.code() + " " + in.rateDate() + ": ₱" + in.rate().stripTrailingZeros().toPlainString() + " (" + typeLabel(type) + ")"
                + (variance.note() == null ? "" : " · above tolerance")), null, null, null, null, Set.of()));
        var after = new HashMap<String, Object>(Map.of("rate", in.rate().toPlainString(), "source", source, "rateType", type));
        if (variance.percent() != null) {
            after.put("variancePercent", variance.percent().toPlainString());
        }
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", replaces == null ? "RATE_ENTERED" : "RATE_CORRECTION_ENTERED").object("ExchangeRate", id)
                .transactionRef(c.code() + " " + in.rateDate()).after(after).reason(variance.note()).build());
        return rate(id);
    }

    static String typeLabel(String type) {
        return switch (type) {
            case "CLOSING" -> "closing rate";
            case "AVERAGE" -> "average rate";
            default -> "transaction rate";
        };
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("SELECT id, replaces_id, status, currency_code, rate_date, rate FROM acct.exchange_rate WHERE public_id = :id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2), rs.getString(3), rs.getString(4).trim(),
                        rs.getObject(5, LocalDate.class), rs.getBigDecimal(6)}).single();
        if (!"PENDING".equals(row[2])) {
            return;
        }
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (approved && row[1] != null) {
            jdbc.sql("UPDATE acct.exchange_rate SET status = 'SUPERSEDED' WHERE id = :id AND status = 'APPROVED'").param("id", row[1]).update();
        }
        jdbc.sql("UPDATE acct.exchange_rate SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why WHERE id = :id")
                .param("s", approved ? "APPROVED" : "REJECTED").param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId())).param("at", utc(clock.now()))
                .param("why", new SqlParameterValue(Types.NVARCHAR, abbreviate500(e.reason())))
                .param("id", row[0]).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", approved ? "RATE_APPROVED" : "RATE_REJECTED").object("ExchangeRate", id)
                .transactionRef(row[3] + " " + row[4]).after(Map.of("rate", ((BigDecimal) row[5]).toPlainString())).build());
    }

    /**
     * A rate from an approved upload (BSP reference rates, TOR 2.1.14): the upload's approval is the rate's approval, so
     * it is written as APPROVED with the uploader as preparer and the approver as decider; an approved rate of the same
     * date and type is superseded (a correction). The upload has checked the source and the tolerance row by row.
     */
    void importApproved(String currency, LocalDate date, BigDecimal rate, String source, String type, long uploader, Long approver, String jobId) {
        var variance = variance(currency, type, date, rate);
        var replaces = jdbc.sql("SELECT id FROM acct.exchange_rate WHERE currency_code = :c AND rate_date = :d AND rate_type = :t AND status = 'APPROVED'")
                .param("c", currency).param("d", date).param("t", type).query(Long.class).optional().orElse(null);
        if (replaces != null) {
            jdbc.sql("UPDATE acct.exchange_rate SET status = 'SUPERSEDED' WHERE id = :id").param("id", replaces).update();
        }
        var id = UUID.randomUUID();
        var now = utc(clock.now());
        jdbc.sql("""
                INSERT INTO acct.exchange_rate (public_id, currency_code, rate_date, rate, source, status, replaces_id, prepared_by, prepared_at,
                                                decided_by, decided_at, decision_reason, import_job_id, rate_type, previous_rate, variance_pct, variance_note)
                VALUES (:id, :c, :d, :r, :s, 'APPROVED', :rep, :by, :at, :dby, :at, :why, :job, :type, :prev, :pct, :note)""")
                .param("id", id).param("c", currency).param("d", date).param("r", rate).param("s", source)
                .param("rep", new SqlParameterValue(Types.BIGINT, replaces)).param("by", uploader).param("at", now)
                .param("dby", new SqlParameterValue(Types.BIGINT, approver)).param("why", "Approved with upload " + jobId)
                .param("job", UUID.fromString(jobId)).param("type", type)
                .param("prev", new SqlParameterValue(Types.DECIMAL, variance.previousRate()))
                .param("pct", new SqlParameterValue(Types.DECIMAL, variance.percent()))
                .param("note", new SqlParameterValue(Types.NVARCHAR, variance.note())).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", "RATE_IMPORTED").object("ExchangeRate", id).transactionRef(currency + " " + date)
                .after(Map.of("rate", rate.toPlainString(), "source", source, "import", jobId, "rateType", type)).reason(variance.note()).build());
    }

    boolean pendingExists(String currency, LocalDate date, String type) {
        return jdbc.sql("SELECT COUNT(*) FROM acct.exchange_rate WHERE currency_code = :c AND rate_date = :d AND rate_type = :t AND status = 'PENDING'")
                .param("c", currency).param("d", date).param("t", type).query(Long.class).single() > 0;
    }

    Optional<BigDecimal> approvedOn(String currency, LocalDate date, String type) {
        return jdbc.sql("SELECT rate FROM acct.exchange_rate WHERE currency_code = :c AND rate_date = :d AND rate_type = :t AND status = 'APPROVED'")
                .param("c", currency).param("d", date).param("t", type).query(BigDecimal.class).optional();
    }

    public List<RateView> rates(String currency, LocalDate from, LocalDate to) {
        access.require(READ);
        var c = currency == null || currency.isBlank() ? null : currency.trim().toUpperCase(Locale.ROOT);
        return jdbc.sql(SELECT + """
                WHERE (:c IS NULL OR r.currency_code = :c) AND (:f IS NULL OR r.rate_date >= :f) AND (:t IS NULL OR r.rate_date <= :t)
                ORDER BY r.rate_date DESC, r.currency_code, r.id DESC
                OFFSET 0 ROWS FETCH NEXT 1000 ROWS ONLY""")
                .param("c", new SqlParameterValue(Types.NVARCHAR, c)).param("f", new SqlParameterValue(Types.DATE, from))
                .param("t", new SqlParameterValue(Types.DATE, to)).query((rs, n) -> view(rs)).list();
    }

    public RateView rate(UUID id) {
        access.require(READ);
        return jdbc.sql(SELECT + " WHERE r.public_id = :id").param("id", id).query((rs, n) -> view(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Exchange rate " + id));
    }

    /** The approved rate for documents and journals in effect on {@code date}: the latest dated on or before it. */
    Optional<Rate> effective(String currency, LocalDate date) {
        return effective(currency, date, FxSettings.TRANSACTIONS);
    }

    /**
     * The approved rate for {@code use} in effect on {@code date}: the latest dated on or before it, of the type the
     * settings name for the use; with none named, of any type (for revaluation a closing rate first, else a transaction
     * rate first, when two types share the latest date).
     */
    Optional<Rate> effective(String currency, LocalDate date, String use) {
        var type = settings.rateType(use, date).orElse(null);
        var preferred = FxSettings.REVALUATION.equals(use) ? "CLOSING" : "TRANSACTION";
        return jdbc.sql("""
                SELECT TOP 1 currency_code, rate_date, rate FROM acct.exchange_rate
                WHERE currency_code = :c AND status = 'APPROVED' AND rate_date <= :d AND (:type IS NULL OR rate_type = :type)
                ORDER BY rate_date DESC, CASE WHEN rate_type = :pref THEN 0 WHEN rate_type = 'TRANSACTION' THEN 1 ELSE 2 END""")
                .param("c", currency).param("d", date).param("type", new SqlParameterValue(Types.NVARCHAR, type)).param("pref", preferred)
                .query((rs, n) -> new Rate(rs.getString(1).trim(), rs.getObject(2, LocalDate.class), CostAllocationService.plain(rs.getBigDecimal(3))))
                .optional();
    }

    public Optional<Rate> effectiveFor(String currency, LocalDate date) {
        access.require(READ);
        return effective(currency == null ? "" : currency.trim().toUpperCase(Locale.ROOT), date == null ? clock.today() : date);
    }

    /** The settings in force on a date, for the screen. */
    record SettingsView(LocalDate asOf, List<String> sources, Map<String, String> rateTypes, BigDecimal warnPercent, BigDecimal refusePercent,
            boolean revaluationAutoReverse) {
    }

    public SettingsView settings(LocalDate date) {
        access.require(READ);
        var d = date == null ? clock.today() : date;
        var types = new java.util.LinkedHashMap<String, String>();
        FxSettings.USES.forEach(u -> settings.rateType(u, d).ifPresent(t -> types.put(u, t)));
        var t = settings.tolerance(d);
        return new SettingsView(d, settings.sources(d), types, t.warnPercent(), t.refusePercent(), settings.autoReverse(d));
    }

    private static final String SELECT = """
            SELECT r.public_id, r.currency_code, r.rate_date, r.rate, r.source, r.status, r.replaces_id, r.prepared_by, r.prepared_at,
                   r.decided_by, r.decided_at, r.decision_reason, r.rate_type, r.previous_rate, r.variance_pct, r.variance_note
            FROM acct.exchange_rate r
            """;

    private RateView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedBy = rs.getObject(10) == null ? null : rs.getLong(10);
        var decidedAt = rs.getObject(11, LocalDateTime.class);
        var prev = rs.getBigDecimal(14);
        var pct = rs.getBigDecimal(15);
        return new RateView(rs.getObject(1, UUID.class), rs.getString(2).trim(), rs.getObject(3, LocalDate.class), CostAllocationService.plain(rs.getBigDecimal(4)),
                rs.getString(5), rs.getString(6), rs.getObject(7) != null, name(rs.getLong(8)), rs.getObject(9, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(12), rs.getString(13),
                prev == null ? null : CostAllocationService.plain(prev), pct == null ? null : pct.setScale(2, RoundingMode.HALF_UP), rs.getString(16));
    }

    static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static String abbreviate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 199) + "…";
    }

    private static String abbreviate500(String s) {
        return s == null ? null : s.length() > 500 ? s.substring(0, 500) : s;
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }
}
