package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.JournalDrafts;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.cashmanagement.DepositClearing;
import ph.gov.pcso.fas.checkmanagement.CheckClearing;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;

/**
 * Bank reconciliation (TOR 18). Statement lines arrive through the approved upload; each is matched automatically
 * (a debit with a check number and the same amount clears that check, a credit clears the deposit in transit of the
 * same amount when it is the only one), or by hand; a wrong match is undone with a reason. The reconciliation as of a date compares the bank's balance, adjusted for
 * outstanding checks and deposits in transit, with the book balance adjusted for bank items not yet booked.
 */
@Service
class ReconService {

    static final String READ = "brec:recon:read";
    static final String MATCH = "brec:recon:match";
    /** Posting rules of the adjusting journal: roles BANK_CHARGES and INTEREST_INCOME. */
    static final String EVENT = "BANK_RECON";
    static final String PREPARE_JOURNAL = "acct:journal:create";

    private final StatementLineRepository lines;
    private final BankAccountDirectory banks;
    private final CheckClearing checks;
    private final DepositClearing deposits;
    private final LedgerApi ledger;
    private final ph.gov.pcso.fas.accounting.ForeignExchangeApi fx;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ReconRecords records;
    private final WorkflowApi workflow;
    private final JournalDrafts drafts;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private ReconAdjustments adjustments;

    @org.springframework.beans.factory.annotation.Autowired
    void setAdjustments(ReconAdjustments adjustments) {
        this.adjustments = adjustments;
    }

