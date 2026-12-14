package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.SubledgerParties;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Write-off requests under the approved write-off policy (Increment 160; COA Circular No. 2016-005): a request for one
 * debtor's receivables is drafted, its supporting documents filed, checked against the policy (everything missing listed),
 * and submitted; it is routed through {@value #WORKFLOW} with the levels of its amount band; when the band's authority is
 * outside PCSO (COA) the decision is recorded before it posts. Booked against the allowance for impairment or directly as
 * an expense, with the accounts from the posting rules ({@code AR_WRITE_OFF}: ALLOWANCE, EXPENSE; subtype = kind of
 * debtor, or the revenue category for an agent's expense). A recovery reinstates the account and records the collection
 * ({@value #RECOVERY_WORKFLOW}; roles RECOVERY_INCOME and COLLECTION; COA Circular No. 2022-001).
 */
@Service
class WriteOffRequestService {

    static final String WORKFLOW = "AR_WRITE_OFF_REQUEST";
    static final String RECOVERY_WORKFLOW = "AR_WRITE_OFF_RECOVERY";
    static final String EVENT = "AR_WRITE_OFF";
    static final String CERTIFY = "ar:writeoff:certify";

    private final WriteOffRequestRepository requests;
    private final WriteOffRecoveryRepository recoveries;
    private final ReceivableRepository receivables;
    private final AgentRepository agents;
    private final ArSettings settings;
    private final ArConfigValidator validator;
    private final ConfigLookup config;
    private final SupportingDocumentsApi documents;
    private final List<SubledgerParties> parties;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;

    WriteOffRequestService(WriteOffRequestRepository requests, WriteOffRecoveryRepository recoveries, ReceivableRepository receivables, AgentRepository agents,
            ArSettings settings, ArConfigValidator validator, ConfigLookup config, SupportingDocumentsApi documents, List<SubledgerParties> parties,
            PostingApi posting, AccountDetermination rules, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, JdbcClient jdbc, ObjectMapper mapper, PlatformTransactionManager txManager) {
        this.requests = requests;
        this.recoveries = recoveries;
        this.receivables = receivables;
        this.agents = agents;
        this.settings = settings;
        this.validator = validator;
        this.config = config;
        this.documents = documents;
        this.parties = parties;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.tx = new TransactionTemplate(txManager);
    }

    // --- the policy (form, validation, preview) ---

    record PolicyVersion(String value, LocalDate effectiveFrom, LocalDate effectiveTo, UUID versionId, String reason, Instant approvedAt) {
    }

    record PolicyView(String current, UUID versionId, LocalDate effectiveFrom, String placeholder, String placeholderNote, List<PolicyVersion> history,
            List<String> types, List<String> grounds, BigDecimal thresholdSetting) {
    }

    @Transactional(readOnly = true)
    public PolicyView policy() {
        access.requireAny(AgentService.READ);
        var today = clock.today();
        var current = config.effective(ArSettings.WRITE_OFF_POLICY, today);
        var history = config.approvedHistory(ArSettings.WRITE_OFF_POLICY, "").stream()
                .map(a -> new PolicyVersion(a.value(), a.effectiveFrom(), a.effectiveTo(), a.versionId(), a.reason(), a.approvedAt())).toList();
        var threshold = config.effective(ArSettings.WRITE_OFF_THRESHOLD, today).map(v -> new BigDecimal(v.value().trim())).orElse(null);
        return new PolicyView(current.map(ConfigLookup.Value::value).orElse(null), current.map(ConfigLookup.Value::versionId).orElse(null),
                current.map(ConfigLookup.Value::effectiveFrom).orElse(null), WriteOffPolicy.PLACEHOLDER, WriteOffPolicyPlaceholder.NOTE, history,
                WriteOffPolicy.TYPES, WriteOffPolicy.GROUNDS, threshold);
    }

    /** Checks a policy as written in the form, with the same rules as the approval (the chart included). */
    @Transactional(readOnly = true)
    public List<String> validate(String value) {
        access.requireAny(AgentService.READ);
        return validator.validate(ArSettings.WRITE_OFF_POLICY, value);
    }

    record Sample(String type, String ground, BigDecimal amount, LocalDate incurredOn, LocalDate lastMovementOn, String account, LocalDate asOf,
            List<String> documents) {
    }

    record EvaluationView(boolean qualifies, BigDecimal total, List<String> problems, List<String> missingDocuments, List<String> requiredDocuments,
            Integer bandNo, String authority, Boolean external, List<String> steps, String method) {

        static EvaluationView of(WriteOffPolicy.Evaluation e, String method) {
            var b = e.band();
            return new EvaluationView(e.qualifies(), e.total(), e.problems(), e.missingDocuments(), e.requiredDocuments(), e.bandNo() == 0 ? null : e.bandNo(),
                    b == null ? null : b.authority(), b == null ? null : b.external(), b == null ? List.of() : b.steps(), method);
        }
    }

    /** Whether a sample receivable qualifies under the policy as written in the form (or the approved one when none is given). */
    @Transactional(readOnly = true)
    public EvaluationView preview(String value, Sample s) {
        access.requireAny(AgentService.READ);
        WriteOffPolicy.Policy policy;
        if (value == null || value.isBlank()) {
            policy = settings.writeOffPolicy(clock.today()).map(ArSettings.VersionedPolicy::policy)
                    .orElseThrow(() -> new Errors.RuleViolation("NO_WRITE_OFF_POLICY", "No write-off policy is approved yet; preview the form's policy instead"));
        } else {
            var problems = new ArrayList<String>();
            policy = WriteOffPolicy.parse(value, mapper, problems);
            if (!problems.isEmpty()) {
                throw new Errors.RuleViolation("POLICY_INVALID", "Correct the policy first: " + String.join("; ", problems));
            }
        }
        var item = new WriteOffPolicy.Item("The sample receivable", s.amount(), s.incurredOn(), s.lastMovementOn(), s.account());
        var e = WriteOffPolicy.evaluate(policy, s.type(), s.ground(), List.of(item), s.asOf() == null ? clock.today() : s.asOf(),
                s.documents() == null ? List.of() : s.documents());
        return EvaluationView.of(e, policy.method());
    }

    // --- requests ---

    record LineInput(String reference, String description, String fundCode, String accountCode, LocalDate incurredOn, LocalDate lastMovementOn,
            BigDecimal amount) {
    }

    record RequestInput(String debtorType, UUID agentId, String partyRef, String partyName, UUID orgUnitId, String ground, String reason,
            List<LineInput> lines) {
    }

    record LineView(int lineNo, String reference, String description, String fundCode, String category, String accountCode, LocalDate incurredOn,
            LocalDate lastMovementOn, BigDecimal amount) {
    }

    record RecoveryView(UUID id, BigDecimal amount, LocalDate recoveredOn, String receiptRef, String note, String status, UUID journalId,
            Instant requestedAt) {
    }

    record RequestView(UUID id, String requestNo, String debtorType, String partyRef, String partyName, String office, String ground, String groundName,
            String reason, BigDecimal amount, String status, String method, Integer bandNo, String bandAuthority, Boolean bandExternal, String lastCheck,
            Instant refusedAt, String externalRef, LocalDate externalDate, UUID journalId, LocalDate postedOn, BigDecimal recoveredAmount,
            Instant requestedAt, Instant submittedAt, Instant decidedAt, String decisionNote, List<LineView> lines, List<RecoveryView> recoveries,
            EvaluationView check) {
    }

    @Transactional(readOnly = true)
    public List<RequestView> list() {
        var visible = access.requireAny(AgentService.READ);
        return requests.findAllByOrderByRequestedAtDesc().stream().filter(r -> inScope(visible, r)).map(r -> view(r, false)).toList();
    }

    @Transactional(readOnly = true)
    public RequestView get(UUID id) {
        access.requireAny(AgentService.READ);
        var r = requests.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Write-off request"));
        requireRequest(AgentService.READ, r);
        return view(r, true);
    }

    @Transactional
    public RequestView create(RequestInput in) {
        access.requireAny(WriteOffService.REQUEST);
        var type = in.debtorType() == null ? "" : in.debtorType().trim().toUpperCase(java.util.Locale.ROOT);
        if (!WriteOffPolicy.TYPES.contains(type)) {
            throw new Errors.RuleViolation("DEBTOR_TYPE", "Choose the kind of debtor: agent, officer or employee, billing customer or other");
        }
        var ground = ground(in.ground());
        var reason = reason(in.reason());
        WriteOffRequest r;
        var now = clock.now();
        var no = nextNo();
        switch (type) {
            case "AGENT" -> {
                if (in.agentId() == null) {
                    throw new Errors.RuleViolation("AGENT_REQUIRED", "Choose the agent");
                }
                var agent = agents.findByPublicId(in.agentId()).orElseThrow(() -> new Errors.NotFound("Agent"));
                ArScopes.requireUnit(access, WriteOffService.REQUEST, agent.getBranchUnitId(), "Agent");
                r = new WriteOffRequest(no, type, agent.getId(), agent.getAgencyCode(), agent.getAgencyName(), agent.getBranchUnitId(), ground, reason,
                        currentUser.requireId(), now);
                r = requests.save(r);
                r.replaceLines(agentLines(agent.getId(), r.getId()));
            }
            case "EMPLOYEE" -> {
                var ref = required(in.partyRef(), "Give the employee number");
                var e = jdbc.sql("SELECT name, org_unit_id FROM ar.employee WHERE employee_no = :n").param("n", ref)
                        .query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2)}).optional()
                        .orElseThrow(() -> new Errors.NotFound("Employee " + ref));
                ArScopes.requireUnit(access, WriteOffService.REQUEST, (Long) e[1], "Employee " + ref);
                r = requests.save(new WriteOffRequest(no, type, null, ref, (String) e[0], (Long) e[1], ground, reason, currentUser.requireId(), now));
                r.replaceLines(enteredLines(in.lines()));
            }
            default -> {
                var ref = required(in.partyRef(), "CUSTOMER".equals(type) ? "Give the customer number" : "Give the debtor's identifier (e.g. TIN or ID number)");
                var name = "CUSTOMER".equals(type) ? customerName(ref) : required(in.partyName(), "Give the debtor's name");
                if (in.orgUnitId() == null) {
                    throw new Errors.RuleViolation("OFFICE_REQUIRED", "Choose the office whose books carry the receivable");
                }
                var unit = org.unitOn(in.orgUnitId(), clock.today()).orElseThrow(() -> new Errors.NotFound("Office"));
                ArScopes.requireAtUnit(access, WriteOffService.REQUEST, unit.id());
                r = requests.save(new WriteOffRequest(no, type, null, ref, name, unit.id(), ground, reason, currentUser.requireId(), now));
                r.replaceLines(enteredLines(in.lines()));
            }
        }
        if (r.getLines().isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_WRITE_OFF", "AGENT".equals(type) ? "Agency " + r.getPartyRef() + " has no open receivable to write off"
                    : "Add the receivables to write off");
        }
        requireFunds(r);
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", "WRITE_OFF_REQUEST_DRAFTED").object("WriteOffRequest", r.getPublicId())
                .reason(reason).transactionRef(r.getRequestNo()).after(Map.of("debtor", r.getPartyRef(), "amount", r.getAmount().toPlainString(), "ground", ground))
                .build());
        return view(r, true);
    }

    /** Changes a draft: its ground and reason, and its lines (an agent's are read again from the open receivables). */
    @Transactional
    public RequestView update(UUID id, RequestInput in) {
        access.requireAny(WriteOffService.REQUEST);
        var r = requests.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Write-off request"));
        requireRequest(WriteOffService.REQUEST, r);
        r.edit(ground(in.ground()), reason(in.reason()));
        r.replaceLines("AGENT".equals(r.getDebtorType()) ? agentLines(r.getAgentId(), r.getId()) : enteredLines(in.lines()));
        if (r.getLines().isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_WRITE_OFF", "There is nothing left to write off");
        }
        requireFunds(r);
        return view(r, true);
    }

    /** The policy check of a request now: everything that stops it, the documents still missing, and its band. */
    @Transactional(readOnly = true)
    public EvaluationView check(UUID id) {
        access.requireAny(AgentService.READ);
        var r = requests.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Write-off request"));
        requireRequest(AgentService.READ, r);
        return evaluate(r);
    }

    /**
     * Submits a draft: refused, with what is missing kept on the request, unless it meets the approved policy; otherwise
     * routed with the levels of its band (the route must have at least the levels the band names).
     */
    public RequestView submit(UUID id) {
        access.requireAny(WriteOffService.REQUEST);
        var refusal = tx.execute(s -> {
            var r = requests.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Write-off request"));
            requireRequest(WriteOffService.REQUEST, r);
            r.requireDraft();
            var policy = settings.writeOffPolicy(clock.today()).orElseThrow(() -> new Errors.RuleViolation("NO_WRITE_OFF_POLICY",
                    "No write-off policy is approved yet (ar.writeoff-policy); propose one on Accounts receivable › Write-off policy"));
            var e = WriteOffPolicy.evaluate(policy.policy(), r.getDebtorType(), r.getGround(), items(r), clock.today(), filed(r));
            if (!e.qualifies()) {
                var all = new ArrayList<>(e.problems());
                e.missingDocuments().forEach(d -> all.add("Missing document: " + d));
                r.refused(String.join("\n", all), clock.now());
                audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", "WRITE_OFF_REQUEST_REFUSED").object("WriteOffRequest", r.getPublicId())
                        .severity(AuditEntry.Severity.MEDIUM).transactionRef(r.getRequestNo()).reason(String.join("; ", all)).build());
                return all;
            }
            var band = e.band();
            var unitId = r.getOrgUnitId();
            var instanceId = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, r.getPublicId().toString(), "Write off " + money(r.getAmount()) + " of "
                    + r.getPartyName() + " (" + r.getRequestNo() + ", " + WriteOffPolicy.groundName(r.getGround()) + ")", r.getAmount(), "PHP", singleFund(r),
                    unitId, Set.of()));
            var planned = workflow.instanceInfo(instanceId).map(i -> i.plannedSteps().size()).orElse(0);
            if (planned < band.steps().size()) {
                throw new Errors.Conflict("WRITE_OFF_ROUTE_SHORT", "The approval route for write-offs has " + planned + " level" + (planned == 1 ? "" : "s")
                        + " for " + money(r.getAmount()) + ", but the policy's band " + e.bandNo() + " needs " + band.steps().size() + " ("
                        + String.join(", ", band.steps()) + "); add the levels under Administration › Workflows or change the policy");
            }
            r.submitted(policy.policy().method(), policy.versionId(), e.bandNo(), band.authority(), band.external(), clock.now());
            audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", "WRITE_OFF_REQUEST_SUBMITTED").object("WriteOffRequest", r.getPublicId())
                    .severity(AuditEntry.Severity.MEDIUM).transactionRef(r.getRequestNo())
                    .after(Map.of("amount", r.getAmount().toPlainString(), "band", String.valueOf(e.bandNo()), "authority", band.authority())).build());
            return List.<String>of();
        });
        if (refusal != null && !refusal.isEmpty()) {
            throw new Errors.RuleViolation("WRITE_OFF_NOT_ELIGIBLE", "The request does not meet the write-off policy yet: " + String.join("; ", refusal),
                    refusal.stream().map(p -> new DomainException.Violation("request", "POLICY", p)).toList());
        }
        return tx.execute(s -> view(requests.findByPublicId(id).orElseThrow(), true));
    }

    /** Withdraws a draft, or a request waiting for approval (its approval ends). */
    @Transactional
    public RequestView withdraw(UUID id, String reason) {
        access.requireAny(WriteOffService.REQUEST);
        var why = reason(reason);
        var r = requests.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Write-off request"));
        requireRequest(WriteOffService.REQUEST, r);
        switch (r.getStatus()) {
            case "DRAFT" -> r.decided("WITHDRAWN", currentUser.requireId(), clock.now(), why);
            case "PENDING" -> workflow.withdraw(WORKFLOW, r.getPublicId().toString(), why);
            default -> throw new Errors.Conflict("WRITE_OFF_REQUEST_DECIDED", "Request " + r.getRequestNo() + " can no longer be withdrawn");
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", "WRITE_OFF_REQUEST_WITHDRAWN").object("WriteOffRequest", r.getPublicId())
                .reason(why).transactionRef(r.getRequestNo()).build());
        return view(r, true);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var r = requests.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                if (Boolean.TRUE.equals(r.getBandExternal())) {
                    r.decided("AWAITING_COA", e.actorUserId(), clock.now(), null);
                } else {
                    post(r, e.initiatorUserId(), e.actorUserId());
                    r.decided("POSTED", e.actorUserId(), clock.now(), null);
                }
            }
            case REJECTED, RETURNED -> r.decided("REJECTED", e.actorUserId(), clock.now(), e.reason());
            case CANCELLED -> r.decided("WITHDRAWN", null, clock.now(), e.reason());
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", "WRITE_OFF_REQUEST_" + r.getStatus()).object("WriteOffRequest", r.getPublicId())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).transactionRef(r.getRequestNo()).build());
    }

    /** The COA decision on a request approved inside PCSO whose band's authority is COA: approved posts it, denied ends it. */
    @Transactional
    public RequestView externalDecision(UUID id, boolean approved, String reference, LocalDate decidedOn, String note) {
        access.requireAny(CERTIFY);
        var ref = required(reference, "Give the reference of the COA decision (letter or indorsement number)");
        if (decidedOn == null || decidedOn.isAfter(clock.today())) {
            throw new Errors.RuleViolation("DECISION_DATE", "Give the date of the COA decision (not in the future)");
        }
        var r = requests.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Write-off request"));
        requireRequest(CERTIFY, r);
        if (!"AWAITING_COA".equals(r.getStatus())) {
            throw new Errors.Conflict("NOT_AWAITING_COA", "Request " + r.getRequestNo() + " is not waiting for the COA decision");
        }
        var by = currentUser.requireId();
        r.externalDecision(ref.length() > 100 ? ref.substring(0, 100) : ref, decidedOn, by);
        if (approved) {
            post(r, r.getRequestedBy(), by);
            r.decided("POSTED", by, clock.now(), note);
        } else {
            r.decided("COA_DENIED", by, clock.now(), required(note, "Say why COA denied the write-off"));
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", approved ? "WRITE_OFF_COA_APPROVED" : "WRITE_OFF_COA_DENIED")
                .object("WriteOffRequest", r.getPublicId()).severity(AuditEntry.Severity.HIGH).reason(note).transactionRef(r.getRequestNo())
                .after(Map.of("reference", ref, "date", decidedOn.toString())).build());
        return view(r, true);
    }

    /** Posts the write-off: Dr allowance (or expense) / Cr each receivable, per fund; an agent's receivables are closed as written off. */
    private void post(WriteOffRequest r, long preparedBy, long approvedBy) {
        var today = clock.today();
        var direct = "DIRECT".equals(r.getMethod());
        if ("AGENT".equals(r.getDebtorType())) {
            var open = receivables.lockOpen(r.getAgentId(), LocalDate.of(9999, 12, 31));
            var byId = new HashMap<Long, Receivable>();
            open.forEach(x -> byId.put(x.getId(), x));
            for (var l : r.getLines()) {
                var x = byId.get(l.getReceivableId());
                if (x == null || x.getOpenAmount().compareTo(l.getAmount()) != 0) {
                    throw new Errors.RuleViolation("BALANCE_CHANGED", "A receivable on " + r.getRequestNo() + " (" + l.getReference()
                            + ") was collected or changed since the request; withdraw it and request again");
                }
            }
            r.getLines().forEach(l -> byId.get(l.getReceivableId()).writtenOff());
        }
        var unit = org.unit(r.getOrgUnitId()).orElseThrow().publicId();
        var text = "Write-off " + r.getRequestNo() + ", " + r.getPartyName() + ": " + WriteOffPolicy.groundName(r.getGround());
        var lines = new ArrayList<PostingApi.Line>();
        for (var l : r.getLines()) {
            var debit = direct ? rules.account(EVENT, "EXPENSE", l.getFundCode(), expenseSubtype(r, l), today)
                    : rules.account(EVENT, "ALLOWANCE", l.getFundCode(), r.getDebtorType(), today);
            lines.add(new PostingApi.Line(debit, l.getFundCode(), unit, l.getAmount(), null, text, null, null));
            lines.add(new PostingApi.Line(receivableAccount(r, l, today), l.getFundCode(), unit, null, l.getAmount(), text + " (" + l.getReference() + ")",
                    subledgerType(r), r.getPartyRef()));
        }
        var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, WORKFLOW, r.getPublicId().toString(), "POSTED",
                "ar-write-off-request:" + r.getPublicId(), today, today, false, text, lines)
                .approvedBy(preparedBy, r.getSubmittedAt(), approvedBy, clock.now()));
        r.posted(posted.journalId(), today);
    }

    private String receivableAccount(WriteOffRequest r, WriteOffRequestLine l, LocalDate date) {
        return "AGENT".equals(r.getDebtorType()) ? rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, l.getFundCode(), l.getCategory(), date)
                : l.getAccountCode();
    }

    private static String expenseSubtype(WriteOffRequest r, WriteOffRequestLine l) {
        return "AGENT".equals(r.getDebtorType()) ? l.getCategory() : r.getDebtorType();
    }

    private static String subledgerType(WriteOffRequest r) {
        return "AGENT".equals(r.getDebtorType()) ? ReceivablesApi.SUBLEDGER : null;
    }

    // --- recoveries ---

    @Transactional
    public RecoveryView requestRecovery(UUID requestId, BigDecimal amount, LocalDate recoveredOn, String receiptRef, String note) {
        access.requireAny(WriteOffService.REQUEST);
        var r = requests.lockByPublicId(requestId).orElseThrow(() -> new Errors.NotFound("Write-off request"));
        requireRequest(WriteOffService.REQUEST, r);
        if (!"POSTED".equals(r.getStatus())) {
            throw new Errors.Conflict("NOT_WRITTEN_OFF", "Only a posted write-off can be recovered");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new Errors.RuleViolation("AMOUNT", "Give the amount collected");
        }
        var left = r.getAmount().subtract(recoveries.claimed(r.getId()));
        if (amount.compareTo(left) > 0) {
            throw new Errors.RuleViolation("ABOVE_WRITTEN_OFF", "At most " + money(left) + " of " + r.getRequestNo() + " is still written off and not recovered");
        }
        if (recoveredOn == null || recoveredOn.isAfter(clock.today()) || recoveredOn.isBefore(r.getPostedOn())) {
            throw new Errors.RuleViolation("RECOVERY_DATE", "Give the date collected: not before the write-off was posted and not in the future");
        }
        var ref = required(receiptRef, "Give the official receipt or bank reference of the collection");
        var c = recoveries.save(new WriteOffRecovery(r.getId(), amount, recoveredOn, ref.length() > 60 ? ref.substring(0, 60) : ref,
                note == null || note.isBlank() ? null : note.trim(), currentUser.requireId(), clock.now()));
        workflow.start(new WorkflowApi.StartRequest(RECOVERY_WORKFLOW, c.getPublicId().toString(), "Recovery of " + money(amount) + " written off on "
                + r.getRequestNo() + " (" + r.getPartyName() + ")", amount, "PHP", singleFund(r), r.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", "WRITE_OFF_RECOVERY_REQUESTED").object("WriteOffRecovery", c.getPublicId())
                .transactionRef(r.getRequestNo()).after(Map.of("amount", amount.toPlainString(), "receipt", ref)).build());
        return recoveryView(c);
    }

    @Transactional
    void completeRecovery(WorkflowEvents.InstanceCompleted e) {
        var c = recoveries.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var r = requests.findById(c.getRequestId()).orElseThrow();
                c.decide("POSTED", e.actorUserId(), clock.now(), postRecovery(r, c, e.initiatorUserId(), e.actorUserId()));
                r.recovered(c.getAmount());
            }
            case REJECTED, RETURNED -> c.decide("REJECTED", e.actorUserId(), clock.now(), null);
            case CANCELLED -> c.decide("WITHDRAWN", null, clock.now(), null);
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "writeoff-requests", "WRITE_OFF_RECOVERY_" + c.getStatus()).object("WriteOffRecovery", c.getPublicId())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).build());
    }

    /**
     * Reinstates and collects the recovered amount, taken from the request's lines in order after what earlier recoveries
     * took: Dr receivable / Cr allowance (or recovery income when written off directly), then Dr cash / Cr receivable.
     */
    private UUID postRecovery(WriteOffRequest r, WriteOffRecovery c, long preparedBy, long approvedBy) {
        var date = c.getRecoveredOn();
        var unit = org.unit(r.getOrgUnitId()).orElseThrow().publicId();
        var text = "Recovery of written-off account " + r.getRequestNo() + ", " + r.getPartyName() + " (" + c.getReceiptRef() + ")";
        var skip = r.getRecoveredAmount();
        var left = c.getAmount();
        var lines = new ArrayList<PostingApi.Line>();
        for (var l : r.getLines()) {
            if (left.signum() <= 0) {
                break;
            }
            var available = l.getAmount().subtract(skip.min(l.getAmount()));
            skip = skip.subtract(skip.min(l.getAmount()));
            if (available.signum() <= 0) {
                continue;
            }
            var a = available.min(left);
            left = left.subtract(a);
            var receivable = receivableAccount(r, l, date);
            var credit = "DIRECT".equals(r.getMethod()) ? rules.account(EVENT, "RECOVERY_INCOME", l.getFundCode(), r.getDebtorType(), date)
                    : rules.account(EVENT, "ALLOWANCE", l.getFundCode(), r.getDebtorType(), date);
            var cash = rules.account(EVENT, "COLLECTION", l.getFundCode(), r.getDebtorType(), date);
            lines.add(new PostingApi.Line(receivable, l.getFundCode(), unit, a, null, text + ": reinstated", subledgerType(r), r.getPartyRef()));
            lines.add(new PostingApi.Line(credit, l.getFundCode(), unit, null, a, text + ": reinstated", null, null));
            lines.add(new PostingApi.Line(cash, l.getFundCode(), unit, a, null, text + ": collected", null, null));
            lines.add(new PostingApi.Line(receivable, l.getFundCode(), unit, null, a, text + ": collected", subledgerType(r), r.getPartyRef()));
        }
        var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, RECOVERY_WORKFLOW, c.getPublicId().toString(), "POSTED",
                "ar-write-off-recovery:" + c.getPublicId(), date, date, false, text, lines).approvedBy(preparedBy, c.getRequestedAt(), approvedBy, clock.now()));
        return posted.journalId();
    }

    // --- report of written-off accounts and recoveries ---

    record ReportRow(UUID id, String requestNo, String debtorType, String partyRef, String partyName, String ground, LocalDate postedOn, String authority,
            String externalRef, BigDecimal amount, BigDecimal recovered, BigDecimal outstanding) {
    }

    record RecoveryRow(UUID id, String requestNo, String partyName, LocalDate recoveredOn, String receiptRef, BigDecimal amount, UUID journalId) {
    }

    record Report(LocalDate from, LocalDate to, List<ReportRow> writtenOff, List<RecoveryRow> recovered, BigDecimal totalWrittenOff,
            BigDecimal totalRecovered) {
    }

    @Transactional(readOnly = true)
    public Report report(LocalDate from, LocalDate to) {
        var visible = access.requireAny(AgentService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfYear(1) : from;
        if (f.isAfter(t)) {
            throw new Errors.RuleViolation("PERIOD_INVALID", "The period starts after it ends");
        }
        var rows = requests.postedBetween(f, t).stream().filter(r -> inScope(visible, r)).map(r -> new ReportRow(r.getPublicId(), r.getRequestNo(), r.getDebtorType(), r.getPartyRef(),
                r.getPartyName(), WriteOffPolicy.groundName(r.getGround()), r.getPostedOn(), r.getBandAuthority(), r.getExternalRef(), r.getAmount(),
                r.getRecoveredAmount(), r.getAmount().subtract(r.getRecoveredAmount()))).toList();
        var recs = recoveries.postedBetween(f, t).stream().map(c -> java.util.Map.entry(c, requests.findById(c.getRequestId()).orElseThrow()))
                .filter(x -> inScope(visible, x.getValue())).map(x -> {
                    var c = x.getKey();
                    var r = x.getValue();
                    return new RecoveryRow(c.getPublicId(), r.getRequestNo(), r.getPartyName(), c.getRecoveredOn(), c.getReceiptRef(), c.getAmount(), c.getJournalId());
                }).toList();
        return new Report(f, t, rows, recs, rows.stream().map(ReportRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                recs.stream().map(RecoveryRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    // --- helpers ---

    /** A request is placed by its office (org_unit_id) and its lines' funds (Inc 165). */
    static boolean inScope(ph.gov.pcso.fas.shared.security.DataScope scope, WriteOffRequest r) {
        return ArScopes.allowsAll(scope, r.getOrgUnitId(), r.getLines().stream().map(WriteOffRequestLine::getFundCode).collect(java.util.stream.Collectors.toSet()));
    }

    private void requireRequest(String permission, WriteOffRequest r) {
        if (!inScope(access.requireAny(permission), r)) {
            throw access.outOfScope(permission, "Write-off request");
        }
    }

    /** Every fund on the request must be the user's at its office (403 otherwise). */
    private void requireFunds(WriteOffRequest r) {
        r.getLines().stream().map(WriteOffRequestLine::getFundCode).distinct()
                .forEach(f -> access.require(WriteOffService.REQUEST, AccessGuard.Scope.of(r.getOrgUnitId(), f)));
    }

    /** The fund of a request whose lines are all of one fund, for its approval; null for several (Inc 165). */
    private static String singleFund(WriteOffRequest r) {
        var funds = r.getLines().stream().map(WriteOffRequestLine::getFundCode).distinct().toList();
        return funds.size() == 1 ? funds.get(0) : null;
    }

    WriteOffRequest entity(UUID id) {
        return requests.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Write-off request"));
    }

    List<WriteOffRecovery> recoveriesOf(long requestId) {
        return recoveries.findByRequestIdOrderByRequestedAtAsc(requestId);
    }

    private EvaluationView evaluate(WriteOffRequest r) {
        var policy = settings.writeOffPolicy(clock.today());
        if (policy.isEmpty()) {
            return new EvaluationView(false, r.getAmount(), List.of("No write-off policy is approved yet"), List.of(), List.of(), null, null, null, List.of(), null);
        }
        return EvaluationView.of(WriteOffPolicy.evaluate(policy.get().policy(), r.getDebtorType(), r.getGround(), items(r), clock.today(), filed(r)),
                policy.get().policy().method());
    }

    private List<WriteOffPolicy.Item> items(WriteOffRequest r) {
        return r.getLines().stream().map(l -> new WriteOffPolicy.Item("Line " + l.getLineNo() + " (" + l.getReference() + ")", l.getAmount(), l.getIncurredOn(),
                l.getLastMovementOn(), l.getAccountCode())).toList();
    }

    private Set<String> filed(WriteOffRequest r) {
        return documents.kinds(WriteOffRequestDocuments.OWNER, r.getPublicId().toString());
    }

    /** The agent's open receivables as lines, with the last remittance applied to each as its last movement. */
    private List<WriteOffRequestLine> agentLines(long agentId, long selfId) {
        var open = receivables.open(agentId);
        if (!open.isEmpty() && requests.liveHolding(open.stream().map(Receivable::getId).toList(), selfId) > 0) {
            throw new Errors.Conflict("WRITE_OFF_PENDING", "Another write-off request of this agency is still open; finish or withdraw it first");
        }
        var moved = new HashMap<Long, LocalDate>();
        if (!open.isEmpty()) {
            jdbc.sql("""
                    SELECT a.receivable_id, MAX(m.remittance_date) FROM ar.remittance_application a JOIN ar.remittance m ON m.id = a.remittance_id
                    WHERE a.receivable_id IN (:ids) GROUP BY a.receivable_id""").param("ids", open.stream().map(Receivable::getId).toList())
                    .query((rs, n) -> moved.put(rs.getLong(1), rs.getDate(2).toLocalDate())).list();
        }
        var today = clock.today();
        var out = new ArrayList<WriteOffRequestLine>();
        int no = 1;
        for (var x : open) {
            var account = rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, x.getFundCode(), x.getCategory(), today);
            out.add(new WriteOffRequestLine(no++, x.getId(), x.getBusinessDate() + " " + x.getGameCode(), "Sales of " + x.getBusinessDate() + ", " + x.getGameCode()
                    + ", " + x.getCategory(), x.getFundCode(), x.getCategory(), account, x.getBusinessDate(), moved.get(x.getId()), x.getOpenAmount()));
        }
        return out;
    }

    private List<WriteOffRequestLine> enteredLines(List<LineInput> in) {
        var out = new ArrayList<WriteOffRequestLine>();
        if (in == null) {
            return out;
        }
        int no = 1;
        for (var l : in) {
            var at = "Line " + no + ": ";
            var ref = required(l.reference(), at + "give the reference (invoice, cash advance or other document number)");
            if (l.fundCode() == null || !org.fundIsActive(l.fundCode())) {
                throw new Errors.RuleViolation("FUND", at + "choose an active fund");
            }
            var account = required(l.accountCode(), at + "choose the receivable account");
            if (l.incurredOn() == null || l.incurredOn().isAfter(clock.today())) {
                throw new Errors.RuleViolation("INCURRED_ON", at + "give the date the receivable arose (not in the future)");
            }
            if (l.lastMovementOn() != null && l.lastMovementOn().isBefore(l.incurredOn())) {
                throw new Errors.RuleViolation("LAST_MOVEMENT", at + "the last movement cannot be before the receivable arose");
            }
            if (l.amount() == null || l.amount().signum() <= 0) {
                throw new Errors.RuleViolation("AMOUNT", at + "the amount must be more than zero");
            }
            out.add(new WriteOffRequestLine(no++, null, ref.length() > 100 ? ref.substring(0, 100) : ref,
                    l.description() == null || l.description().isBlank() ? null : l.description().trim(), l.fundCode(), null, account, l.incurredOn(),
                    l.lastMovementOn(), l.amount().setScale(4, java.math.RoundingMode.HALF_UP)));
        }
        return out;
    }

    private String customerName(String customerNo) {
        for (var p : parties) {
            if (p.subledgerTypes().contains("CUSTOMER")) {
                var found = p.parties("CUSTOMER", List.of(customerNo)).get(customerNo);
                if (found != null) {
                    return found.name();
                }
            }
        }
        throw new Errors.NotFound("Billing customer " + customerNo);
    }

    private String nextNo() {
        var prefix = "WOR-" + clock.today().getYear() + "-";
        var last = requests.lastNo(prefix + "%");
        var seq = last == null ? 1 : Integer.parseInt(last.substring(prefix.length())) + 1;
        return prefix + String.format("%04d", seq);
    }

    private static String ground(String g) {
        var code = g == null ? "" : g.trim().toUpperCase(java.util.Locale.ROOT);
        if (!WriteOffPolicy.GROUNDS.contains(code)) {
            throw new Errors.RuleViolation("GROUND", "Choose the ground for the write-off");
        }
        return code;
    }

    private static String reason(String r) {
        var s = required(r, "State the facts supporting the write-off (efforts to collect, findings)");
        if (s.length() > 2000) {
            throw new Errors.RuleViolation("TOO_LONG", "Keep the reason to 2,000 characters");
        }
        return s;
    }

    private static String required(String s, String message) {
        if (s == null || s.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", message);
        }
        return s.trim();
    }

    private RequestView view(WriteOffRequest r, boolean detail) {
        var office = org.unit(r.getOrgUnitId()).map(u -> u.code() + " " + u.name()).orElse("");
        var lines = r.getLines().stream().map(l -> new LineView(l.getLineNo(), l.getReference(), l.getDescription(), l.getFundCode(), l.getCategory(),
                l.getAccountCode(), l.getIncurredOn(), l.getLastMovementOn(), l.getAmount())).toList();
        var recs = detail && r.getId() != null ? recoveries.findByRequestIdOrderByRequestedAtAsc(r.getId()).stream().map(WriteOffRequestService::recoveryView).toList()
                : List.<RecoveryView>of();
        var check = detail && "DRAFT".equals(r.getStatus()) ? evaluate(r) : null;
        return new RequestView(r.getPublicId(), r.getRequestNo(), r.getDebtorType(), r.getPartyRef(), r.getPartyName(), office, r.getGround(),
                WriteOffPolicy.groundName(r.getGround()), r.getReason(), r.getAmount(), r.getStatus(), r.getMethod(), r.getBandNo(), r.getBandAuthority(),
                r.getBandExternal(), r.getLastCheck(), r.getRefusedAt(), r.getExternalRef(), r.getExternalDate(), r.getJournalId(), r.getPostedOn(),
                r.getRecoveredAmount(), r.getRequestedAt(), r.getSubmittedAt(), r.getDecidedAt(), r.getDecisionNote(), detail ? lines : List.of(), recs, check);
    }

    private static RecoveryView recoveryView(WriteOffRecovery c) {
        return new RecoveryView(c.getPublicId(), c.getAmount(), c.getRecoveredOn(), c.getReceiptRef(), c.getNote(), c.getStatus(), c.getJournalId(),
                c.getRequestedAt());
    }

    static String money(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
