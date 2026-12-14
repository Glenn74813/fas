package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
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
 * Write-off of an agent's small residual balance, e.g. a rounding difference between amount due and amount received
 * (TOR 25.1.20). Only up to the approved {@code ar.writeoff-threshold}, only after a supervisor approves
 * ({@value #WORKFLOW}), and audited (TOR 25.1.21). Posts Dr {@code AR_WRITE_OFF/EXPENSE} / Cr the receivable, per fund
 * and category.
 */
@Service
class WriteOffService {

    static final String REQUEST = "ar:writeoff:request";
    static final String WORKFLOW = "AR_WRITE_OFF";
    static final String EVENT = "AR_WRITE_OFF";

    private final WriteOffRepository writeOffs;
    private final ReceivableRepository receivables;
    private final AgentRepository agents;
    private final ArSettings settings;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    WriteOffService(WriteOffRepository writeOffs, ReceivableRepository receivables, AgentRepository agents, ArSettings settings,
            PostingApi posting, AccountDetermination rules, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.writeOffs = writeOffs;
        this.receivables = receivables;
        this.agents = agents;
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

    record WriteOffView(UUID id, String agencyCode, String agencyName, BigDecimal amount, BigDecimal threshold, String reason, String status,
            UUID journalId, Instant requestedAt) {
    }

    @Transactional(readOnly = true)
    public List<WriteOffView> list() {
        // the write-off takes the agent's balance in every fund: seen by holders of all funds at the agent's branch (Inc 165)
        var visible = access.requireAny(AgentService.READ);
        var branches = new java.util.HashMap<Long, Long>();
        return writeOffs.findAllByOrderByRequestedAtDesc().stream().filter(w -> visible.everything() || visible.allows(branches.computeIfAbsent(w.getAgentId(),
                id -> agents.findById(id).orElseThrow().getBranchUnitId()), null)).map(this::view).toList();
    }

    @Transactional
    public WriteOffView request(UUID agentId, String reason) {
        access.requireAny(REQUEST);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the balance should be written off");
        }
        var agent = agents.findByPublicId(agentId).orElseThrow(() -> new Errors.NotFound("Agent"));
        ArScopes.requireUnit(access, REQUEST, agent.getBranchUnitId(), "Agent");
        access.require(REQUEST, AccessGuard.Scope.orgUnit(agent.getBranchUnitId())); // every fund of the branch
        var threshold = settings.writeOffThreshold(clock.today()).orElseThrow(() -> new Errors.RuleViolation("NO_WRITE_OFF_THRESHOLD",
                "PCSO has not approved a write-off threshold (" + ArSettings.WRITE_OFF_THRESHOLD + ")"));
        var open = total(receivables.open(agent.getId()));
        if (open.signum() <= 0) {
            throw new Errors.RuleViolation("NOTHING_TO_WRITE_OFF", "Agency " + agent.getAgencyCode() + " has no open balance");
        }
        if (open.compareTo(threshold) > 0) {
            throw new Errors.RuleViolation("ABOVE_WRITE_OFF_THRESHOLD", "The open balance " + money(open)
                    + " is above the write-off threshold " + money(threshold) + "; it must be collected");
        }
        if (writeOffs.existsByAgentIdAndStatus(agent.getId(), "PENDING")) {
            throw new Errors.Conflict("WRITE_OFF_PENDING", "A write-off for this agency is already awaiting approval");
        }
        var w = writeOffs.save(new WriteOff(agent.getId(), open, threshold, reason.trim(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoffs", "WRITE_OFF_REQUESTED").object("WriteOff", w.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).transactionRef(agent.getAgencyCode())
                .after(Map.of("amount", open.toPlainString(), "threshold", threshold.toPlainString())).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, w.getPublicId().toString(), "Write off " + money(open) + " of agency "
                + agent.getAgencyCode(), open, "PHP", null, agent.getBranchUnitId(), Set.of()));
        return view(w);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var w = writeOffs.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var agent = agents.findById(w.getAgentId()).orElseThrow();
                var today = clock.today();
                var items = receivables.lockOpen(agent.getId(), java.time.LocalDate.of(9999, 12, 31));
                if (total(items).compareTo(w.getAmount()) != 0) {
                    throw new Errors.RuleViolation("BALANCE_CHANGED", "The agency's open balance changed since the request; request it again");
                }
                var unit = org.unit(agent.getBranchUnitId()).orElseThrow().publicId();
                var byKey = new TreeMap<String, BigDecimal>();
                items.forEach(i -> byKey.merge(i.getFundCode() + "/" + i.getCategory(), i.getOpenAmount(), BigDecimal::add));
                var text = "Write-off, agency " + agent.getAgencyCode() + ": " + w.getReason();
                var lines = new ArrayList<PostingApi.Line>();
                byKey.forEach((key, amount) -> {
                    var fund = key.substring(0, key.indexOf('/'));
                    var category = key.substring(key.indexOf('/') + 1);
                    lines.add(new PostingApi.Line(rules.account(EVENT, "EXPENSE", fund, category, today), fund, unit, amount, null, text, null, null));
                    lines.add(new PostingApi.Line(rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, fund, category, today),
                            fund, unit, null, amount, text, ReceivablesApi.SUBLEDGER, agent.getAgencyCode()));
                });
                var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, "AR_WRITE_OFF", w.getPublicId().toString(), "APPROVED",
                        "ar-write-off:" + w.getPublicId(), today, today, false, text, lines)
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now()));
                items.forEach(Receivable::writtenOff);
                w.decide("POSTED", e.actorUserId(), clock.now(), posted.journalId());
            }
            case REJECTED, RETURNED -> w.decide("REJECTED", e.actorUserId(), clock.now(), null);
            case CANCELLED -> w.decide("WITHDRAWN", null, clock.now(), null);
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoffs", "WRITE_OFF_" + w.getStatus()).object("WriteOff", w.getPublicId())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).build());
    }

    private static BigDecimal total(List<Receivable> items) {
        return items.stream().map(Receivable::getOpenAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private WriteOffView view(WriteOff w) {
        var a = agents.findById(w.getAgentId()).orElseThrow();
        return new WriteOffView(w.getPublicId(), a.getAgencyCode(), a.getAgencyName(), w.getAmount(), w.getThreshold(), w.getReason(),
                w.getStatus(), w.getJournalId(), w.getRequestedAt());
    }

    /** An amount as shown to people: two decimals, never the stored four. */
    private static String money(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
