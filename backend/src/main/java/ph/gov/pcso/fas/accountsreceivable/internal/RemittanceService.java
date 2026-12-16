package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.ReceivablesApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Remittances from the banks' reports (TOR 25.1.3), reconciled to the agent's net amount due (TOR 25.1.4) and
 * distributed over the funds (TOR 25.1.5). Equal remittances clear the agent's open items; short and excess ones are
 * distributed only by PCSO's approved rule (TOR 25.1.6), otherwise they wait. Remittances from agencies not in the
 * master file, and irregular ones put on hold, stay in the exception report until resolved (TOR 25.1.16).
 *
 * <p>Applying posts, per fund: Dr {@code REMITTANCE/UNTRANSFERRED} / Cr the agent's {@code SALES/RECEIVABLE}
 * (per category); an excess posts Dr {@code REMITTANCE/UNTRANSFERRED} / Cr {@code REMITTANCE/AGENT_CREDIT} in the
 * rule's excess fund, or Cr {@code REMITTANCE/AGENT_REFUND} (refundable liability) when the rule refunds the excess of an
 * agent who is no longer active (Increment 182). UNTRANSFERRED is the collected money not yet moved to the funds' own
 * accounts (TOR 25.1.7).
 */
@Service
class RemittanceService {

    static final String UPLOAD = "ar:remittance:upload";
    static final String EVENT = "REMITTANCE";
    static final String UNTRANSFERRED = "UNTRANSFERRED";
    static final String AGENT_CREDIT = "AGENT_CREDIT";
    static final String AGENT_REFUND = "AGENT_REFUND";