    ReconService(StatementLineRepository lines, BankAccountDirectory banks, CheckClearing checks, DepositClearing deposits,
            LedgerApi ledger, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ReconRecords records,
            WorkflowApi workflow, JournalDrafts drafts, AccountDetermination rules, OrgDirectory org, ph.gov.pcso.fas.accounting.ForeignExchangeApi fx) {
        this.fx = fx;
        this.drafts = drafts;
        this.rules = rules;
        this.org = org;
        this.records = records;
        this.workflow = workflow;
        this.lines = lines;
        this.banks = banks;
        this.checks = checks;
        this.deposits = deposits;
        this.ledger = ledger;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record LineView(UUID id, LocalDate txnDate, String description, String reference, BigDecimal debit, BigDecimal credit,
            BigDecimal balance, String bankRef, String status, String matchKind, String matchRef, String matchNote, String adjustingKind,
            String adjustingAccount, UUID adjustingJournalId, String adjustingJournalStatus, String adjustingJournalNo) {
    }

    /** One bank-side item to book: BANK_CHARGE (a debit), INTEREST (a credit) or ERROR (either, against {@code accountCode}). */
    record AdjustmentItem(UUID lineId, String kind, String accountCode) {
    }

    record AdjustmentInput(UUID bankAccountId, LocalDate date, List<AdjustmentItem> items) {
    }

    record Reconciliation(String bankAccountCode, String fundCode, LocalDate asOf, BigDecimal bankBalance, LocalDate bankBalanceDate,
            List<CheckClearing.Outstanding> outstandingChecks, BigDecimal outstandingChecksTotal,
            List<DepositClearing.InTransit> depositsInTransit, BigDecimal depositsInTransitTotal, BigDecimal adjustedBankBalance,
            BigDecimal bookBalance, List<LineView> unbookedDebits, List<LineView> unbookedCredits, BigDecimal adjustedBookBalance,
            BigDecimal difference) {
    }

    /** Called for each committed statement line: tries the automatic match. */
    void autoMatch(StatementLine l) {
        var ref = l.getPublicId();
        if (l.isDebit()) {
            checks.clear(l.getBankAccountId(), l.getReference(), l.getDebit(), l.getTxnDate(), ref)
                    .ifPresent(id -> l.matched("CHECK", id.toString(), "automatic: check " + l.getReference(), null, clock.now()));
        } else {
            deposits.clear(l.getBankAccountId(), l.getCredit(), l.getTxnDate(), ref)
                    .ifPresent(id -> l.matched("DEPOSIT", id.toString(), "automatic: deposit of the same amount", null, clock.now()));
        }
    }

    @Transactional(readOnly = true)
    public List<LineView> lines(UUID bankAccountId, LocalDate from, LocalDate to, String status) {
        var bank = bank(bankAccountId, READ);
        return lines.search(bank.id(), from == null ? LocalDate.of(2000, 1, 1) : from, to == null ? clock.today() : to,
                status == null || status.isBlank() ? null : status).stream().map(this::view).toList();
    }

    /**
     * Manual match. {@code kind} CHECK or DEPOSIT names the document ({@code targetId}); BOOKED means the item is
     * recorded in the books another way (e.g. a bank-charge journal), named in {@code note}.
     */
    @Transactional
    public LineView match(UUID lineId, String kind, UUID targetId, String note) {
        access.requireAny(MATCH);
        var l = lines.lockByPublicId(lineId).orElseThrow(() -> new Errors.NotFound("Statement line"));
        bank(l.getBankAccountId(), MATCH);
        switch (kind == null ? "" : kind) {
            case "CHECK" -> {
                if (!l.isDebit() || targetId == null) {
                    throw new Errors.RuleViolation("MATCH_KIND", "Only a debit is matched to a check");
                }
                checks.clearById(targetId, l.getBankAccountId(), l.getDebit(), l.getTxnDate(), l.getPublicId());
                l.matched("CHECK", targetId.toString(), blank(note), currentUser.requireId(), clock.now());
            }
            case "DEPOSIT" -> {
                if (l.isDebit() || targetId == null) {
                    throw new Errors.RuleViolation("MATCH_KIND", "Only a credit is matched to a deposit");
                }
                deposits.clearById(targetId, l.getBankAccountId(), l.getCredit(), l.getTxnDate(), l.getPublicId());
                l.matched("DEPOSIT", targetId.toString(), blank(note), currentUser.requireId(), clock.now());
            }
            case "BOOKED" -> {
                if (blank(note) == null) {
                    throw new Errors.RuleViolation("NOTE_REQUIRED", "Say where the item is booked (e.g. the journal number for a bank charge)");
                }
                l.matched("BOOKED", null, note.trim(), currentUser.requireId(), clock.now());
            }
            default -> throw new Errors.RuleViolation("MATCH_KIND", "Kind must be CHECK, DEPOSIT or BOOKED");
        }
        audit.record(AuditEntry.of("bankreconciliation", "statement", "STATEMENT_LINE_MATCHED").object("StatementLine", l.getPublicId())
                .after(java.util.Map.of("kind", kind, "amount", l.amount().toPlainString())).reason(note).build());
        return view(l);
    }

    /**
     * Undoes a match, e.g. an automatic match to the wrong deposit: the check or deposit becomes outstanding again and
     * the line unmatched, with the reason kept. Lines inside a completed (approved) reconciliation cannot be unmatched.
     */
    @Transactional
    public LineView unmatch(UUID lineId, String reason) {
        access.requireAny(MATCH);
        if (blank(reason) == null || reason.length() > 500) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the match is undone (up to 500 characters)");
        }
        var l = lines.lockByPublicId(lineId).orElseThrow(() -> new Errors.NotFound("Statement line"));
        bank(l.getBankAccountId(), MATCH);
        var completed = records.lastApproved(l.getBankAccountId());
        if (completed.isPresent() && !l.getTxnDate().isAfter(completed.get())) {
            throw new Errors.Conflict("RECONCILIATION_COMPLETED", "The reconciliation as of " + completed.get()
                    + " is completed; lines on or before it cannot be unmatched");
        }
        var kind = l.getMatchKind();
        var target = switch (kind == null ? "" : kind) {
            case "CHECK" -> checks.unclear(l.getPublicId()).map(n -> "check " + n).orElse(null);
            case "DEPOSIT" -> deposits.unclear(l.getPublicId()).map(n -> "deposit " + n).orElse(null);
            default -> null;
        };
        l.unmatched(currentUser.requireId(), clock.now(), reason.trim());
        audit.record(AuditEntry.of("bankreconciliation", "statement", "STATEMENT_LINE_UNMATCHED").object("StatementLine", l.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).before(java.util.Map.of("kind", kind == null ? "" : kind, "target", target == null ? "" : target))
                .reason(reason.trim()).build());
        return view(l);
    }

