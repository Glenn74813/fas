package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Penalties and fees on agents by the approved {@code ar.penalty-rules} (TOR 25.1.11). An assessment applies every
 * OVERDUE rule once to each sales receivable still open after its grace days; a fee under a MANUAL rule is charged on
 * request, after approval ({@value #WORKFLOW}). Either way the charge becomes an open receivable of the agent (so
 * remittances pay it like any other), posted Dr {@code SALES/RECEIVABLE} / Cr {@code AR_PENALTY/INCOME} or
 * {@code AR_FEE/INCOME}, with the rule code as subtype.
 */
@Service
class PenaltyService {

    static final String ASSESS = "ar:penalty:assess";
    static final String REQUEST_FEE = "ar:fee:request";
    static final String WORKFLOW = "AR_FEE";

    private final ReceivableRepository receivables;
    private final AgentRepository agents;
    private final FeeChargeRepository fees;
    private final ArSettings settings;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    PenaltyService(ReceivableRepository receivables, AgentRepository agents, FeeChargeRepository fees, ArSettings settings, PostingApi posting,
            AccountDetermination rules, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit) {
        this.receivables = receivables;
        this.agents = agents;
        this.fees = fees;
        this.settings = settings;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record RuleView(String code, String name, String kind, Integer graceDays, String method, BigDecimal amount, BigDecimal rate, String fund,
            String category) {
    }

    record PenaltyRow(String agencyCode, String agencyName, LocalDate salesDate, String gameCode, String fundCode, String category,
            BigDecimal open, String ruleCode, BigDecimal charge) {
    }

    record Assessment(LocalDate asOf, List<PenaltyRow> rows, BigDecimal total, UUID journalId) {
    }

    @Transactional(readOnly = true)
    public List<RuleView> rules() {
        access.requireAny(AgentService.READ);
        return settings.penaltyRules(clock.today()).map(v -> v.items().stream().map(r -> new RuleView(r.code(), r.name(), r.kind(), r.graceDays(),
                r.method(), r.amount(), r.rate(), r.fund(), r.category())).toList()).orElse(List.of());
    }

    /** What an assessment on {@code asOf} would charge, without posting. */
    @Transactional(readOnly = true)
    public Assessment preview(LocalDate asOf) {
        var visible = access.requireAny(ASSESS);
        var d = date(asOf);
        var found = due(d, visible);
        return new Assessment(d, found.stream().map(Due::row).toList(), total(found), null);
    }

    /** Charges every penalty due on {@code asOf} and posts them in one journal. Charges already made are not repeated. */
    @Transactional
    public Assessment assess(LocalDate asOf) {
        var visible = access.requireAny(ASSESS);
        return assess(date(asOf), visible);
    }

    /**
     * The daily assessment ({@link ArJobs}): every agent, as of {@code asOf}. No approval is asked for: the charges follow
     * from the approved {@code ar.penalty-rules} (itself made and approved under maker-checker) by arithmetic alone, as a
     * by-hand assessment always has; what needs judgement, a MANUAL fee, keeps its {@value #WORKFLOW} approval.
     */
    @Transactional
    public Assessment assessScheduled(LocalDate asOf) {
        return assess(asOf, ph.gov.pcso.fas.shared.security.DataScope.all());
    }

    private Assessment assess(LocalDate d, ph.gov.pcso.fas.shared.security.DataScope visible) {
        var found = due(d, visible);
        if (found.isEmpty()) {
            return new Assessment(d, List.of(), BigDecimal.ZERO, null);
        }
        var now = clock.now();
        var lines = new ArrayList<PostingApi.Line>();
        var income = new TreeMap<String, BigDecimal>(); // unit|fund|rule
        var units = new HashMap<Long, UUID>();
        for (var f : found) {
            var agent = f.agent();
            var unit = units.computeIfAbsent(agent.getBranchUnitId(), id -> org.unit(id).orElseThrow().publicId());
            receivables.save(new Receivable(agent.getId(), "PENALTY", f.rule().code() + ":" + f.item().getId(), d, f.item().getGameCode(),
                    f.rule().fund(), f.rule().category(), f.charge(), now));
            lines.add(new PostingApi.Line(rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, f.rule().fund(),
                    f.rule().category(), d), f.rule().fund(), unit, f.charge(), null, f.rule().name() + " on sales of " + f.item().getBusinessDate(),
                    ReceivablesApi.SUBLEDGER, agent.getAgencyCode()));
            income.merge(agent.getBranchUnitId() + "|" + f.rule().fund() + "|" + f.rule().code(), f.charge(), BigDecimal::add);
        }
        income.forEach((k, amount) -> {
            var p = k.split("\\|");
            lines.add(new PostingApi.Line(rules.account("AR_PENALTY", "INCOME", p[1], p[2], d), p[1], units.get(Long.valueOf(p[0])), null, amount,
                    "Penalties " + p[2] + " assessed " + d, null, null));
        });
        var run = UUID.randomUUID(); // an assessment run: several may be made on one day, each with its own journal
        var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, "PENALTY_ASSESSMENT", d + ":" + run, "ASSESSED",
                "penalties:" + d + ":" + run, d, d, false, "Penalties assessed as of " + d, lines));
        audit.record(AuditEntry.of(AgentService.MODULE, "penalties", "PENALTIES_ASSESSED").object("PenaltyAssessment", d)
                .severity(AuditEntry.Severity.MEDIUM).after(Map.of("charges", found.size(), "total", total(found).toPlainString())).build());
        return new Assessment(d, found.stream().map(Due::row).toList(), total(found), posted.journalId());
    }

    private record Due(Agent agent, Receivable item, PenaltyRules.Rule rule, BigDecimal charge) {
        PenaltyRow row() {
            return new PenaltyRow(agent.getAgencyCode(), agent.getAgencyName(), item.getBusinessDate(), item.getGameCode(), item.getFundCode(),
                    item.getCategory(), item.getOpenAmount(), rule.code(), charge);
        }
    }

    /** Penalties due within {@code scope}: the agent's branch with both the sale's fund and the penalty's fund (Inc 165). */
    private List<Due> due(LocalDate d, ph.gov.pcso.fas.shared.security.DataScope scope) {
        var overdue = settings.penaltyRules(d).map(v -> v.items().stream().filter(r -> "OVERDUE".equals(r.kind())).toList())
                .orElseThrow(() -> new Errors.RuleViolation("NO_PENALTY_RULES", "PCSO has not approved penalty rules (" + ArSettings.PENALTY_RULES + ")"));
        var agentCache = new HashMap<Long, Agent>();
        var out = new ArrayList<Due>();
        for (var item : receivables.openAsOf(d)) {
            if (!"SALES".equals(item.getSourceType())) {
                continue; // penalties are not charged on penalties or fees
            }
            for (var r : overdue) {
                if (!PenaltyRules.overdue(r, item.getBusinessDate(), d) || receivables.existsBySourceTypeAndSourceRef("PENALTY", r.code() + ":" + item.getId())) {
                    continue;
                }
                var charge = PenaltyRules.charge(r, item.getOpenAmount());
                var agent = agentCache.computeIfAbsent(item.getAgentId(), id -> agents.findById(id).orElseThrow());
                if (charge.signum() > 0 && scope.allows(agent.getBranchUnitId(), item.getFundCode()) && scope.allows(agent.getBranchUnitId(), r.fund())) {
                    out.add(new Due(agent, item, r, charge));
                }
            }
        }
        return out;
    }

    // --- fees by request ---

    record FeeView(UUID id, String agencyCode, String agencyName, String ruleCode, String fundCode, String category, BigDecimal amount,
            LocalDate chargeDate, String reason, String status, UUID journalId, Instant requestedAt) {
    }

    @Transactional(readOnly = true)
    public List<FeeView> fees() {
        var visible = access.requireAny(AgentService.READ);
        var branches = new HashMap<Long, Long>();
        return fees.findAllByOrderByRequestedAtDesc().stream().filter(f -> visible.everything() || visible.allows(branches.computeIfAbsent(f.getAgentId(),
                id -> agents.findById(id).orElseThrow().getBranchUnitId()), f.getFundCode())).map(this::view).toList();
    }

    @Transactional
    public FeeView requestFee(UUID agentId, String ruleCode, BigDecimal amount, String reason) {
        access.requireAny(REQUEST_FEE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the fee is charged");
        }
        var agent = agents.findByPublicId(agentId).orElseThrow(() -> new Errors.NotFound("Agent"));
        ArScopes.requireUnit(access, REQUEST_FEE, agent.getBranchUnitId(), "Agent");
        var today = clock.today();
        var set = settings.penaltyRules(today).orElseThrow(() -> new Errors.RuleViolation("NO_PENALTY_RULES",
                "PCSO has not approved penalty and fee rules (" + ArSettings.PENALTY_RULES + ")"));
        var rule = set.items().stream().filter(r -> r.code().equals(ruleCode) && "MANUAL".equals(r.kind())).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_FEE", "No approved MANUAL fee rule " + ruleCode));
        access.require(REQUEST_FEE, AccessGuard.Scope.of(agent.getBranchUnitId(), rule.fund()));
        BigDecimal charge;
        if ("FIXED".equals(rule.method())) {
            charge = PenaltyRules.charge(rule, BigDecimal.ZERO);
        } else {
            if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "This fee has no fixed amount; enter a positive amount in centavos");
            }
            charge = amount;
        }
        var f = fees.save(new FeeCharge(agent.getId(), rule.code(), rule.fund(), rule.category(), charge, today, reason.trim(), set.versionId(),
                currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(AgentService.MODULE, "fees", "FEE_REQUESTED").object("FeeCharge", f.getPublicId()).transactionRef(agent.getAgencyCode())
                .reason(reason).after(Map.of("rule", rule.code(), "amount", charge.toPlainString())).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, f.getPublicId().toString(), rule.name() + " " + charge.setScale(2, RoundingMode.HALF_UP)
                + " to agency " + agent.getAgencyCode(), charge, "PHP", rule.fund(), agent.getBranchUnitId(), Set.of()));
        return view(f);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var f = fees.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var agent = agents.findById(f.getAgentId()).orElseThrow();
                var d = clock.today();
                var unit = org.unit(agent.getBranchUnitId()).orElseThrow().publicId();
                receivables.save(new Receivable(agent.getId(), "FEE", f.getPublicId().toString(), d, "NONE", f.getFundCode(), f.getCategory(),
                        f.getAmount(), clock.now()));
                var text = "Fee " + f.getRuleCode() + ", agency " + agent.getAgencyCode() + ": " + f.getReason();
                var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, "AR_FEE", f.getPublicId().toString(), "APPROVED",
                        "ar-fee:" + f.getPublicId(), d, d, false, text, List.of(
                                new PostingApi.Line(rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, f.getFundCode(),
                                        f.getCategory(), d), f.getFundCode(), unit, f.getAmount(), null, text, ReceivablesApi.SUBLEDGER, agent.getAgencyCode()),
                                new PostingApi.Line(rules.account("AR_FEE", "INCOME", f.getFundCode(), f.getRuleCode(), d), f.getFundCode(), unit, null,
                                        f.getAmount(), text, null, null)))
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now()));
                f.decide("POSTED", e.actorUserId(), clock.now(), posted.journalId());
            }
            case REJECTED, RETURNED -> f.decide("REJECTED", e.actorUserId(), clock.now(), null);
            case CANCELLED -> f.decide("WITHDRAWN", null, clock.now(), null);
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "fees", "FEE_" + f.getStatus()).object("FeeCharge", f.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    private FeeView view(FeeCharge f) {
        var a = agents.findById(f.getAgentId()).orElseThrow();
        return new FeeView(f.getPublicId(), a.getAgencyCode(), a.getAgencyName(), f.getRuleCode(), f.getFundCode(), f.getCategory(), f.getAmount(),
                f.getChargeDate(), f.getReason(), f.getStatus(), f.getJournalId(), f.getRequestedAt());
    }

    private LocalDate date(LocalDate asOf) {
        var d = asOf == null ? clock.today() : asOf;
        if (d.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Penalties cannot be assessed for a future date");
        }
        return d;
    }

    private static BigDecimal total(List<Due> found) {
        return found.stream().map(Due::charge).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
