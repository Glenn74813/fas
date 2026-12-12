package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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

/**
 * Cash-flow forecast scenarios (TOR 15.16): named sets of assumptions for the years ahead (recurring receipts and payments
 * of each fund, a yearly amount growing or falling by a rate) and how the open documents are expected to be settled
 * (the share of open receipts collected, and the days receipts and payments come after they fall due). A scenario is
 * prepared, submitted, and approved by someone else before the forecast uses it; an approved scenario is never changed,
 * only retired (a new one is prepared instead). Every step is in the audit trail.
 *
 * <p>A scenario may be marked the <b>default</b> from a date: the forecast opens on the approved default scenario in
 * force on the day (the latest default date not after it), so a later approved default replaces an earlier one from its
 * own date. A scenario marked <b>placeholder</b> holds assumptions PCSO has not confirmed and is labelled so on screen;
 * PCSO replaces it by approving its own default scenario.
 */
@Service
class CashForecastScenarios {

    static final String PREPARE = "rpt:forecast:prepare";
    static final String APPROVE = "rpt:forecast:approve";
    static final Set<String> KINDS = Set.of("BASE", "OPTIMISTIC", "PESSIMISTIC", "OTHER");

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CashForecastScenarios(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** One assumption as entered. */
    record AssumptionInput(String fundCode, String direction, String category, String basis, BigDecimal annualAmount, BigDecimal growthPct,
            int fromYear, int toYear) {
    }

    /** {@code placeholder}: assumptions PCSO has not confirmed; {@code defaultScenario}: the forecast's default from {@code defaultFrom}. */
    record ScenarioInput(String name, String kind, String description, BigDecimal receiptsPct, Integer receiptDelayDays, Integer paymentDelayDays,
            List<AssumptionInput> assumptions, Boolean placeholder, Boolean defaultScenario, java.time.LocalDate defaultFrom) {

        ScenarioInput(String name, String kind, String description, BigDecimal receiptsPct, Integer receiptDelayDays, Integer paymentDelayDays,
                List<AssumptionInput> assumptions) {
            this(name, kind, description, receiptsPct, receiptDelayDays, paymentDelayDays, assumptions, null, null, null);
        }
    }

    record Assumption(int lineNo, String fundCode, String direction, String category, String basis, BigDecimal annualAmount, BigDecimal growthPct,
            int fromYear, int toYear) {
    }

    /** {@code mine}: prepared by the caller (so the caller cannot approve it). */
    record Scenario(UUID id, String name, String kind, String description, BigDecimal receiptsPct, int receiptDelayDays, int paymentDelayDays,
            String status, String preparedBy, Instant preparedAt, Instant submittedAt, String decidedBy, Instant decidedAt, String decisionReason,
            boolean mine, List<Assumption> assumptions, boolean placeholder, boolean defaultScenario, java.time.LocalDate defaultFrom) {
    }

    // --- reading ---

    @Transactional(readOnly = true)
    public List<Scenario> list() {
        requireAny();
        return load("1 = 1", Map.of());
    }

    @Transactional(readOnly = true)
    public Scenario get(UUID id) {
        requireAny();
        return load("s.public_id = :id", Map.of("id", id)).stream().findFirst().orElseThrow(() -> new Errors.NotFound("Forecast scenario"));
    }

    /** The internal id of an approved scenario, for the forecast; refused when it is not approved. */
    @Transactional(readOnly = true)
    Scenario approved(UUID id) {
        var s = get(id);
        if (!"APPROVED".equals(s.status())) {
            throw new Errors.RuleViolation("SCENARIO_NOT_APPROVED", "Scenario \"" + s.name() + "\" is not approved; the forecast uses approved scenarios only");
        }
        return s;
    }

    Long internalId(UUID id) {
        return jdbc.sql("SELECT id FROM rpt.cash_forecast_scenario WHERE public_id = :id").param("id", id).query(Long.class).optional().orElse(null);
    }

    /** The approved default scenario in force today. */
    @Transactional(readOnly = true)
    public java.util.Optional<Scenario> defaultInForce() {
        return defaultOn(clock.today());
    }

    /** The approved default scenario in force on a date: the latest default date not after it (then the latest decided). */
    @Transactional(readOnly = true)
    java.util.Optional<Scenario> defaultOn(java.time.LocalDate date) {
        requireAny();
        var id = jdbc.sql("""
                SELECT TOP 1 public_id FROM rpt.cash_forecast_scenario
                WHERE status = 'APPROVED' AND is_default = 1 AND default_from <= :d
                ORDER BY default_from DESC, decided_at DESC, id DESC""").param("d", date).query(String.class).optional();
        return id.map(v -> get(UUID.fromString(v)));
    }

    // --- preparing ---

    @Transactional
    public Scenario create(ScenarioInput in) {
        access.require(PREPARE);
        var v = validate(in);
        var id = UUID.randomUUID();
        var me = currentUser.requireId();
        jdbc.sql("""
                INSERT INTO rpt.cash_forecast_scenario (public_id, name, kind, description, receipts_pct, receipt_delay_days, payment_delay_days, status,
                    prepared_by, prepared_at, row_version, is_placeholder, is_default, default_from)
                VALUES (:id, :name, :kind, :desc, :pct, :rd, :pd, 'DRAFT', :me, :at, 0, :ph, :def, :from)""")
                .param("ph", Boolean.TRUE.equals(v.placeholder())).param("def", Boolean.TRUE.equals(v.defaultScenario()))
                .param("from", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DATE, v.defaultFrom()))
                .param("id", id).param("name", v.name()).param("kind", v.kind()).param("desc", v.description()).param("pct", v.receiptsPct())
                .param("rd", v.receiptDelayDays()).param("pd", v.paymentDelayDays()).param("me", me).param("at", Timestamp.from(clock.now())).update();
        var dbId = internalId(id);
        insertAssumptions(dbId, v.assumptions());
        audit.record(AuditEntry.of("financialreporting", "cash-forecast", "SCENARIO_CREATED").object("Forecast scenario", v.name())
                .after(Map.of("kind", v.kind(), "assumptions", v.assumptions().size(), "placeholder", Boolean.TRUE.equals(v.placeholder()),
                        "defaultFrom", v.defaultFrom() == null ? "" : v.defaultFrom().toString())).build());
        return get(id);
    }