    private final RemittanceRepository remittances;
    private final ReceivableRepository receivables;
    private final AgentRepository agents;
    private final ReceivableService receivableService;
    private final ArSettings settings;
    private final BankAccountDirectory banks;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    RemittanceService(RemittanceRepository remittances, ReceivableRepository receivables, AgentRepository agents,
            ReceivableService receivableService, ArSettings settings, BankAccountDirectory banks, PostingApi posting,
            AccountDetermination rules, OrgDirectory org, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.remittances = remittances;
        this.receivables = receivables;
        this.agents = agents;
        this.receivableService = receivableService;
        this.settings = settings;
        this.banks = banks;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record ApplicationView(String fundCode, String category, LocalDate businessDate, String gameCode, BigDecimal amount) {
    }

    /**
     * An approved version of the rule for short and excess remittances (TOR 25.1.6), as shown with the remittances:
     * the methods, the excess fund and the version's name, basis and effectivity.
     */
    record AllocationRuleView(UUID versionId, LocalDate effectiveFrom, String name, String basis, String shortMethod, List<String> fundPriority,
            String excess, String excessFund, String inactiveExcess) {

        static AllocationRuleView of(RemittanceSplit.Rule r, UUID versionId, LocalDate effectiveFrom) {
            return new AllocationRuleView(versionId, effectiveFrom, r.name(), r.basis(), r.shortMethod(), r.fundPriority(), r.excess(), r.excessFund(),
                    r.inactiveExcess());
        }
    }

    /**
     * {@code rule} is the approved allocation rule the remittance was distributed by (short or excess only);
     * {@code excessKind} what the excess left over became: CREDIT or REFUND (Increment 182).
     */
    record RemittanceView(UUID id, String bankAccountCode, String bankName, String bankRef, LocalDate remittanceDate, String agencyCode,
            String agencyName, String reportedBranchCode, String paymentMode, BigDecimal amount, LocalDate salesDateTo, String status,
            String outcome, BigDecimal amountDue, BigDecimal appliedAmount, BigDecimal excessAmount, BigDecimal shortage,
            String exceptionNote, UUID journalId, List<ApplicationView> applications, String excessKind, AllocationRuleView rule) {
    }

    /** The rule for short and excess remittances in force on {@code date}, if one is approved (TOR 25.1.6). */
    @Transactional(readOnly = true)
    public java.util.Optional<AllocationRuleView> ruleInForce(LocalDate date) {
        access.requireAny(AgentService.READ);
        var d = date == null ? clock.today() : date;
        return settings.remittanceRule(d).map(v -> AllocationRuleView.of(v.rule(), v.versionId(), v.effectiveFrom()));
    }

    /** Matches a newly loaded remittance to its agent and applies it if it can (called on import commit). */
    void process(Remittance r) {
        var agent = agents.findByAgencyCode(r.getReportedAgencyCode().toUpperCase(Locale.ROOT));
        if (agent.isEmpty()) {
            r.waiting("UNMATCHED", "Agency code " + r.getReportedAgencyCode() + " is not in the agent master file");
            return;
        }
        r.matchedTo(agent.get().getId());
        apply(r);
    }

    /** Assigns an unmatched remittance to an agent (e.g. a mistyped agency code) and applies it. */
    @Transactional
    public RemittanceView assign(UUID id, String agencyCode, String note) {
        access.requireAny(UPLOAD);
        if (note == null || note.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the remittance belongs to this agency");
        }
        var r = remittances.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Remittance"));
        requireRemittance(UPLOAD, r);
        var agent = agents.findByAgencyCode(agencyCode == null ? "" : agencyCode.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new Errors.NotFound("Agency " + agencyCode));
        ArScopes.requireUnit(access, UPLOAD, agent.getBranchUnitId(), "Agency " + agencyCode);
        r.matchedTo(agent.getId());
        audit.record(AuditEntry.of(AgentService.MODULE, "remittances", "REMITTANCE_ASSIGNED").object("Remittance", r.getBankRef())
                .severity(AuditEntry.Severity.MEDIUM).reason(note).after(Map.of("reported", r.getReportedAgencyCode(), "assigned",
                        agent.getAgencyCode())).build());
        apply(r);
        return view(r);
    }

    /** Tries again, e.g. once PCSO has approved the rule for short remittances, or to release a held one. */
    @Transactional
    public RemittanceView retry(UUID id) {
        access.requireAny(UPLOAD);
        var r = remittances.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Remittance"));
        requireRemittance(UPLOAD, r);
        if (r.getAgentId() == null) {
            throw new Errors.RuleViolation("REMITTANCE_UNMATCHED", "Assign the remittance to an agency first");
        }
        apply(r);
        return view(r);
    }

    /** Puts an irregular remittance on hold with an explanation (TOR 25.1.16); it is not applied until released. */
    @Transactional
    public RemittanceView hold(UUID id, String note) {
        access.requireAny(UPLOAD);
        if (note == null || note.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Explain why the remittance is held");
        }
        var r = remittances.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Remittance"));
        requireRemittance(UPLOAD, r);
        r.waiting("HELD", note.trim());
        audit.record(AuditEntry.of(AgentService.MODULE, "remittances", "REMITTANCE_HELD").object("Remittance", r.getBankRef())
                .severity(AuditEntry.Severity.MEDIUM).reason(note).build());
        return view(r);
    }

    /** A remittance is placed by its collecting bank account's office and fund, as deposits are (Inc 165). */
    private boolean inScope(ph.gov.pcso.fas.shared.security.DataScope scope, Remittance r) {
        if (scope.everything()) {
            return true;
        }
        var bank = banks.findById(r.getBankAccountId()).orElseThrow();
        return scope.allows(bank.orgUnitId(), bank.fundCode());
    }

    private void requireRemittance(String permission, Remittance r) {
        if (!inScope(access.requireAny(permission), r)) {
            throw access.outOfScope(permission, "Remittance");
        }
    }

    private void apply(Remittance r) {
        var agent = agents.findById(r.getAgentId()).orElseThrow();
        var date = r.getRemittanceDate();
        var periodEnd = r.getSalesDateTo() == null ? date : r.getSalesDateTo();
        var items = receivables.lockOpen(agent.getId(), periodEnd);
        var open = items.stream().map(RemittanceService::openItem).toList();
        var rule = settings.remittanceRule(date);
        // the agent's later open receivables (sales after the period, advance sales), which a rule may apply an excess to
        var later = rule.isPresent() && rule.get().rule().excessToLaterDues() && r.getAmount().compareTo(sum(open)) > 0
                ? receivables.lockOpenAfter(agent.getId(), periodEnd) : List.<Receivable>of();
        RemittanceSplit.Result split;
        try {
            split = RemittanceSplit.split(open, later.stream().map(RemittanceService::openItem).toList(), r.getAmount(),
                    rule.map(ArSettings.VersionedRule::rule).orElse(null));
        } catch (RemittanceSplit.NeedsRule e) {
            r.waiting("PENDING_RULE", e.getMessage() + "; no approved rule for short and excess remittances is in force on " + date
                    + " (Settings › AR and write-offs › Distribution of short and excess remittances)");
            return;
        }
        var excessKind = split.excess().signum() > 0 && !agent.active() && rule.get().rule().refundIfInactive() ? "REFUND" : "CREDIT";
        var excessRole = "REFUND".equals(excessKind) ? AGENT_REFUND : AGENT_CREDIT;
        var excessFund = rule.map(v -> v.rule().excessFund()).orElse(null);
        // a missing posting rule (REMITTANCE / AGENT_CREDIT or AGENT_REFUND) stops the application with NO_POSTING_RULE
        var excessAccount = split.excess().signum() > 0 ? rules.account(EVENT, excessRole, excessFund, null, date) : null;
        var byId = new HashMap<Long, Receivable>();
        items.forEach(i -> byId.put(i.getId(), i));
        later.forEach(i -> byId.put(i.getId(), i));
        var unit = org.unit(agent.getBranchUnitId()).orElseThrow().publicId();
        var text = "Remittance " + r.getBankRef() + " from " + agent.getAgencyCode();
        var debitByFund = new TreeMap<String, BigDecimal>();
        var creditByKey = new TreeMap<String, BigDecimal>();
        var apps = new ArrayList<RemittanceApplication>();
        split.applied().forEach((id, amount) -> {
            var item = byId.get(id);
            item.pay(amount);
            apps.add(new RemittanceApplication(id, item.getFundCode(), amount));
            debitByFund.merge(item.getFundCode(), amount, BigDecimal::add);
            creditByKey.merge(item.getFundCode() + "/" + item.getCategory(), amount, BigDecimal::add);
        });
        var lines = new ArrayList<PostingApi.Line>();
        debitByFund.forEach((fund, amount) -> lines.add(new PostingApi.Line(rules.account(EVENT, UNTRANSFERRED, fund, null, date), fund, unit,
                amount, null, text, null, null)));
        creditByKey.forEach((key, amount) -> {
            var fund = key.substring(0, key.indexOf('/'));
            var category = key.substring(key.indexOf('/') + 1);
            lines.add(new PostingApi.Line(rules.account(ReceivablesApi.RECEIVABLE_EVENT, ReceivablesApi.RECEIVABLE_ROLE, fund, category, date),
                    fund, unit, null, amount, text, ReceivablesApi.SUBLEDGER, agent.getAgencyCode()));
        });
        if (split.excess().signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(EVENT, UNTRANSFERRED, excessFund, null, date), excessFund, unit, split.excess(), null,
                    text + " (excess)", null, null));
            lines.add(new PostingApi.Line(excessAccount, excessFund, unit, null, split.excess(),
                    text + ("REFUND".equals(excessKind) ? " (excess, refundable)" : " (excess)"), ReceivablesApi.SUBLEDGER, agent.getAgencyCode()));
        }
        var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, "REMITTANCE", r.getPublicId().toString(), "APPLIED",
                "remittance:" + r.getPublicId(), date, date, false, text, lines));
        var note = branchNote(r, agent);
        r.applied(split.outcome(), split.due(), apps, split.excess(), excessFund, excessKind, "EXACT".equals(split.outcome()) ? null
                : rule.get().versionId(), posted.journalId(), currentUser.requireId(), clock.now(), note);
        audit.record(AuditEntry.of(AgentService.MODULE, "remittances", "REMITTANCE_APPLIED").object("Remittance", r.getBankRef())
                .transactionRef(agent.getAgencyCode()).after(Map.of("outcome", split.outcome(), "due", split.due().toPlainString(),
                        "remitted", r.getAmount().toPlainString(), "excess", split.excess().toPlainString(), "rule",
                        rule.map(v -> v.versionId().toString()).orElse(""))).build());
    }

    private static RemittanceSplit.OpenItem openItem(Receivable i) {
        return new RemittanceSplit.OpenItem(i.getId(), i.getBusinessDate(), i.getFundCode(), i.getOpenAmount());
    }

    private static BigDecimal sum(List<RemittanceSplit.OpenItem> items) {
        return items.stream().map(RemittanceSplit.OpenItem::open).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private String branchNote(Remittance r, Agent agent) {
        if (r.getReportedBranchCode() == null) {
            return null;
        }
        var branch = org.unit(agent.getBranchUnitId()).orElseThrow().code();
        return branch.equalsIgnoreCase(r.getReportedBranchCode()) ? null
                : "Reported branch " + r.getReportedBranchCode() + " differs from the master file (" + branch + ")";
    }

    // --- reports ---

    @Transactional(readOnly = true)
    public List<RemittanceView> list(LocalDate from, LocalDate to) {
        var visible = access.requireAny(AgentService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t : from;
        return remittances.between(f, t).stream().filter(r -> inScope(visible, r)).map(this::view).toList();
    }

    /** Remittances not yet applied (unmatched, waiting for a rule, or held), for follow-up (TOR 25.1.15(4), 25.1.16). */
    @Transactional(readOnly = true)
    public List<RemittanceView> exceptions() {
        var visible = access.requireAny(AgentService.READ);
        return remittances.exceptions().stream().filter(r -> inScope(visible, r)).map(this::view).toList();
    }

    record MonitoringRow(String bankName, String bankAccountCode, String agencyCode, String agencyName, BigDecimal amountDue,
            BigDecimal remitted, BigDecimal shortageOverage, String status) {
    }

    /** Daily monitoring: bank, agency, amount due, actual bank remittance and shortage/(overage) (TOR 25.1.13). */
    @Transactional(readOnly = true)
    public List<MonitoringRow> monitoring(LocalDate date) {
        var visible = access.requireAny(AgentService.READ);
        var d = date == null ? clock.today() : date;
        var out = new ArrayList<MonitoringRow>();
        for (var r : remittances.between(d, d)) {
            if (!inScope(visible, r)) {
                continue;
            }
            var bank = banks.findById(r.getBankAccountId()).orElseThrow();
            var agent = r.getAgentId() == null ? null : agents.findById(r.getAgentId()).orElseThrow();
            var due = r.getAmountDue() != null ? r.getAmountDue() : agent == null ? null : receivableService.openTotal(agent.getId());
            out.add(new MonitoringRow(bank.bankName(), bank.code(), agent == null ? r.getReportedAgencyCode() : agent.getAgencyCode(),
                    agent == null ? r.getReportedAgencyName() : agent.getAgencyName(), due, r.getAmount(),
                    due == null ? null : due.subtract(r.getAmount()), r.getStatus()));
        }
        return out;
    }

    RemittanceView view(Remittance r) {
        var bank = banks.findById(r.getBankAccountId()).orElseThrow();
        var agent = r.getAgentId() == null ? null : agents.findById(r.getAgentId()).orElse(null);
        var apps = new ArrayList<ApplicationView>();
        var items = new HashMap<Long, Receivable>();
        receivables.findByIdIn(r.getApplications().stream().map(RemittanceApplication::getReceivableId).toList()).forEach(i -> items.put(i.getId(), i));
        for (var a : r.getApplications()) {
            var i = items.get(a.getReceivableId());
            apps.add(new ApplicationView(a.getFundCode(), i.getCategory(), i.getBusinessDate(), i.getGameCode(), a.getAmount()));
        }
        var shortage = r.getAmountDue() == null || !"SHORT".equals(r.getOutcome()) ? null : r.getAmountDue().subtract(r.getAmount());
        return new RemittanceView(r.getPublicId(), bank.code(), bank.bankName(), r.getBankRef(), r.getRemittanceDate(),
                agent == null ? r.getReportedAgencyCode() : agent.getAgencyCode(), agent == null ? r.getReportedAgencyName() : agent.getAgencyName(),
                r.getReportedBranchCode(), r.getPaymentMode(), r.getAmount(), r.getSalesDateTo(), r.getStatus(), r.getOutcome(), r.getAmountDue(),
                r.getAppliedAmount(), r.getExcessAmount(), shortage, r.getExceptionNote(), r.getJournalId(), apps, r.getExcessKind(),
                appliedRule(r.getRuleVersion()));
    }

    /** The approved version a remittance was distributed by, read back from the setting's history. */
    private AllocationRuleView appliedRule(UUID versionId) {
        if (versionId == null) {
            return null;
        }
        return settings.remittanceRuleVersion(versionId).map(v -> AllocationRuleView.of(v.rule(), v.versionId(), v.effectiveFrom())).orElse(null);
    }
}
