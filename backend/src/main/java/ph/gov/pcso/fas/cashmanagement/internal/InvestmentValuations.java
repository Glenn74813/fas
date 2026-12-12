package ph.gov.pcso.fas.cashmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.MaturityProfile;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Valuations of investments under PFRS 9 and PFRS 13, each prepared by the accountant ({@value #MANAGE}) and posted
 * when another person approves it ({@value #APPROVE}):
 * <ul>
 * <li><b>Fair value</b> with its level in the hierarchy (PFRS 13 ¶72-90). An investment at fair value through profit or
 * loss takes the change to profit or loss (Dr/Cr the investment, Cr {@code INVESTMENT/FV_GAIN} or Dr
 * {@code INVESTMENT/FV_LOSS}); one at fair value through other comprehensive income to the fair value reserve in equity
 * ({@code INVESTMENT/FV_RESERVE}, PFRS 9 ¶5.7.10). At amortised cost the fair value is only disclosed (PFRS 7 ¶25).</li>
 * <li><b>Expected credit losses</b> (PFRS 9 ¶5.5): the stage (1: 12-month losses; 2: lifetime, credit risk increased
 * significantly; 3: lifetime, credit-impaired) and the loss rate of the investment's kind for that stage (setting
 * {@value #RATES_KEY}) on its gross carrying amount give the allowance required; the change is Dr
 * {@code INVESTMENT/ECL_LOSS} / Cr {@code INVESTMENT/ECL_ALLOWANCE} (or the reverse to {@code ECL_REVERSAL}); for FVOCI
 * the allowance is recognised in other comprehensive income instead of reducing the carrying amount (¶5.5.2).
 * Investments at fair value through profit or loss have no allowance.</li>
 * </ul>
 */
@Service
class InvestmentValuations {

    static final String RATES_KEY = "cash.investment-ecl-rates";
    static final String READ = "cash:report:read";
    static final String MANAGE = "rpt:statement:manage";
    static final String APPROVE = "rpt:statement:approve";

    record Rate(String kind, BigDecimal stage1, BigDecimal stage2, BigDecimal stage3) {
    }

    record Rates(List<Rate> rates, String basis) {
    }

    record ValuationInput(UUID investmentId, String kind, LocalDate valuedOn, BigDecimal fairValue, Integer fairValueLevel, Integer stage, String basis) {
    }

    record ValuationView(UUID id, UUID investmentId, String reference, String issuer, String classification, String kind, LocalDate valuedOn,
            BigDecimal fairValue, Integer fairValueLevel, Integer stage, BigDecimal rate, BigDecimal exposure, BigDecimal required, BigDecimal adjustment,
            String basis, String status, String journalNo, boolean mine, Instant preparedAt, Instant approvedAt) {
    }

    private final JdbcClient jdbc;
    private final Investments investments;
    private final AccountDetermination rules;
    private final PostingApi posting;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    InvestmentValuations(JdbcClient jdbc, Investments investments, AccountDetermination rules, PostingApi posting, ConfigLookup config, ObjectMapper json,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.investments = investments;
        this.rules = rules;
        this.posting = posting;
        this.config = config;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    static Rates parse(String value, ObjectMapper json) {
        Rates r;
        try {
            r = json.readValue(value, Rates.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give JSON like {\"rates\": [{\"kind\": \"TIME_DEPOSIT\", \"stage1\": 0.001, \"stage2\": 0.02, \"stage3\": 0.45}], "
                    + "\"basis\": \"...\"}");
        }
        if (r.rates() == null || r.rates().isEmpty() || r.basis() == null || r.basis().isBlank()) {
            throw new IllegalArgumentException("List the rates of at least one kind of investment, and give their basis");
        }
        for (var x : r.rates()) {
            if (x.kind() == null || !Investments.KINDS_ALL.contains(x.kind())) {
                throw new IllegalArgumentException("The kind is TIME_DEPOSIT, TREASURY_BILL, TREASURY_BOND or OTHER");
            }
            for (var v : new BigDecimal[] {x.stage1(), x.stage2(), x.stage3()}) {
                if (v == null || v.signum() < 0 || v.compareTo(BigDecimal.ONE) > 0) {
                    throw new IllegalArgumentException("Each stage's rate of " + x.kind() + " is from 0 to 1");
                }
            }
            if (x.stage1().compareTo(x.stage2()) > 0 || x.stage2().compareTo(x.stage3()) > 0) {
                throw new IllegalArgumentException("The 12-month rate is not above the lifetime rates, and stage 2 not above stage 3, for " + x.kind());
            }
        }
        if (r.rates().stream().map(Rate::kind).distinct().count() != r.rates().size()) {
            throw new IllegalArgumentException("Each kind is listed once");
        }
        return r;
    }

    @Transactional(readOnly = true)
    public List<ValuationView> list() {
        // the cash reports' readers, and the approver of valuations
        try {
            access.require(READ);
        } catch (RuntimeException e) {
            access.require(APPROVE);
        }
        return jdbc.sql("SELECT TOP 500 public_id FROM cash.investment_valuation ORDER BY id DESC").query(UUID.class).list().stream().map(this::get).toList();
    }

    @Transactional
    public ValuationView propose(ValuationInput in) {
        access.require(MANAGE);
        var i = investments.get(in.investmentId() == null ? new UUID(0, 0) : in.investmentId());
        if (!"ACTIVE".equals(i.status())) {
            throw new Errors.RuleViolation("INVESTMENT_STATUS", "Only an active investment is valued");
        }
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase(java.util.Locale.ROOT);
        var on = in.valuedOn() == null ? clock.today() : in.valuedOn();
        if (on.isAfter(clock.today()) || on.isBefore(i.placedOn())) {
            throw new Errors.RuleViolation("INVALID_DATE", "Value it on a date from its placement up to today");
        }
        if (in.basis() == null || in.basis().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "FAIR_VALUE".equals(kind) ? "Give the source of the fair value: the quoted price (e.g. BVAL of the day) or the "
                    + "valuation technique and inputs" : "Give the evidence for the stage, e.g. the issuer's credit rating and days past due");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM cash.investment_valuation v JOIN cash.investment i ON i.id = v.investment_id WHERE i.public_id = :i AND v.status = 'PENDING'")
                .param("i", i.id()).query(Integer.class).single() > 0) {
            throw new Errors.Conflict("VALUATION_PENDING", "A valuation of " + i.reference() + " is already waiting for approval");
        }
        BigDecimal fair = null;
        Integer level = null;
        Integer stage = null;
        BigDecimal rate = null;
        BigDecimal exposure = null;
        BigDecimal required;
        BigDecimal adjustment;
        switch (kind) {
            case "FAIR_VALUE" -> {
                fair = in.fairValue();
                if (fair == null || fair.signum() < 0 || fair.stripTrailingZeros().scale() > 2) {
                    throw new Errors.RuleViolation("AMOUNT_INVALID", "Give the fair value in pesos and centavos");
                }
                level = in.fairValueLevel();
                if (level == null || level < 1 || level > 3) {
                    throw new Errors.RuleViolation("LEVEL_INVALID", "Give the level: 1 quoted price in an active market, 2 other observable inputs, 3 unobservable "
                            + "inputs (PFRS 13 ¶76-90)");
                }
                required = fair.setScale(2, RoundingMode.HALF_UP);
                adjustment = "AMORTISED_COST".equals(i.classification()) ? BigDecimal.ZERO.setScale(2) : required.subtract(i.carryingAmount()).setScale(2, RoundingMode.HALF_UP);
            }
            case "ECL" -> {
                if ("FVTPL".equals(i.classification())) {
                    throw new Errors.RuleViolation("NO_ECL", "An investment at fair value through profit or loss has no loss allowance (PFRS 9 ¶5.5.1)");
                }
                stage = in.stage();
                if (stage == null || stage < 1 || stage > 3) {
                    throw new Errors.RuleViolation("STAGE_INVALID", "Give the stage: 1 (12-month losses), 2 (credit risk increased significantly) or 3 (credit-impaired)");
                }
                rate = rate(i.kind(), stage, on);
                exposure = i.cost().add(i.amortisation()).setScale(2, RoundingMode.HALF_UP);
                required = exposure.multiply(rate).setScale(2, RoundingMode.HALF_UP);
                adjustment = required.subtract(i.eclAllowance()).setScale(2, RoundingMode.HALF_UP);
            }
            default -> throw new Errors.RuleViolation("KIND_INVALID", "Value its fair value or its expected credit losses");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO cash.investment_valuation (public_id, investment_id, kind, valued_on, fair_value, fair_value_level, stage, rate, exposure, required,
                    adjustment, basis, status, prepared_by, prepared_at)
                SELECT :id, id, :k, :d, :fv, :lv, :st, :r, :ex, :req, :adj, :b, 'PENDING', :by, :at FROM cash.investment WHERE public_id = :i""").param("id", id)
                .param("k", kind).param("d", on).param("fv", new SqlParameterValue(Types.DECIMAL, fair)).param("lv", new SqlParameterValue(Types.TINYINT, level))
                .param("st", new SqlParameterValue(Types.TINYINT, stage)).param("r", new SqlParameterValue(Types.DECIMAL, rate))
                .param("ex", new SqlParameterValue(Types.DECIMAL, exposure)).param("req", required).param("adj", adjustment).param("b", in.basis().trim())
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).param("i", i.id()).update();
        audit.record(AuditEntry.of("cashmanagement", "investment", "INVESTMENT_" + kind + "_PROPOSED").object("Investment", i.reference())
                .after(Map.of("required", required.toPlainString(), "adjustment", adjustment.toPlainString())).reason(in.basis().trim()).build());
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Awaiting("Valuation of investment " + i.reference() + " as of " + on, APPROVE,
                ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY, currentUser.requireId(), "/pfrs"));
        return get(id);
    }

    private BigDecimal rate(String kind, int stage, LocalDate on) {
        var rates = parse(config.effective(RATES_KEY, on).orElseThrow(() -> new Errors.RuleViolation("RATES_NOT_SET",
                "No approved " + RATES_KEY + " is in force on " + on + "; ask Accounting to set the expected credit loss rates of investments")).value(), json);
        var r = rates.rates().stream().filter(x -> x.kind().equals(kind)).findFirst().orElseThrow(() -> new Errors.RuleViolation("RATES_NOT_SET",
                "The approved expected credit loss rates do not cover " + kind));
        return switch (stage) {
            case 1 -> r.stage1();
            case 2 -> r.stage2();
            default -> r.stage3();
        };
    }

    /** Tells approvers and preparers (TOR 8.1). */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher noticeEvents;

    private void notice(Object event) {
        if (noticeEvents != null) {
            noticeEvents.publishEvent(event);
        }
    }

    @Transactional
    public ValuationView approve(UUID id) {
        access.require(APPROVE);
        var row = jdbc.sql("""
                SELECT v.prepared_by, v.prepared_at, v.status, i.public_id FROM cash.investment_valuation v JOIN cash.investment i ON i.id = v.investment_id
                WHERE v.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getString(3),
                rs.getObject(4, UUID.class)}).optional().orElseThrow(() -> new Errors.NotFound("Valuation " + id));
        if ((long) row[0] == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-PFRS", "The valuation is approved by someone other than the person who prepared it");
        }
        if (!"PENDING".equals(row[2])) {
            throw new Errors.Conflict("ALREADY_DECIDED", "The valuation is already decided");
        }
        var v = get(id);
        var i = investments.get((UUID) row[3]);
        if (!"ACTIVE".equals(i.status())) {
            throw new Errors.RuleViolation("INVESTMENT_STATUS", "The investment is no longer active; reject this");
        }
        var on = v.valuedOn();
        var fund = i.fundCode();
        var unit = (UUID) investments.bankOf(i.id()).get("unit");
        var lines = new ArrayList<PostingApi.Line>();
        String text;
        BigDecimal adjustment;
        if ("FAIR_VALUE".equals(v.kind())) {
            adjustment = "AMORTISED_COST".equals(i.classification()) ? BigDecimal.ZERO : v.required().subtract(i.carryingAmount()).setScale(2, RoundingMode.HALF_UP);
            text = "Fair value of investment " + i.reference() + " (Level " + v.fairValueLevel() + ")";
            if (adjustment.signum() != 0) {
                var asset = investments.assetAccount(i, on);
                var other = "FVOCI".equals(i.classification()) ? rules.account(Investments.EVENT, "FV_RESERVE", fund, null, on)
                        : rules.account(Investments.EVENT, adjustment.signum() > 0 ? "FV_GAIN" : "FV_LOSS", fund, null, on);
                lines.add(new PostingApi.Line(adjustment.signum() > 0 ? asset : other, fund, unit, adjustment.abs(), null, text, null, null));
                lines.add(new PostingApi.Line(adjustment.signum() > 0 ? other : asset, fund, unit, null, adjustment.abs(), text, null, null));
            }
            jdbc.sql("""
                    UPDATE cash.investment SET fair_value = :fv, fair_value_on = :d, fair_value_level = :l, fair_value_adjustment = fair_value_adjustment + :a
                    WHERE public_id = :i""").param("fv", v.fairValue()).param("d", on).param("l", v.fairValueLevel()).param("a", adjustment).param("i", i.id()).update();
        } else {
            var required = i.cost().add(i.amortisation()).multiply(v.rate()).setScale(2, RoundingMode.HALF_UP);
            adjustment = required.subtract(i.eclAllowance()).setScale(2, RoundingMode.HALF_UP);
            text = "Expected credit losses on investment " + i.reference() + " (stage " + v.stage() + ", PFRS 9)";
            if (adjustment.signum() != 0) {
                var allowance = "FVOCI".equals(i.classification()) ? rules.account(Investments.EVENT, "FV_RESERVE", fund, null, on)
                        : rules.account(Investments.EVENT, "ECL_ALLOWANCE", fund, i.kind(), on);
                var pl = rules.account(Investments.EVENT, adjustment.signum() > 0 ? "ECL_LOSS" : "ECL_REVERSAL", fund, null, on);
                lines.add(new PostingApi.Line(adjustment.signum() > 0 ? pl : allowance, fund, unit, adjustment.abs(), null, text, null, null));
                lines.add(new PostingApi.Line(adjustment.signum() > 0 ? allowance : pl, fund, unit, null, adjustment.abs(), text, null, null));
            }
            jdbc.sql("UPDATE cash.investment SET ecl_allowance = :r, ecl_stage = :s WHERE public_id = :i").param("r", required).param("s", v.stage())
                    .param("i", i.id()).update();
        }
        var now = clock.now();
        PostingApi.Posted journal = null;
        if (!lines.isEmpty()) {
            journal = posting.post(new PostingApi.PostingRequest("cashmanagement", "INVESTMENT_VALUATION", i.reference() + "/" + on, v.kind(), "inv-val:" + id, on,
                    clock.today(), false, text, lines).approvedBy((Long) row[0], (Instant) row[1], currentUser.requireId(), now));
        }
        jdbc.sql("""
                UPDATE cash.investment_valuation SET status = 'APPROVED', adjustment = :a, approved_by = :by, approved_at = :at, journal_id = :j, journal_no = :n
                WHERE public_id = :id""").param("a", adjustment).param("by", currentUser.requireId()).param("at", Timestamp.from(now))
                .param("j", journal == null ? null : journal.journalId()).param("n", new SqlParameterValue(Types.NVARCHAR, journal == null ? null : journal.journalNo()))
                .param("id", id).update();
        audit.record(AuditEntry.of("cashmanagement", "investment", "INVESTMENT_" + v.kind() + "_APPROVED").object("Investment", i.reference())
                .severity(AuditEntry.Severity.HIGH).build());
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided("Valuation of investment " + i.reference() + " as of " + on, true, null, (Long) row[0],
                currentUser.requireId(), "/pfrs"));
        return get(id);
    }

    @Transactional
    public ValuationView reject(UUID id) {
        access.require(APPROVE);
        var v = get(id);
        if (!"PENDING".equals(v.status())) {
            throw new Errors.Conflict("ALREADY_DECIDED", "The valuation is already decided");
        }
        if (v.mine()) {
            throw new Errors.SodViolation("SOD-PFRS", "Another person decides the valuation");
        }
        jdbc.sql("UPDATE cash.investment_valuation SET status = 'REJECTED', approved_by = :by, approved_at = :at WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).param("id", id).update();
        jdbc.sql("SELECT prepared_by FROM cash.investment_valuation WHERE public_id = :id").param("id", id).query(Long.class).optional()
                .ifPresent(by -> notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided("Valuation as of " + v.valuedOn(), false, null, by, currentUser.requireId(), "/pfrs")));
        return get(id);
    }

    private ValuationView get(UUID id) {
        var me = currentUser.requireId();
        return jdbc.sql("""
                SELECT v.public_id, i.public_id, i.reference, i.issuer, i.classification, v.kind, v.valued_on, v.fair_value, v.fair_value_level, v.stage, v.rate,
                       v.exposure, v.required, v.adjustment, v.basis, v.status, v.journal_no, v.prepared_by, v.prepared_at, v.approved_at
                FROM cash.investment_valuation v JOIN cash.investment i ON i.id = v.investment_id WHERE v.public_id = :id""").param("id", id)
                .query((rs, n) -> new ValuationView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getObject(7, LocalDate.class), rs.getBigDecimal(8), (Integer) rs.getObject(9, Integer.class),
                        (Integer) rs.getObject(10, Integer.class), rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getBigDecimal(13), rs.getBigDecimal(14),
                        rs.getString(15), rs.getString(16), rs.getString(17), rs.getLong(18) == me, rs.getTimestamp(19).toInstant(),
                        rs.getTimestamp(20) == null ? null : rs.getTimestamp(20).toInstant())).optional()
                .orElseThrow(() -> new Errors.NotFound("Valuation " + id));
    }
}

/** Checks the expected credit loss rates of investments when proposed and at approval. */
@Component
class InvestmentEclRatesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    InvestmentEclRatesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return InvestmentValuations.RATES_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            InvestmentValuations.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

@RestController
@RequestMapping("/api/v1/cash/investment-valuations")
class InvestmentValuationsController {

    private final InvestmentValuations valuations;

    InvestmentValuationsController(InvestmentValuations valuations) {
        this.valuations = valuations;
    }

    @GetMapping
    public List<InvestmentValuations.ValuationView> list() {
        return valuations.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InvestmentValuations.ValuationView propose(@RequestBody InvestmentValuations.ValuationInput in) {
        return valuations.propose(in);
    }

    @PostMapping("/{id}/approve")
    public InvestmentValuations.ValuationView approve(@PathVariable UUID id) {
        return valuations.approve(id);
    }

    @PostMapping("/{id}/reject")
    public InvestmentValuations.ValuationView reject(@PathVariable UUID id) {
        return valuations.reject(id);
    }
}

/** Fair value of investments by level of the hierarchy (PFRS 13 ¶93(a), (b); PFRS 7 ¶25). */
@Component
class InvestmentFairValueHierarchy implements NoteSchedule {

    private final JdbcClient jdbc;

    InvestmentFairValueHierarchy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PFRS13_FAIR_VALUE_HIERARCHY";
    }

    @Override
    public String title() {
        return "Fair value hierarchy of investments (PFRS 13, PFRS 7)";
    }

    @Override
    public String permission() {
        return InvestmentValuations.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Investment", "Measured at", "Carrying amount", "Level 1", "Level 2", "Level 3", "Fair value as of");
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        return jdbc.sql("""
                SELECT reference, issuer, classification, cost + amortisation + CASE WHEN classification = 'AMORTISED_COST' THEN 0 ELSE fair_value_adjustment END,
                       fair_value, fair_value_level, fair_value_on
                FROM cash.investment WHERE status = 'ACTIVE' AND placed_on <= :d ORDER BY classification, matures_on""").param("d", asOf).query((rs, n) -> {
                    var level = (Integer) rs.getObject(6, Integer.class);
                    var fv = rs.getBigDecimal(5) == null ? "" : DocumentFormat.amount(rs.getBigDecimal(5));
                    return List.of(rs.getString(1) + " · " + rs.getString(2), measured(rs.getString(3)), DocumentFormat.amount(rs.getBigDecimal(4)),
                            level != null && level == 1 ? fv : "", level != null && level == 2 ? fv : "", level != null && level == 3 ? fv : "",
                            rs.getObject(7, LocalDate.class) == null ? "Not yet valued" : rs.getObject(7, LocalDate.class).toString());
                }).list();
    }

    static String measured(String classification) {
        return switch (classification) {
            case "FVOCI" -> "Fair value through other comprehensive income";
            case "FVTPL" -> "Fair value through profit or loss";
            default -> "Amortised cost";
        };
    }
}

/** Credit quality of investments by stage of expected credit losses (PFRS 7 ¶35H, ¶35M). */
@Component
class InvestmentCreditRisk implements NoteSchedule {

    private final JdbcClient jdbc;

    InvestmentCreditRisk(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PFRS7_INVESTMENT_CREDIT_RISK";
    }

    @Override
    public String title() {
        return "Credit risk: investments by stage and the loss allowance (PFRS 7, PFRS 9)";
    }

    @Override
    public String permission() {
        return InvestmentValuations.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Stage", "Investments", "Gross carrying amount", "Loss allowance");
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        return jdbc.sql("""
                SELECT ecl_stage, COUNT(*), SUM(cost + amortisation), SUM(ecl_allowance) FROM cash.investment
                WHERE status = 'ACTIVE' AND classification <> 'FVTPL' AND placed_on <= :d GROUP BY ecl_stage ORDER BY ecl_stage""").param("d", asOf)
                .query((rs, n) -> List.of(switch (rs.getInt(1)) {
                    case 1 -> "Stage 1: 12-month expected credit losses";
                    case 2 -> "Stage 2: lifetime, credit risk increased significantly";
                    default -> "Stage 3: lifetime, credit-impaired";
                }, String.valueOf(rs.getInt(2)), DocumentFormat.amount(rs.getBigDecimal(3)), DocumentFormat.amount(rs.getBigDecimal(4)))).list();
    }
}

/** What active investments will pay at maturity: the face value and the nominal interest not yet collected (PFRS 7 ¶B11E). */
@Component
class InvestmentMaturities implements MaturityProfile {

    private final JdbcClient jdbc;

    InvestmentMaturities(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Flow> flows(LocalDate asOf) {
        return jdbc.sql("SELECT face_value, annual_rate, placed_on, matures_on FROM cash.investment WHERE status = 'ACTIVE' AND placed_on <= :d").param("d", asOf)
                .query((rs, n) -> {
                    var face = rs.getBigDecimal(1);
                    var days = ChronoUnit.DAYS.between(rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class));
                    var interest = face.multiply(rs.getBigDecimal(2)).multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(36500), 2, RoundingMode.HALF_UP);
                    return new Flow(true, "Investments (principal and interest)", rs.getObject(4, LocalDate.class), face.add(interest).setScale(2, RoundingMode.HALF_UP));
                }).list();
    }
}
