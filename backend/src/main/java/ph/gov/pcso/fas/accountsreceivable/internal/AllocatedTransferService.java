package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.cashmanagement.TransferControls;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Transfers of collected remittances from a collecting account to the Operating, Charity or Prize Fund's own account,
 * never more than the remittances allocated to that fund and not yet transferred (TOR 25.1.7). Posted after approval
 * ({@value #WORKFLOW}): Dr the fund account / Cr {@code REMITTANCE/UNTRANSFERRED}, both in the fund.
 */
@Service
class AllocatedTransferService {

    static final String REQUEST = "ar:transfer:request";
    static final String WORKFLOW = "AR_REMITTANCE_TRANSFER";

    private final RemittanceTransferRepository transfers;
    private final RemittanceRepository remittances;
    private final BankAccountDirectory banks;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransferControls limits;

    private final AgentCredits credits;

    AllocatedTransferService(RemittanceTransferRepository transfers, RemittanceRepository remittances, BankAccountDirectory banks,
            PostingApi posting, AccountDetermination rules, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, TransferControls limits, AgentCredits credits) {
        this.limits = limits;
        this.credits = credits;
        this.transfers = transfers;
        this.remittances = remittances;
        this.banks = banks;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record FundPosition(String fundCode, BigDecimal allocated, BigDecimal transferred, BigDecimal pending, BigDecimal available) {
    }

    record TransferView(UUID id, String collectingAccount, String fundAccount, String fundCode, BigDecimal amount, LocalDate transferDate,
            String reference, String status, UUID journalId, Instant requestedAt) {
    }

    /** What each fund was allocated from remittances into this collecting account, and how much may still be transferred. */
    @Transactional(readOnly = true)
    public List<FundPosition> positions(UUID collectingAccountId) {
        var visible = access.requireAny(AgentService.READ);
        var bank = banks.find(collectingAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        ArScopes.requireUnit(access, AgentService.READ, bank.orgUnitId(), "Bank account");
        // only the funds the user reaches at the collecting account's office (Inc 165)
        return positions(bank.id(), null).values().stream().filter(p -> visible.allows(bank.orgUnitId(), p.fundCode())).toList();
    }

    private Map<String, FundPosition> positions(long bankId, UUID excluding) {
        var allocated = new TreeMap<String, BigDecimal>();
        for (var r : remittances.appliedToAccount(bankId)) {
            r.getApplications().forEach(a -> allocated.merge(a.getFundCode(), a.getAmount(), BigDecimal::add));
            if (r.getExcessAmount() != null && r.getExcessAmount().signum() > 0) {
                allocated.merge(r.getExcessFund(), r.getExcessAmount(), BigDecimal::add);
            }
        }
        // an agent's credit applied to a due of another fund moved that collection from the credit's fund to the due's
        credits.fundShifts(bankId).forEach((fund, amount) -> allocated.merge(fund, amount, BigDecimal::add));
        var posted = new TreeMap<String, BigDecimal>();
        var pending = new TreeMap<String, BigDecimal>();
        for (var t : transfers.liveFrom(bankId)) {
            if (t.getPublicId().equals(excluding)) {
                continue;
            }
            ("POSTED".equals(t.getStatus()) ? posted : pending).merge(t.getFundCode(), t.getAmount(), BigDecimal::add);
        }
        var out = new TreeMap<String, FundPosition>();
        allocated.forEach((fund, a) -> {
            var p = posted.getOrDefault(fund, BigDecimal.ZERO);
            var q = pending.getOrDefault(fund, BigDecimal.ZERO);
            out.put(fund, new FundPosition(fund, a, p, q, a.subtract(p).subtract(q)));
        });
        return out;
    }

    @Transactional(readOnly = true)
    public List<TransferView> list() {
        var visible = access.requireAny(AgentService.READ);
        // a transfer is placed by the fund account's office and the transfer's fund, as its approval (Inc 165)
        return transfers.findAllByOrderByRequestedAtDesc().stream()
                .filter(t -> visible.everything() || visible.allows(banks.findById(t.getFundAccountId()).orElseThrow().orgUnitId(), t.getFundCode()))
                .map(this::view).toList();
    }

    @Transactional
    public TransferView request(UUID collectingAccountId, UUID fundAccountId, BigDecimal amount, LocalDate date, String reference) {
        access.requireAny(REQUEST);
        // TOR 1.20: the approved transfer limits apply, and every refusal is kept in the transfer exception log
        BankAccountDirectory.BankAccountRef from;
        BankAccountDirectory.BankAccountRef to;
        LocalDate d;
        try {
            from = banks.find(collectingAccountId).orElseThrow(() -> new Errors.NotFound("Collecting account"));
            to = banks.find(fundAccountId).orElseThrow(() -> new Errors.NotFound("Fund account"));
            access.require(REQUEST, AccessGuard.Scope.of(to.orgUnitId(), to.fundCode()));
            ArScopes.requireUnit(access, REQUEST, from.orgUnitId(), "Collecting account");
            if (from.id() == to.id()) {
                throw new Errors.RuleViolation("SAME_ACCOUNT", "Choose the fund's own account as the destination");
            }
            if (!from.active() || !to.active()) {
                throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Both bank accounts must be active");
            }
            if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "A positive amount in centavos is required");
            }
            d = date == null ? clock.today() : date;
            var position = positions(from.id(), null).get(to.fundCode());
            var available = position == null ? BigDecimal.ZERO : position.available();
            if (amount.compareTo(available) > 0) {
                throw new Errors.RuleViolation("BEYOND_ALLOCATION", "Only " + money(available) + " of the collections in " + from.code()
                        + " is allocated to the " + to.fundCode() + " fund and not yet transferred");
            }
            limits.enforce(new TransferControls.Attempt(TransferControls.Kind.ALLOCATED_TRANSFER, from.id(), to.id(), amount, d));
        } catch (DomainException refusal) {
            if (!TransferControls.logged(refusal)) {
                limits.refused(new TransferControls.Attempt(TransferControls.Kind.ALLOCATED_TRANSFER,
                        collectingAccountId == null ? null : banks.find(collectingAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(null),
                        fundAccountId == null ? null : banks.find(fundAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(null), amount, date),
                        refusal);
            }
            throw refusal;
        }
        var t = transfers.save(new RemittanceTransfer(from.id(), to.id(), to.fundCode(), amount, d,
                reference == null || reference.isBlank() ? null : reference.trim(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(AgentService.MODULE, "transfers", "ALLOCATED_TRANSFER_REQUESTED").object("RemittanceTransfer", t.getPublicId())
                .after(Map.of("from", from.code(), "to", to.code(), "fund", to.fundCode(), "amount", amount.toPlainString())).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, t.getPublicId().toString(), "Transfer " + money(amount) + " "
                + to.fundCode() + " collections from " + from.code() + " to " + to.code(), amount, "PHP", to.fundCode(), to.orgUnitId(), Set.of()));
        return view(t);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var t = transfers.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var from = banks.findById(t.getCollectingAccountId()).orElseThrow();
                var to = banks.findById(t.getFundAccountId()).orElseThrow();
                var position = positions(from.id(), t.getPublicId()).get(t.getFundCode());
                if (position == null || t.getAmount().compareTo(position.available()) > 0) {
                    throw new Errors.RuleViolation("BEYOND_ALLOCATION", "The transfer is now more than the " + t.getFundCode()
                            + " fund's untransferred collections");
                }
                var d = t.getTransferDate();
                var text = "Transfer of " + t.getFundCode() + " collections " + from.code() + " → " + to.code();
                var posted = posting.post(new PostingApi.PostingRequest(AgentService.MODULE, "ALLOCATED_TRANSFER", t.getPublicId().toString(),
                        "APPROVED", "allocated-transfer:" + t.getPublicId(), d, d, false, text, List.of(
                                new PostingApi.Line(to.glAccountCode(), t.getFundCode(), org.unit(to.orgUnitId()).orElseThrow().publicId(),
                                        t.getAmount(), null, text, null, null),
                                new PostingApi.Line(rules.account(RemittanceService.EVENT, RemittanceService.UNTRANSFERRED, t.getFundCode(), null, d),
                                        t.getFundCode(), org.unit(from.orgUnitId()).orElseThrow().publicId(), null, t.getAmount(), text, null, null)))
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now()));
                t.decide("POSTED", e.actorUserId(), clock.now(), posted.journalId());
            }
            case REJECTED, RETURNED -> t.decide("REJECTED", e.actorUserId(), clock.now(), null);
            case CANCELLED -> t.decide("WITHDRAWN", null, clock.now(), null);
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "transfers", "ALLOCATED_TRANSFER_" + t.getStatus()).object("RemittanceTransfer",
                t.getPublicId()).severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    private TransferView view(RemittanceTransfer t) {
        return new TransferView(t.getPublicId(), banks.findById(t.getCollectingAccountId()).orElseThrow().code(),
                banks.findById(t.getFundAccountId()).orElseThrow().code(), t.getFundCode(), t.getAmount(), t.getTransferDate(), t.getReference(),
                t.getStatus(), t.getJournalId(), t.getRequestedAt());
    }

    /** An amount as shown to people: two decimals, never the stored four. */
    private static String money(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