    /** Changes a draft or rejected scenario (it goes back to draft); the one who changes it becomes its preparer. */
    @Transactional
    public Scenario update(UUID id, ScenarioInput in) {
        access.require(PREPARE);
        var s = get(id);
        if (!"DRAFT".equals(s.status()) && !"REJECTED".equals(s.status())) {
            throw new Errors.Conflict("SCENARIO_STATUS", "Only a draft or rejected scenario is changed; prepare a new one instead");
        }
        var v = validate(in);
        var dbId = internalId(id);
        jdbc.sql("""
                UPDATE rpt.cash_forecast_scenario SET name = :name, kind = :kind, description = :desc, receipts_pct = :pct, receipt_delay_days = :rd,
                    payment_delay_days = :pd, is_placeholder = :ph, is_default = :def, default_from = :from, status = 'DRAFT', prepared_by = :me, prepared_at = :at, submitted_at = NULL, decided_by = NULL,
                    decided_at = NULL, decision_reason = NULL, row_version = row_version + 1
                WHERE id = :id""").param("name", v.name()).param("kind", v.kind()).param("desc", v.description()).param("pct", v.receiptsPct())
                .param("ph", Boolean.TRUE.equals(v.placeholder())).param("def", Boolean.TRUE.equals(v.defaultScenario()))
                .param("from", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DATE, v.defaultFrom()))
                .param("rd", v.receiptDelayDays()).param("pd", v.paymentDelayDays()).param("me", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).param("id", dbId).update();
        jdbc.sql("DELETE FROM rpt.cash_forecast_assumption WHERE scenario_id = :id").param("id", dbId).update();
        insertAssumptions(dbId, v.assumptions());
        audit.record(AuditEntry.of("financialreporting", "cash-forecast", "SCENARIO_CHANGED").object("Forecast scenario", v.name())
                .before(Map.of("name", s.name(), "assumptions", s.assumptions().size())).after(Map.of("assumptions", v.assumptions().size())).build());
        return get(id);
    }

    @Transactional
    public Scenario submit(UUID id) {
        access.require(PREPARE);
        var s = get(id);
        if (!"DRAFT".equals(s.status())) {
            throw new Errors.Conflict("SCENARIO_STATUS", "Only a draft scenario is submitted");
        }
        if (s.assumptions().isEmpty() && s.receiptsPct().compareTo(new BigDecimal("100")) == 0 && s.receiptDelayDays() == 0 && s.paymentDelayDays() == 0) {
            throw new Errors.RuleViolation("SCENARIO_EMPTY", "Give at least one assumption, or a share or delay for the open documents");
        }
        move(id, "DRAFT", "PENDING_APPROVAL", "submitted_at = :at", null, null);
        audit.record(AuditEntry.of("financialreporting", "cash-forecast", "SCENARIO_SUBMITTED").object("Forecast scenario", s.name()).build());
        return get(id);
    }

    // --- deciding ---

    @Transactional
    public Scenario approve(UUID id, String reason) {
        return decide(id, "PENDING_APPROVAL", "APPROVED", reason, false);
    }

    @Transactional
    public Scenario reject(UUID id, String reason) {
        return decide(id, "PENDING_APPROVAL", "REJECTED", reason, true);
    }

    /** An approved scenario no longer to be used (kept, with the baselines saved from it). */
    @Transactional
    public Scenario retire(UUID id, String reason) {
        return decide(id, "APPROVED", "RETIRED", reason, true);
    }

    private Scenario decide(UUID id, String from, String to, String reason, boolean reasonRequired) {
        access.require(APPROVE);
        var s = get(id);
        if (!from.equals(s.status())) {
            throw new Errors.Conflict("SCENARIO_STATUS", "Scenario \"" + s.name() + "\" is " + readable(s.status()));
        }
        var me = currentUser.requireId();
        var preparer = jdbc.sql("SELECT prepared_by FROM rpt.cash_forecast_scenario WHERE public_id = :id").param("id", id).query(Long.class).single();
        if (preparer == me) {
            throw new Errors.SodViolation("PREPARER_DECIDES", "The preparer of a forecast scenario cannot approve, reject or retire it");
        }
        var why = reason == null || reason.isBlank() ? null : reason.trim();
        if (reasonRequired && why == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason");
        }
        move(id, from, to, "decided_by = :me, decided_at = :at, decision_reason = :why", me, why);
        audit.record(AuditEntry.of("financialreporting", "cash-forecast", "SCENARIO_" + to).object("Forecast scenario", s.name()).reason(why).build());
        return get(id);
    }

    private void move(UUID id, String from, String to, String set, Long me, String why) {
        var n = jdbc.sql("UPDATE rpt.cash_forecast_scenario SET status = :to, " + set + ", row_version = row_version + 1 WHERE public_id = :id AND status = :from")
                .param("to", to).param("from", from).param("id", id).param("at", Timestamp.from(clock.now()))
                .param("me", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, me))
                .param("why", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, why)).update();
        if (n != 1) {
            throw new Errors.Conflict("SCENARIO_STATUS", "The scenario was changed by someone else; reload it");
        }
    }

    // --- helpers ---

    private void requireAny() {
        if (!access.can(AccomplishmentReport.READ, AccessGuard.Scope.ANY) && !access.can(PREPARE, AccessGuard.Scope.ANY)
                && !access.can(APPROVE, AccessGuard.Scope.ANY)) {
            throw new Errors.Forbidden(AccomplishmentReport.READ);
        }
    }

    private void insertAssumptions(long scenarioId, List<AssumptionInput> list) {
        int n = 0;
        for (var a : list) {
            jdbc.sql("""
                    INSERT INTO rpt.cash_forecast_assumption (scenario_id, line_no, fund_code, direction, category, basis, annual_amount, growth_pct,
                        from_year, to_year)
                    VALUES (:s, :n, :fund, :dir, :cat, :basis, :amount, :growth, :fy, :ty)""").param("s", scenarioId).param("n", ++n)
                    .param("fund", a.fundCode()).param("dir", a.direction()).param("cat", a.category())
                    .param("basis", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, a.basis()))
                    .param("amount", a.annualAmount()).param("growth", a.growthPct()).param("fy", a.fromYear()).param("ty", a.toYear()).update();
        }
    }

    /** Checks and normalizes what was entered. */
    private ScenarioInput validate(ScenarioInput in) {
        if (in == null || in.name() == null || in.name().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the scenario a name");
        }
        if (in.name().trim().length() > 120 || in.description() != null && in.description().trim().length() > 1000) {
            throw new Errors.RuleViolation("TOO_LONG", "The name is at most 120 characters and the description 1,000");
        }
        var kind = in.kind() == null || in.kind().isBlank() ? "BASE" : in.kind().trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new Errors.RuleViolation("INVALID_KIND", "A scenario is a base, optimistic, pessimistic or other case");
        }
        var pct = in.receiptsPct() == null ? new BigDecimal("100") : in.receiptsPct();
        if (pct.signum() < 0 || pct.compareTo(new BigDecimal("200")) > 0) {
            throw new Errors.RuleViolation("INVALID_PERCENT", "The share of open receipts collected is 0 to 200 percent");
        }
        int rd = in.receiptDelayDays() == null ? 0 : in.receiptDelayDays();
        int pd = in.paymentDelayDays() == null ? 0 : in.paymentDelayDays();
        if (rd < 0 || rd > 365 || pd < 0 || pd > 365) {
            throw new Errors.RuleViolation("INVALID_DELAY", "Delays are 0 to 365 days");
        }
        var funds = jdbc.sql("SELECT code FROM org.fund WHERE active = 1").query(String.class).set();
        var out = new ArrayList<AssumptionInput>();
        int line = 0;
        for (var a : in.assumptions() == null ? List.<AssumptionInput>of() : in.assumptions()) {
            line++;
            var fund = a.fundCode() == null ? "" : a.fundCode().trim().toUpperCase(Locale.ROOT);
            if (!funds.contains(fund)) {
                throw new Errors.RuleViolation("INVALID_FUND", "Assumption " + line + ": choose the fund");
            }
            var dir = a.direction() == null ? "" : a.direction().trim().toUpperCase(Locale.ROOT);
            if (!dir.equals("IN") && !dir.equals("OUT")) {
                throw new Errors.RuleViolation("INVALID_DIRECTION", "Assumption " + line + ": a receipt or a payment");
            }
            if (a.category() == null || a.category().isBlank()) {
                throw new Errors.RuleViolation("REQUIRED", "Assumption " + line + ": say what it is");
            }
            if (a.category().trim().length() > 120 || a.basis() != null && a.basis().trim().length() > 500) {
                throw new Errors.RuleViolation("TOO_LONG", "Assumption " + line + ": what it is takes at most 120 characters, its basis 500");
            }
            if (a.annualAmount() == null || a.annualAmount().signum() < 0) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "Assumption " + line + ": give the yearly amount (zero or more)");
            }
            var growth = a.growthPct() == null ? BigDecimal.ZERO : a.growthPct();
            if (growth.compareTo(new BigDecimal("-100")) < 0 || growth.compareTo(new BigDecimal("1000")) > 0) {
                throw new Errors.RuleViolation("INVALID_GROWTH", "Assumption " + line + ": the yearly change is -100 to 1000 percent");
            }
            if (a.fromYear() < 2000 || a.toYear() < a.fromYear() || a.toYear() - a.fromYear() >= 10) {
                throw new Errors.RuleViolation("INVALID_YEARS", "Assumption " + line + ": give the first and last year (at most ten years)");
            }
            out.add(new AssumptionInput(fund, dir, a.category().trim(), a.basis() == null || a.basis().isBlank() ? null : a.basis().trim(),
                    a.annualAmount(), growth, a.fromYear(), a.toYear()));
        }
        var isDefault = Boolean.TRUE.equals(in.defaultScenario());
        if (isDefault && in.defaultFrom() == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the date the scenario becomes the default");
        }
        return new ScenarioInput(in.name().trim(), kind, in.description() == null || in.description().isBlank() ? null : in.description().trim(), pct, rd,
                pd, out, Boolean.TRUE.equals(in.placeholder()), isDefault, isDefault ? in.defaultFrom() : null);
    }

    private List<Scenario> load(String where, Map<String, Object> params) {
        var me = currentUser.requireId();
        var names = new HashMap<Long, String>();
        var rows = jdbc.sql("""
                SELECT s.id, s.public_id, s.name, s.kind, s.description, s.receipts_pct, s.receipt_delay_days, s.payment_delay_days, s.status,
                       s.prepared_by, s.prepared_at, s.submitted_at, s.decided_by, s.decided_at, s.decision_reason,
                       s.is_placeholder, s.is_default, s.default_from
                FROM rpt.cash_forecast_scenario s WHERE %s ORDER BY s.prepared_at DESC, s.id DESC""".formatted(where)).params(params)
                .query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getBigDecimal(6), rs.getInt(7), rs.getInt(8), rs.getString(9), rs.getLong(10), instant(rs.getObject(11, LocalDateTime.class)),
                        instant(rs.getObject(12, LocalDateTime.class)), rs.getObject(13, Long.class), instant(rs.getObject(14, LocalDateTime.class)),
                        rs.getString(15), rs.getBoolean(16), rs.getBoolean(17), rs.getObject(18, java.time.LocalDate.class)}).list();
        var out = new ArrayList<Scenario>();
        for (var r : rows) {
            var assumptions = jdbc.sql("""
                    SELECT line_no, fund_code, direction, category, basis, annual_amount, growth_pct, from_year, to_year
                    FROM rpt.cash_forecast_assumption WHERE scenario_id = :id ORDER BY line_no""").param("id", r[0])
                    .query((rs, n) -> new Assumption(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6),
                            rs.getBigDecimal(7), rs.getInt(8), rs.getInt(9))).list();
            var preparer = (Long) r[9];
            var decider = (Long) r[12];
            out.add(new Scenario((UUID) r[1], (String) r[2], (String) r[3], (String) r[4], (BigDecimal) r[5], (Integer) r[6], (Integer) r[7], (String) r[8],
                    name(names, preparer), (Instant) r[10], (Instant) r[11], decider == null ? null : name(names, decider), (Instant) r[13], (String) r[14],
                    preparer == me, assumptions, (Boolean) r[15], (Boolean) r[16], (java.time.LocalDate) r[17]));
        }
        return out;
    }

    private String name(Map<Long, String> names, long id) {
        return names.computeIfAbsent(id, k -> users.find(k).map(UserDirectory.UserRef::displayName).orElse("user " + k));
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    private static String readable(String status) {
        return status.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