    /** Bank reconciliation statement as of a date (TOR 18.1, 18.4), with the outstanding checks list. */
    @Transactional(readOnly = true)
    public Reconciliation reconcile(UUID bankAccountId, LocalDate asOf) {
        return compute(bank(bankAccountId, READ), asOf == null ? clock.today() : asOf);
    }

    /** The reconciliation of an account as of a date, without the permission check (the daily run, TOR 18.4). */
    Reconciliation compute(BankAccountDirectory.BankAccountRef bank, LocalDate date) {
        var last = lines.withBalance(bank.id(), date, PageRequest.of(0, 1)).stream().findFirst();
        var bankBalance = last.map(StatementLine::getBalance).orElse(null);
        var outstanding = checks.outstanding(bank.id(), date);
        var outstandingTotal = outstanding.stream().map(CheckClearing.Outstanding::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var transit = deposits.inTransit(bank.id(), date);
        var transitTotal = transit.stream().map(DepositClearing.InTransit::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        // items whose adjusting journal is posted by the date are in the book balance already
        var unmatched = lines.unmatched(bank.id(), date).stream().filter(l -> !bookedBy(l, date)).toList();
        var debits = unmatched.stream().filter(StatementLine::isDebit).map(this::view).toList();
        var credits = unmatched.stream().filter(l -> !l.isDebit()).map(this::view).toList();
        // a foreign-currency account is reconciled in its own currency, as its statement is (TOR 1.14)
        var book = bank.foreign() ? fx.foreignBalanceAsOf(bank.glAccountCode(), bank.fundCode(), bank.currency(), date)
                : ledger.bookBalanceAsOf(bank.glAccountCode(), bank.fundCode(), date);
        var adjustedBook = book.subtract(debits.stream().map(LineView::debit).reduce(BigDecimal.ZERO, BigDecimal::add))
                .add(credits.stream().map(LineView::credit).reduce(BigDecimal.ZERO, BigDecimal::add));
        var adjustedBank = bankBalance == null ? null : bankBalance.subtract(outstandingTotal).add(transitTotal);
        return new Reconciliation(bank.code(), bank.fundCode(), date, bankBalance, last.map(StatementLine::getTxnDate).orElse(null),
                outstanding, outstandingTotal, transit, transitTotal, adjustedBank, book, debits, credits, adjustedBook,
                adjustedBank == null ? null : adjustedBank.subtract(adjustedBook));
    }

    /**
     * Keeps the reconciliation as of a date and sends it for review (MP 6.3). The bank's balance must be known; a
     * difference must be explained. Once approved it is completed (see {@link ReconRecords}).
     */
    @Transactional
    public ReconRecords.Summary submit(UUID bankAccountId, LocalDate asOf, String explanation) {
        var bank = bank(bankAccountId, MATCH);
        var r = reconcile(bankAccountId, asOf); // also needs READ, as before
        if (r.bankBalance() == null) {
            throw new Errors.RuleViolation("NO_BANK_BALANCE", "No statement line on or before " + r.asOf() + " carries the bank's balance");
        }
        var why = blank(explanation);
        if (why != null && why.length() > 1000) {
            throw new Errors.RuleViolation("TOO_LONG", "The explanation is limited to 1,000 characters");
        }
        if (r.difference().signum() != 0 && why == null) {
            throw new Errors.RuleViolation("DIFFERENCE_UNEXPLAINED", "The reconciliation differs by " + r.difference().toPlainString()
                    + "; explain the difference before sending it for review");
        }
        var id = records.insert(bank.id(), r, why, currentUser.requireId());
        var instance = workflow.start(new WorkflowApi.StartRequest(ReconRecords.WORKFLOW, id.toString(), "Bank reconciliation " + bank.code()
                + " as of " + r.asOf(), r.bookBalance(), "PHP", bank.fundCode(), bank.orgUnitId(), Set.of()));
        records.workflowStarted(id, instance);
        audit.record(AuditEntry.of("bankreconciliation", "reconciliation", "RECONCILIATION_SUBMITTED").object("BankReconciliation", id)
                .transactionRef(bank.code()).after(ReconRecords.figures(r)).reason(why).build());
        return records.get(id).orElseThrow().summary();
    }

    @Transactional(readOnly = true)
    public List<ReconRecords.Summary> history(UUID bankAccountId) {
        return records.history(bank(bankAccountId, READ).id());
    }

    @Transactional(readOnly = true)
    public ReconRecords.Kept kept(UUID id) {
        access.requireAny(READ);
        var kept = records.get(id).orElseThrow(() -> new Errors.NotFound("Bank reconciliation " + id));
        var bank = banks.findByCode(kept.statement().bankAccountCode()).orElseThrow(() -> new Errors.NotFound("Bank reconciliation " + id));
        access.requireRecord(READ, bank.orgUnitId(), bank.fundCode(), "Bank reconciliation " + id);
        return kept;
    }

    private BankAccountDirectory.BankAccountRef bank(UUID id) {
        return banks.find(id).orElseThrow(() -> new Errors.NotFound("Bank account"));
    }

    /**
     * The bank account, when the user holds {@code permission} for its office and fund (Inc 164): a branch reconciles
     * the accounts of its offices only; another office's account is not found.
     */
    BankAccountDirectory.BankAccountRef bank(UUID id, String permission) {
        access.requireAny(permission);
        var b = bank(id);
        access.requireRecord(permission, b.orgUnitId(), b.fundCode(), "Bank account");
        return b;
    }

    BankAccountDirectory.BankAccountRef bank(long id, String permission) {
        access.requireAny(permission);
        var b = banks.findById(id).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(permission, b.orgUnitId(), b.fundCode(), "Bank account");
        return b;
    }

    LineView view(StatementLine l) {
        var j = drafts.status(l.getAdjustingJournalId());
        if (l.getAdjustingJournalId() == null && l.getId() != null && adjustments != null) {
            // an adjustment waiting for approval (TOR 2.1.16): shown as pending until the approval posts it
            var pending = adjustments.pendingFor(l.getId());
            if (pending.isPresent()) {
                return new LineView(l.getPublicId(), l.getTxnDate(), l.getDescription(), l.getReference(), l.getDebit(), l.getCredit(),
                        l.getBalance(), l.getBankRef(), l.getStatus(), l.getMatchKind(), l.getMatchRef(), l.getMatchNote(), pending.get()[0],
                        pending.get()[1], null, "PENDING_APPROVAL", null);
            }
        }
        return new LineView(l.getPublicId(), l.getTxnDate(), l.getDescription(), l.getReference(), l.getDebit(), l.getCredit(),
                l.getBalance(), l.getBankRef(), l.getStatus(), l.getMatchKind(), l.getMatchRef(), l.getMatchNote(), l.getAdjustingKind(),
                l.getAdjustingAccount(), l.getAdjustingJournalId(), j.map(JournalDrafts.DraftStatus::status).orElse(null),
                j.map(JournalDrafts.DraftStatus::journalNo).orElse(null));
    }

    /** Whether the line's adjusting journal is posted on or before the date (the item is then in the book balance). */
    private boolean bookedBy(StatementLine l, LocalDate date) {
        return drafts.status(l.getAdjustingJournalId()).filter(j -> "POSTED".equals(j.status()) && !j.postingDate().isAfter(date)).isPresent();
    }

    /**
     * Prepares the adjustment for bank-side items not yet in the books (GAM: bank charges, interest earned, bank
     * errors): Dr Bank charges / Cr Cash in bank for a charge, Dr Cash in bank / Cr Interest income for interest (the
     * accounts from the approved BANK_RECON posting rules), the named account for an error. Someone other than the
     * preparer approves the adjustment ({@value ReconAdjustments#WORKFLOW}) and the approval posts its journal at once
     * (TOR 2.1.16); once posted, its items count as booked in the reconciliation.
     */
    @Transactional
    public ReconAdjustments.AdjustmentView prepareAdjustment(AdjustmentInput in) {
        access.requireAny(MATCH);
        access.requireAny(PREPARE_JOURNAL); // an adjusting entry is prepared by someone who may prepare journals
        if (in == null || in.items() == null || in.items().isEmpty()) {
            throw new Errors.RuleViolation("NO_ITEMS", "Choose the bank items to book");
        }
        var bank = bank(in.bankAccountId(), MATCH);
        access.require(PREPARE_JOURNAL, ph.gov.pcso.fas.shared.security.AccessGuard.Scope.of(bank.orgUnitId(), bank.fundCode()));
        // a foreign-currency account's items are booked at the approved rate of the statement date: the journal is dated
        // with the latest statement line chosen unless a date is given (TOR 1.14)
        var date = in.date() != null ? in.date() : bank.foreign() ? in.items().stream().map(i -> i == null ? null : lines.findByPublicId(i.lineId())
                .map(StatementLine::getTxnDate).orElse(null)).filter(java.util.Objects::nonNull).max(java.util.Comparator.naturalOrder()).orElse(clock.today())
                : clock.today();
        var fund = bank.fundCode();
        var chosen = new java.util.ArrayList<ReconAdjustments.Item>();
        for (var item : in.items()) {
            var l = lines.lockByPublicId(item.lineId()).orElseThrow(() -> new Errors.NotFound("Statement line"));
            if (l.getBankAccountId() != bank.id()) {
                throw new Errors.RuleViolation("OTHER_BANK", "Line " + l.getBankRef() + " is on another bank account");
            }
            if (!"UNMATCHED".equals(l.getStatus())) {
                throw new Errors.Conflict("LINE_MATCHED", "Line " + l.getBankRef() + " is already matched");
            }
            if (l.getTxnDate().isAfter(date)) {
                throw new Errors.RuleViolation("LINE_AFTER_DATE", "Line " + l.getBankRef() + " is dated after the journal");
            }
            if (adjustments.pendingFor(l.getId()).isPresent()) {
                throw new Errors.Conflict("ADJUSTMENT_PREPARED", "Line " + l.getBankRef() + " already has an adjustment waiting for approval");
            }
            var pending = drafts.status(l.getAdjustingJournalId()).map(JournalDrafts.DraftStatus::status).orElse(null);
            if (pending != null && !"REJECTED".equals(pending) && !"CANCELLED".equals(pending)) {
                throw new Errors.Conflict("ADJUSTMENT_PREPARED", "Line " + l.getBankRef() + " already has an adjusting journal ("
                        + pending.toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + ")");
            }
            var kind = item.kind() == null ? "" : item.kind().trim().toUpperCase(java.util.Locale.ROOT);
            var text = switch (kind) {
                case "BANK_CHARGE" -> "Bank charge";
                case "INTEREST" -> "Interest earned";
                case "ERROR" -> "Bank error";
                default -> throw new Errors.RuleViolation("ADJUSTMENT_KIND", "Kind must be BANK_CHARGE, INTEREST or ERROR");
            };
            if ("BANK_CHARGE".equals(kind) && !l.isDebit() || "INTEREST".equals(kind) && l.isDebit()) {
                throw new Errors.RuleViolation("ADJUSTMENT_KIND", "A bank charge is a debit on the statement and interest a credit (line " + l.getBankRef() + ")");
            }
            var account = switch (kind) {
                case "BANK_CHARGE" -> rules.account(EVENT, "BANK_CHARGES", fund, null, date);
                case "INTEREST" -> rules.account(EVENT, "INTEREST_INCOME", fund, null, date);
                default -> {
                    if (item.accountCode() == null || item.accountCode().isBlank()) {
                        throw new Errors.RuleViolation("ACCOUNT_REQUIRED", "Name the account that corrects the bank error (line " + l.getBankRef() + ")");
                    }
                    yield item.accountCode().trim();
                }
            };
            chosen.add(new ReconAdjustments.Item(l, kind, account));
        }
        if (bank.foreign()) {
            fx.translate(bank.currency(), BigDecimal.ONE, date, null, null); // an approved rate of the date is needed to post it
        }
        return adjustments.request(bank, date, "Adjusting entry from the bank reconciliation of " + bank.code() + " (" + chosen.size()
                + " bank item" + (chosen.size() == 1 ? "" : "s") + " not yet in the books)", chosen, currentUser.requireId());
    }

    @Transactional(readOnly = true)
    public List<ReconAdjustments.AdjustmentView> adjustments(UUID bankAccountId) {
        return adjustments.list(bank(bankAccountId, READ).id());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
