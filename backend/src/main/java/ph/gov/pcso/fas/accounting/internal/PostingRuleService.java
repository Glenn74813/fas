package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ph.gov.pcso.fas.accounting.AccountDetermination;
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
 * Account-determination rules (G §4). A rule says which account an event's line of a given role goes to, optionally
 * for one fund and one subtype, from a date. A new rule for the same key ends the previous one the day before it
 * starts. Rules take effect only after approval by someone other than the proposer ({@value #WORKFLOW}).
 */
@Service
class PostingRuleService implements AccountDetermination {

    static final String READ = "acct:coa:read";
    static final String MANAGE = "acct:rule:manage";
    static final String WORKFLOW = "ACCT_POSTING_RULE";
    private static final Pattern KEY = Pattern.compile("[A-Z][A-Z0-9_]{1,39}");

    private final PostingRuleRepository rules;
    private final ChartService chart;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final PostingExceptions exceptions;

    PostingRuleService(PostingRuleRepository rules, ChartService chart, OrgDirectory org, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, PostingExceptions exceptions) {
        this.exceptions = exceptions;
        this.rules = rules;
        this.chart = chart;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record RuleInput(String eventType, String accountRole, String fundCode, String subtype, String accountCode,
            String description, LocalDate effectiveFrom, String reason) {
    }

    record RuleView(UUID id, String eventType, String accountRole, String fundCode, String subtype, String accountCode,
            String description, LocalDate effectiveFrom, LocalDate effectiveTo, String status, String reason) {
    }

    // --- AccountDetermination ---

    @Override
    @Transactional(readOnly = true)
    public String account(String eventType, String accountRole, String fundCode, String subtype, LocalDate date) {
        var fund = upper(fundCode);
        var sub = upper(subtype);
        var found = rules.effective(eventType, accountRole, date).stream()
                .filter(r -> r.getFundCode() == null || r.getFundCode().equals(fund))
                .filter(r -> r.getSubtype() == null || r.getSubtype().equals(sub))
                .min(Comparator.comparingInt(PostingRuleService::generality))
                .map(PostingRule::getAccountCode);
        if (found.isPresent()) {
            return found.get();
        }
        var e = new Errors.RuleViolation("NO_POSTING_RULE", "No approved posting rule for the event “" + eventType + "” and role “"
                + accountRole + "”" + (fund == null ? "" : ", fund " + fund) + (sub == null ? "" : ", " + sub) + " on " + date
                + "; ask Accounting to set one up");
        // a document being finalised needs the account (an unmapped account, TOR 1.5); a report or preview only reads
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            exceptions.unmapped(eventType, accountRole, fund, sub, date, e);
        }
        throw e;
    }

    /** 0 = fund and subtype given (most specific) … 3 = neither. */
    private static int generality(PostingRule r) {
        return (r.getFundCode() == null ? 1 : 0) + (r.getSubtype() == null ? 2 : 0);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> subtypes(String eventType, String accountRole, LocalDate date) {
        return rules.effective(eventType, accountRole, date).stream().map(PostingRule::getSubtype)
                .filter(java.util.Objects::nonNull).distinct().sorted().toList();
    }

    // --- maintenance ---

    @Transactional(readOnly = true)
    public List<RuleView> list() {
        access.require(READ);
        return rules.findAllByOrderByEventTypeAscAccountRoleAscEffectiveFromDesc().stream().map(PostingRuleService::view).toList();
    }

    @Transactional
    public RuleView propose(RuleInput in) {
        access.require(MANAGE);
        var event = upper(in.eventType());
        var role = upper(in.accountRole());
        if (event == null || !KEY.matcher(event).matches() || role == null || !KEY.matcher(role).matches()) {
            throw new Errors.RuleViolation("INVALID_KEY", "Event type and account role are 2-40 characters: A-Z, 0-9 and '_'");
        }
        var subtype = upper(in.subtype());
        if (subtype != null && !KEY.matcher(subtype).matches()) {
            throw new Errors.RuleViolation("INVALID_SUBTYPE", "Subtypes are 2-40 characters: A-Z, 0-9 and '_'");
        }
        var fund = upper(in.fundCode());
        if (fund != null && !org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Unknown or inactive fund " + fund);
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var from = in.effectiveFrom() == null ? clock.today() : in.effectiveFrom();
        var code = ChartService.normalizeCode(in.accountCode());
        checkAccount(code, from);
        var r = rules.save(new PostingRule(event, role, fund, subtype, code, blank(in.description()), from, in.reason().trim(),
                currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("accounting", "rules", "POSTING_RULE_PROPOSED").object("PostingRule", r.getPublicId())
                .reason(in.reason()).after(view(r)).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, r.getPublicId().toString(), "Posting rule " + event + "/" + role
                + (fund == null ? "" : " " + fund) + (subtype == null ? "" : " " + subtype) + " → " + code + " from " + from,
                null, null, fund, null, Set.of()));
        return view(r);
    }

    private void checkAccount(String code, LocalDate date) {
        var a = code == null ? java.util.Optional.<ChartService.Resolved>empty() : chart.resolve(code, date);
        if (a.isEmpty() || !a.get().version().isPostable() || !a.get().version().isActive()) {
            throw new Errors.RuleViolation("INVALID_ACCOUNT", "Account " + code + " must be an active detail account on " + date);
        }
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var r = rules.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                checkAccount(r.getAccountCode(), r.getEffectiveFrom());
                for (var other : rules.approved(r.getEventType(), r.getAccountRole())) {
                    if (!other.sameKey(r)) {
                        continue;
                    }
                    if (!other.getEffectiveFrom().isBefore(r.getEffectiveFrom())) {
                        throw new Errors.Conflict("RULE_TIMELINE", "An approved rule for the same key starts on "
                                + other.getEffectiveFrom() + "; history is not rewritten");
                    }
                    if (other.getEffectiveTo() == null || !other.getEffectiveTo().isBefore(r.getEffectiveFrom())) {
                        other.endOn(r.getEffectiveFrom().minusDays(1));
                    }
                }
                r.decide(PostingRule.Status.APPROVED, e.actorUserId(), clock.now());
            }
            case REJECTED, RETURNED -> r.decide(PostingRule.Status.REJECTED, e.actorUserId(), clock.now());
            case CANCELLED -> r.decide(PostingRule.Status.WITHDRAWN, null, clock.now());
        }
        audit.record(AuditEntry.of("accounting", "rules", "POSTING_RULE_" + r.getStatus().name()).object("PostingRule", r.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    private static RuleView view(PostingRule r) {
        return new RuleView(r.getPublicId(), r.getEventType(), r.getAccountRole(), r.getFundCode(), r.getSubtype(),
                r.getAccountCode(), r.getDescription(), r.getEffectiveFrom(), r.getEffectiveTo(), r.getStatus().name(), r.getReason());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase();
    }
}
