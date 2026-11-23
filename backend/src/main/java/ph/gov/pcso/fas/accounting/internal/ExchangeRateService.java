package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
 * its source (e.g. the reference rate PCSO adopts) and usable only once someone else approves it ({@value #WORKFLOW}).
 * The rate in effect on a date is the latest approved rate dated on or before it. An approved rate is never edited: a
 * correction is a new rate for the same date that, on approval, supersedes it; journals keep the rate they used.
 */
@Service
class ExchangeRateService {

    static final String READ = "acct:fx:read";
    static final String MAINTAIN = "acct:fx:maintain";
    static final String WORKFLOW = "ACCT_FX_RATE";
    static final String FUNCTIONAL = "PHP";

    private final JdbcClient jdbc;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ExchangeRateService(JdbcClient jdbc, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record Currency(String code, String name, int minorUnits, boolean active) {
    }

    record CurrencyInput(String code, String name, Integer minorUnits) {
    }

    record RateInput(String currency, LocalDate rateDate, BigDecimal rate, String source) {
    }

    record RateView(UUID id, String currency, LocalDate rateDate, BigDecimal rate, String source, String status, boolean correction,
            String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason) {
    }

    /** An approved rate as used for a translation. */
    record Rate(String currency, LocalDate rateDate, BigDecimal rate) {
    }

    // --- currencies ---

    public List<Currency> currencies() {
        access.require(READ);
        return jdbc.sql("SELECT code, name, minor_units, active FROM acct.currency ORDER BY CASE WHEN code = 'PHP' THEN 0 ELSE 1 END, code")
                .query((rs, n) -> new Currency(rs.getString(1).trim(), rs.getString(2), rs.getInt(3), rs.getBoolean(4))).list();
    }

    @Transactional
    public Currency addCurrency(CurrencyInput in) {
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
        jdbc.sql("INSERT INTO acct.currency (code, name, minor_units, active, created_at, created_by) VALUES (:c, :n, :m, 1, :at, :by)")
                .param("c", code).param("n", in.name().trim()).param("m", minor).param("at", utc(clock.now()))
                .param("by", currentUser.requireId()).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", "CURRENCY_ADDED").object("Currency", code)
                .after(Map.of("name", in.name().trim(), "minorUnits", minor)).build());
        return currency(code).orElseThrow();
    }

    @Transactional
    public Currency setActive(String code, boolean active) {
        access.require(MAINTAIN);
        var c = currency(code == null ? "" : code.trim().toUpperCase(Locale.ROOT)).orElseThrow(() -> new Errors.NotFound("Currency " + code));
        if (c.code().equals(FUNCTIONAL)) {
            throw new Errors.RuleViolation("FUNCTIONAL_CURRENCY", "The functional currency cannot be deactivated");
        }
        jdbc.sql("UPDATE acct.currency SET active = :a WHERE code = :c").param("a", active).param("c", c.code()).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", active ? "CURRENCY_ACTIVATED" : "CURRENCY_DEACTIVATED").object("Currency", c.code()).build());
        return currency(c.code()).orElseThrow();
    }

    Optional<Currency> currency(String code) {
        return jdbc.sql("SELECT code, name, minor_units, active FROM acct.currency WHERE code = :c").param("c", code)
                .query((rs, n) -> new Currency(rs.getString(1).trim(), rs.getString(2), rs.getInt(3), rs.getBoolean(4))).optional();
    }

    // --- rates ---

    /** Enters a rate for approval; if an approved rate exists for that date, this is its correction. */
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
        var pending = jdbc.sql("SELECT COUNT(*) FROM acct.exchange_rate WHERE currency_code = :c AND rate_date = :d AND status = 'PENDING'")
                .param("c", c.code()).param("d", in.rateDate()).query(Long.class).single();
        if (pending > 0) {
            throw new Errors.Conflict("RATE_PENDING", "A " + c.code() + " rate for " + in.rateDate() + " is already waiting for approval");
        }
        var replaces = jdbc.sql("SELECT id FROM acct.exchange_rate WHERE currency_code = :c AND rate_date = :d AND status = 'APPROVED'")
                .param("c", c.code()).param("d", in.rateDate()).query(Long.class).optional().orElse(null);
        var id = UUID.randomUUID();
        var actor = currentUser.requireId();
        jdbc.sql("""
                INSERT INTO acct.exchange_rate (public_id, currency_code, rate_date, rate, source, status, replaces_id, prepared_by, prepared_at)
                VALUES (:id, :c, :d, :r, :s, 'PENDING', :rep, :by, :at)""")
                .param("id", id).param("c", c.code()).param("d", in.rateDate()).param("r", in.rate()).param("s", in.source().trim())
                .param("rep", new SqlParameterValue(Types.BIGINT, replaces)).param("by", actor).param("at", utc(clock.now())).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), (replaces == null ? "Exchange rate " : "Corrected exchange rate ")
                + c.code() + " " + in.rateDate() + ": ₱" + in.rate().stripTrailingZeros().toPlainString(), null, null, null, null, Set.of()));
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", replaces == null ? "RATE_ENTERED" : "RATE_CORRECTION_ENTERED").object("ExchangeRate", id)
                .transactionRef(c.code() + " " + in.rateDate()).after(Map.of("rate", in.rate().toPlainString(), "source", in.source().trim())).build());
        return rate(id);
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
                .param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null : e.reason().length() > 500 ? e.reason().substring(0, 500) : e.reason()))
                .param("id", row[0]).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", approved ? "RATE_APPROVED" : "RATE_REJECTED").object("ExchangeRate", id)
                .transactionRef(row[3] + " " + row[4]).after(Map.of("rate", ((BigDecimal) row[5]).toPlainString())).build());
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

    /** The approved rate in effect on {@code date}: the latest dated on or before it. */
    Optional<Rate> effective(String currency, LocalDate date) {
        return jdbc.sql("""
                SELECT TOP 1 currency_code, rate_date, rate FROM acct.exchange_rate
                WHERE currency_code = :c AND status = 'APPROVED' AND rate_date <= :d ORDER BY rate_date DESC""")
                .param("c", currency).param("d", date)
                .query((rs, n) -> new Rate(rs.getString(1).trim(), rs.getObject(2, LocalDate.class), CostAllocationService.plain(rs.getBigDecimal(3))))
                .optional();
    }

    public Optional<Rate> effectiveFor(String currency, LocalDate date) {
        access.require(READ);
        return effective(currency == null ? "" : currency.trim().toUpperCase(Locale.ROOT), date == null ? clock.today() : date);
    }

    private static final String SELECT = """
            SELECT r.public_id, r.currency_code, r.rate_date, r.rate, r.source, r.status, r.replaces_id, r.prepared_by, r.prepared_at,
                   r.decided_by, r.decided_at, r.decision_reason
            FROM acct.exchange_rate r
            """;

    private RateView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedBy = rs.getObject(10) == null ? null : rs.getLong(10);
        var decidedAt = rs.getObject(11, LocalDateTime.class);
        return new RateView(rs.getObject(1, UUID.class), rs.getString(2).trim(), rs.getObject(3, LocalDate.class), CostAllocationService.plain(rs.getBigDecimal(4)),
                rs.getString(5), rs.getString(6), rs.getObject(7) != null, name(rs.getLong(8)), rs.getObject(9, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(12));
    }

    static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }
}
