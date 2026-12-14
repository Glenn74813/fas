package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.TransferControls;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Transfers between bank accounts (TOR 10.1.15), posted only after approval ({@value #WORKFLOW}). Within one fund the
 * journal is Dr destination bank / Cr source bank. Between funds each fund must still balance (G §1 P1), so the source
 * fund records Dr {@code FUND_TRANSFER/TRANSFER_OUT} and the destination fund Cr {@code FUND_TRANSFER/TRANSFER_IN};
 * PCSO's posting rules say which accounts those are.
 */
@Service
class FundTransferService {

    static final String REQUEST = "cash:transfer:request";
    static final String WORKFLOW = "CASH_FUND_TRANSFER";
    static final String EVENT = "FUND_TRANSFER";

    private final FundTransferRepository transfers;
    private final BankAccountRepository banks;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;
    private final TransferControls limits;

    FundTransferService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, FundTransferRepository transfers, BankAccountRepository banks, PostingApi posting,
            AccountDetermination rules, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, TransferControls limits) {
        this.limits = limits;
        this.validation = validation;
        this.transfers = transfers;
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

    record TransferInput(UUID fromAccountId, UUID toAccountId, BigDecimal amount, LocalDate transferDate, String reference,
            String reason) {
    }

    record TransferView(UUID id, String fromAccount, String fromFund, String toAccount, String toFund, BigDecimal amount,
            LocalDate transferDate, String reference, String reason, String status, UUID journalId, Instant requestedAt, Instant decidedAt,
            String journalNo, Instant postedAt) {
    }

    @Transactional(readOnly = true)
    public List<TransferView> list() {
        var visible = access.requireAny(CollectionService.REPORT);
        var inScope = new java.util.HashMap<Long, Boolean>();
        java.util.function.Function<Long, Boolean> mine = id -> inScope.computeIfAbsent(id,
                b -> banks.findById(b).map(a -> visible.allows(a.getOrgUnitId(), a.getFundCode())).orElse(false));
        // a branch user sees the transfers into or out of their offices' accounts (Inc 164)
        return transfers.findAllByOrderByRequestedAtDesc().stream()
                .filter(t -> visible.everything() || mine.apply(t.getFromAccountId()) || mine.apply(t.getToAccountId())).map(this::view).toList();
    }

    @Transactional
    public TransferView request(TransferInput in) {
        access.requireAny(REQUEST);
        // TOR 1.20: every refusal is kept in the transfer exception log, and the approved limits are enforced
        LocalDate date;
        BankAccount from;
        BankAccount to;
        try {
            from = banks.findByPublicId(in.fromAccountId()).orElseThrow(() -> new Errors.NotFound("Source bank account"));
            access.requireRecord(REQUEST, from.getOrgUnitId(), from.getFundCode(), "Source bank account"); // the destination may be another office's
            to = banks.findByPublicId(in.toAccountId()).orElseThrow(() -> new Errors.NotFound("Destination bank account"));
            if (from.getId().equals(to.getId())) {
                throw new Errors.RuleViolation("SAME_ACCOUNT", "Choose two different bank accounts");
            }
            if (!from.active() || !to.active()) {
                throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Both bank accounts must be active");
            }
            if (!"PHP".equals(from.getCurrencyCode()) || !"PHP".equals(to.getCurrencyCode())) {
                // buying or selling foreign currency changes the foreign balance at a rate: a journal with the foreign amounts
                // (booked at the approved rate) records it, so the foreign-currency account keeps its foreign balance (TOR 1.14)
                throw new Errors.RuleViolation("FOREIGN_CURRENCY_ACCOUNT", "Transfers involve peso accounts only; record a transfer into or out of the "
                        + (!"PHP".equals(from.getCurrencyCode()) ? from.getCurrencyCode() + " account " + from.getCode() : to.getCurrencyCode() + " account " + to.getCode())
                        + " as a journal with its foreign amount (Accounting, Journals)");
            }
            if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "A positive amount in centavos is required");
            }
            if (in.reason() == null || in.reason().isBlank()) {
                throw new Errors.RuleViolation("REASON_REQUIRED", "State the purpose of the transfer");
            }
            date = in.transferDate() == null ? clock.today() : in.transferDate();
            // TOR 1.11, 1.12: the user-defined rules for fund transfers
            validation.enforce(CashValidationTargets.TRANSFER, date, ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject.of(
                    ph.gov.pcso.fas.systemconfiguration.DataValidation.values("fromAccount", from.getCode(), "fromFund", from.getFundCode(), "toAccount", to.getCode(),
                            "toFund", to.getFundCode(), "amount", in.amount(), "transferDate", date, "reference", in.reference() == null || in.reference().isBlank()
                                    ? null : in.reference().trim(), "reason", in.reason().trim())), "fund transfer");
            limits.enforce(new TransferControls.Attempt(TransferControls.Kind.FUND_TRANSFER, from.getId(), to.getId(), in.amount(), date));
        } catch (ph.gov.pcso.fas.shared.error.DomainException refusal) {
            if (!TransferControls.logged(refusal)) {
                limits.refused(new TransferControls.Attempt(TransferControls.Kind.FUND_TRANSFER,
                        accountId(in.fromAccountId()), accountId(in.toAccountId()), in.amount(), in.transferDate()), refusal);
            }
            throw refusal;
        }
        var t = transfers.save(new FundTransfer(from.getId(), to.getId(), in.amount(), date,
                in.reference() == null || in.reference().isBlank() ? null : in.reference().trim(), in.reason().trim(),
                currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(CollectionService.MODULE, "transfers", "FUND_TRANSFER_REQUESTED").object("FundTransfer", t.getPublicId())
                .reason(in.reason()).after(Map.of("from", from.getCode(), "to", to.getCode(), "amount", in.amount().toPlainString()))
                .build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, t.getPublicId().toString(), "Transfer " + in.amount().toPlainString()
                + " from " + from.getCode() + " to " + to.getCode(), in.amount(), "PHP", from.getFundCode(), from.getOrgUnitId(), Set.of()));
        return view(t);
    }

    private Long accountId(UUID id) {
        return id == null ? null : banks.findByPublicId(id).map(BankAccount::getId).orElse(null);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var t = transfers.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var from = banks.findById(t.getFromAccountId()).orElseThrow();
                var to = banks.findById(t.getToAccountId()).orElseThrow();
                if (!from.active() || !to.active()) {
                    throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "A bank account was closed meanwhile");
                }
                var fromUnit = org.unit(from.getOrgUnitId()).orElseThrow().publicId();
                var toUnit = org.unit(to.getOrgUnitId()).orElseThrow().publicId();
                var d = t.getTransferDate();
                var text = "Fund transfer " + from.getCode() + " → " + to.getCode();
                var lines = new ArrayList<PostingApi.Line>();
                lines.add(new PostingApi.Line(to.getGlAccountCode(), to.getFundCode(), toUnit, t.getAmount(), null, text, null, null));
                lines.add(new PostingApi.Line(from.getGlAccountCode(), from.getFundCode(), fromUnit, null, t.getAmount(), text, null, null));
                if (!from.getFundCode().equals(to.getFundCode())) {
                    lines.add(new PostingApi.Line(rules.account(EVENT, "TRANSFER_OUT", from.getFundCode(), null, d), from.getFundCode(),
                            fromUnit, t.getAmount(), null, text, null, null));
                    lines.add(new PostingApi.Line(rules.account(EVENT, "TRANSFER_IN", to.getFundCode(), null, d), to.getFundCode(),
                            toUnit, null, t.getAmount(), text, null, null));
                }
                var now = clock.now();
                var posted = posting.post(new PostingApi.PostingRequest(CollectionService.MODULE, "FUND_TRANSFER", t.getPublicId().toString(),
                        "APPROVED", "fund-transfer:" + t.getPublicId(), d, d, false, text
                        + (t.getReference() == null ? "" : " (" + t.getReference() + ")"), lines)
                        .approvedBy(t.getRequestedBy(), t.getRequestedAt(), e.actorUserId(), now));
                t.decide(FundTransfer.Status.POSTED, e.actorUserId(), now, posted.journalId());
            }
            case REJECTED, RETURNED -> t.decide(FundTransfer.Status.REJECTED, e.actorUserId(), clock.now(), null);
            case CANCELLED -> t.decide(FundTransfer.Status.WITHDRAWN, null, clock.now(), null);
        }
        audit.record(AuditEntry.of(CollectionService.MODULE, "transfers", "FUND_TRANSFER_" + t.getStatus().name())
                .object("FundTransfer", t.getPublicId()).severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    private TransferView view(FundTransfer t) {
        var from = banks.findById(t.getFromAccountId()).orElseThrow();
        var to = banks.findById(t.getToAccountId()).orElseThrow();
        var posted = t.getJournalId() == null ? null : posting.posted(java.util.List.of(t.getJournalId())).get(t.getJournalId());
        return new TransferView(t.getPublicId(), from.getCode(), from.getFundCode(), to.getCode(), to.getFundCode(), t.getAmount(),
                t.getTransferDate(), t.getReference(), t.getReason(), t.getStatus().name(), t.getJournalId(), t.getRequestedAt(), t.getDecidedAt(),
                posted == null ? null : posted.journalNo(), posted == null ? null : posted.postedAt());
    }
}
