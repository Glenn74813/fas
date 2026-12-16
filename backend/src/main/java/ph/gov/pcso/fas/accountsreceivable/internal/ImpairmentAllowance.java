package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The allowance for impairment of agents' receivables (PFRS 9 expected credit losses; GAM Vol. I ch. 7): open
 * receivables of a fund are aged by days since the sales date and the rate PCSO approves for each age (setting
 * {@value #RATES_KEY}, a provision matrix) gives the allowance required. The difference from the allowance already in
 * the ledger is posted once another person approves it ({@value #WORKFLOW}): Dr {@code AR_ALLOWANCE/IMPAIRMENT_LOSS} /
 * Cr {@code AR_ALLOWANCE/ALLOWANCE}, or the reverse when less is required.
 */
@Service
class ImpairmentAllowanceService {

    static final String RATES_KEY = "ar.impairment-rates";
    static final String WORKFLOW = "AR_ALLOWANCE";
    static final String PREPARE = "ar:allowance:prepare";
    static final String EVENT = "AR_ALLOWANCE";

    record Rate(Integer overDays, BigDecimal rate) {
    }

    record Bucket(int overDays, BigDecimal rate, BigDecimal receivables, BigDecimal allowance) {
    }

    record Preview(LocalDate asOf, String fundCode, List<Bucket> buckets, BigDecimal receivables, BigDecimal required, BigDecimal current, BigDecimal adjustment) {
    }

    record RunInput(LocalDate asOf, String fundCode, UUID orgUnitId, String reason) {
    }

    record RunView(UUID id, LocalDate asOf, String fundCode, BigDecimal receivables, BigDecimal required, BigDecimal current, BigDecimal adjustment,
            String status, String reason, UUID journalId, Instant preparedAt) {
    }

    private final ReceivableRepository receivables;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final LedgerApi ledger;
    private final AccountDetermination rules;
    private final PostingApi posting;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ImpairmentAllowanceService(ReceivableRepository receivables, ConfigLookup config, ObjectMapper json, LedgerApi ledger, AccountDetermination rules,
            PostingApi posting, OrgDirectory org, WorkflowApi workflow, JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit) {
        this.receivables = receivables;
        this.config = config;
        this.json = json;
        this.ledger = ledger;
        this.rules = rules;
        this.posting = posting;
        this.org = org;
        this.workflow = workflow;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    static List<Rate> parse(String value, ObjectMapper json) {
        List<Rate> rates;
        try {
            rates = json.readValue(value, new TypeReference<List<Rate>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of {\"overDays\": 0, \"rate\": 0.01}, e.g. [{\"overDays\": 0, \"rate\": 0.01}, {\"overDays\": 365, \"rate\": 1}]");
        }
        if (rates.isEmpty() || rates.stream().anyMatch(r -> r.overDays() == null || r.overDays() < 0 || r.rate() == null || r.rate().signum() < 0
                || r.rate().compareTo(BigDecimal.ONE) > 0)) {
            throw new IllegalArgumentException("Each rate needs the days past the sales date it applies from (0 or more) and a rate from 0 to 1");
        }
        if (rates.stream().map(Rate::overDays).distinct().count() != rates.size()) {
            throw new IllegalArgumentException("Each number of days is listed once");
        }
        return rates.stream().sorted(Comparator.comparing(Rate::overDays)).toList();
    }

    @Transactional(readOnly = true)
    public Preview preview(LocalDate asOf, String fundCode) {
        // entity-wide: the matrix covers every office's receivables of the fund and the fund's ledger balance (Inc 165)
        access.require(AgentService.READ);
        return compute(asOf == null ? clock.today() : asOf, fund(fundCode));
    }

    /** The provision matrix of a fund without an access check, for the credit risk note (PFRS 7 ¶35M); empty when it cannot be computed. */
    java.util.Optional<Preview> matrix(LocalDate asOf, String fund) {
        try {
            return java.util.Optional.of(compute(asOf, fund));
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    private Preview compute(LocalDate asOf, String fund) {
        var v = config.effective(RATES_KEY, asOf).orElseThrow(() -> new Errors.RuleViolation("RATES_NOT_SET",
                "No approved " + RATES_KEY + " is in force on " + asOf + "; ask Accounting to set the expected loss rates"));
        var rates = parse(v.value(), json);
        var byBucket = new TreeMap<Integer, BigDecimal>();
        rates.forEach(r -> byBucket.put(r.overDays(), BigDecimal.ZERO));
        for (var r : receivables.openAsOf(asOf)) {
            if (!r.getFundCode().equals(fund)) {
                continue;
            }
            var days = ChronoUnit.DAYS.between(r.getBusinessDate(), asOf);
            var key = byBucket.floorKey((int) Math.max(0, days));
            if (key != null) {
                byBucket.merge(key, r.getOpenAmount(), BigDecimal::add);
            }
        }
        var buckets = new ArrayList<Bucket>();
        var required = BigDecimal.ZERO;
        var total = BigDecimal.ZERO;
        for (var r : rates) {
            var amount = byBucket.get(r.overDays());
            var allowance = amount.multiply(r.rate()).setScale(2, RoundingMode.HALF_UP);
            buckets.add(new Bucket(r.overDays(), r.rate(), amount.setScale(2), allowance));
            required = required.add(allowance);
            total = total.add(amount);
        }
        var account = rules.account(EVENT, "ALLOWANCE", fund, null, asOf);
        var current = ledger.bookBalanceAsOf(account, fund, asOf).negate().setScale(2, RoundingMode.HALF_UP); // a credit balance
        return new Preview(asOf, fund, buckets, total.setScale(2), required, current, required.subtract(current));
    }

    @Transactional
    public RunView propose(RunInput in) {
        access.require(PREPARE); // entity-wide per fund, as the preview (Inc 165)
        var asOf = in.asOf() == null ? clock.today() : in.asOf();
        if (asOf.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "The allowance is computed as of today or an earlier date");
        }
        var fund = fund(in.fundCode());
        var unit = in.orgUnitId() == null ? null : org.unitOn(in.orgUnitId(), asOf).orElse(null);
        if (unit == null) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the office the entry is recorded for");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the basis of the assessment");
        }
        var p = compute(asOf, fund);
        if (p.adjustment().signum() == 0) {
            throw new Errors.RuleViolation("NO_ADJUSTMENT", "The allowance in the ledger already equals what is required");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM ar.impairment_allowance WHERE fund_code = :f AND status = 'PENDING'").param("f", fund).query(Integer.class).single() > 0) {
            throw new Errors.Conflict("ALLOWANCE_PENDING", "An allowance for the " + fund + " fund is already awaiting approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ar.impairment_allowance (public_id, as_of, fund_code, org_unit_id, receivables, required, current_allowance, adjustment, reason,
                                                     status, prepared_by, prepared_at)
                VALUES (:id, :d, :f, :u, :r, :q, :c, :a, :why, 'PENDING', :by, SYSUTCDATETIME())""").param("id", id).param("d", asOf).param("f", fund)
                .param("u", unit.id()).param("r", p.receivables()).param("q", p.required()).param("c", p.current()).param("a", p.adjustment())
                .param("why", in.reason().trim()).param("by", currentUser.requireId()).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Allowance for impairment · " + fund + " · " + p.adjustment().toPlainString(),
                p.adjustment().abs(), "PHP", fund, unit.id(), Set.of()));
        audit.record(AuditEntry.of(AgentService.MODULE, "allowance", "ALLOWANCE_PROPOSED").object("ImpairmentAllowance", id)
                .after(Map.of("required", p.required().toPlainString(), "adjustment", p.adjustment().toPlainString())).reason(in.reason()).build());
        return get(id);
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("SELECT as_of, fund_code, org_unit_id, adjustment, status, prepared_by, prepared_at FROM ar.impairment_allowance WHERE public_id = :id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4), rs.getString(5),
                        rs.getLong(6), rs.getObject(7, java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC)}).single();
        var now = clock.now();
        if (!"PENDING".equals(row[4])) {
            return;
        }
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            jdbc.sql("UPDATE ar.impairment_allowance SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r WHERE public_id = :id")
                    .param("s", e.outcome() == WorkflowEvents.Outcome.REJECTED ? "REJECTED" : "CANCELLED").param("by", e.actorUserId()).param("r", e.reason())
                    .param("at", java.time.LocalDateTime.ofInstant(now, java.time.ZoneOffset.UTC))
                    .param("id", id).update();
            return;
        }
        var asOf = (LocalDate) row[0];
        var fund = (String) row[1];
        var unit = org.unit((long) row[2]).orElseThrow().publicId();
        var adjustment = (BigDecimal) row[3];
        var amount = adjustment.abs();
        var text = "Allowance for impairment of receivables as of " + asOf + (adjustment.signum() > 0 ? " (increase)" : " (decrease)");
        var allowance = rules.account(EVENT, "ALLOWANCE", fund, null, asOf);
        var loss = rules.account(EVENT, adjustment.signum() > 0 ? "IMPAIRMENT_LOSS" : "IMPAIRMENT_REVERSAL", fund, null, asOf);
        var journal = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, "IMPAIRMENT_ALLOWANCE", fund + " " + asOf + " " + id, "APPROVED", "ar-allowance:" + id,
                asOf, clock.today(), false, text, List.of(
                        new PostingApi.Line(adjustment.signum() > 0 ? loss : allowance, fund, unit, amount, null, text, null, null),
                        new PostingApi.Line(adjustment.signum() > 0 ? allowance : loss, fund, unit, null, amount, text, null, null)))
                .approvedBy((Long) row[5], (java.time.Instant) row[6], e.actorUserId(), now)).journalId();
        jdbc.sql("UPDATE ar.impairment_allowance SET status = 'APPROVED', journal_id = :j, decided_by = :by, decided_at = :at, decision_reason = :r WHERE public_id = :id")
                .param("j", journal).param("by", e.actorUserId()).param("at", java.time.LocalDateTime.ofInstant(now, java.time.ZoneOffset.UTC)).param("r", e.reason()).param("id", id).update();
        audit.record(AuditEntry.of(AgentService.MODULE, "allowance", "ALLOWANCE_APPROVED").object("ImpairmentAllowance", id).severity(AuditEntry.Severity.HIGH)
                .reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<RunView> list() {
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(AgentService.READ), "org_unit_id", "fund_code", "sc");
        return jdbc.sql("SELECT public_id FROM ar.impairment_allowance WHERE " + f.sql() + " ORDER BY as_of DESC, id DESC").params(f.params())
                .query(UUID.class).list().stream().map(this::get).toList();
    }

    private RunView get(UUID id) {
        return jdbc.sql("""
                SELECT public_id, as_of, fund_code, receivables, required, current_allowance, adjustment, status, reason, journal_id, prepared_at
                FROM ar.impairment_allowance WHERE public_id = :id""").param("id", id).query((rs, n) -> new RunView(rs.getObject(1, UUID.class),
                rs.getObject(2, LocalDate.class), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7),
                rs.getString(8), rs.getString(9), rs.getObject(10, UUID.class), rs.getTimestamp(11).toInstant())).single();
    }

    private String fund(String fundCode) {
        var fund = fundCode == null ? "" : fundCode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        return fund;
    }
}

/** Checks the expected loss rates when proposed and at approval. */
@Component
class ImpairmentRatesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    ImpairmentRatesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return ImpairmentAllowanceService.RATES_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            ImpairmentAllowanceService.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

@RestController
@RequestMapping("/api/v1/ar/impairment-allowance")
class ImpairmentAllowanceController {

    private final ImpairmentAllowanceService allowance;

    ImpairmentAllowanceController(ImpairmentAllowanceService allowance) {
        this.allowance = allowance;
    }

    @GetMapping("/preview")
    public ImpairmentAllowanceService.Preview preview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam String fund) {
        return allowance.preview(asOf, fund);
    }

    @GetMapping
    public List<ImpairmentAllowanceService.RunView> list() {
        return allowance.list();
    }

    @PostMapping
    public ImpairmentAllowanceService.RunView propose(@RequestBody ImpairmentAllowanceService.RunInput in) {
        return allowance.propose(in);
    }
}
