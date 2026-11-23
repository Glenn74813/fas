package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.LedgerApi;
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

    private final StatementLineRepository lines;
    private final BankAccountDirectory banks;
    private final CheckClearing checks;
    private final DepositClearing deposits;
    private final LedgerApi ledger;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ReconRecords records;
    private final WorkflowApi workflow;

    ReconService(StatementLineRepository lines, BankAccountDirectory banks, CheckClearing checks, DepositClearing deposits,
            LedgerApi ledger, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ReconRecords records,
            WorkflowApi workflow) {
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
            BigDecimal balance, String bankRef, String status, String matchKind, String matchRef, String matchNote) {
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
        access.require(READ);
        var bank = bank(bankAccountId);
        return lines.search(bank.id(), from == null ? LocalDate.of(2000, 1, 1) : from, to == null ? clock.today() : to,
                status == null || status.isBlank() ? null : status).stream().map(ReconService::view).toList();
    }

    /**
     * Manual match. {@code kind} CHECK or DEPOSIT names the document ({@code targetId}); BOOKED means the item is
     * recorded in the books another way (e.g. a bank-charge journal), named in {@code note}.
     */
    @Transactional
    public LineView match(UUID lineId, String kind, UUID targetId, String note) {
        access.require(MATCH);
        var l = lines.lockByPublicId(lineId).orElseThrow(() -> new Errors.NotFound("Statement line"));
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
        access.require(MATCH);
        if (blank(reason) == null || reason.length() > 500) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the match is undone (up to 500 characters)");
        }
        var l = lines.lockByPublicId(lineId).orElseThrow(() -> new Errors.NotFound("Statement line"));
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
        access.require(READ);
        var bank = bank(bankAccountId);
        var date = asOf == null ? clock.today() : asOf;
        var last = lines.withBalance(bank.id(), date, PageRequest.of(0, 1)).stream().findFirst();
        var bankBalance = last.map(StatementLine::getBalance).orElse(null);
        var outstanding = checks.outstanding(bank.id(), date);
        var outstandingTotal = outstanding.stream().map(CheckClearing.Outstanding::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var transit = deposits.inTransit(bank.id(), date);
        var transitTotal = transit.stream().map(DepositClearing.InTransit::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var unmatched = lines.unmatched(bank.id(), date);
        var debits = unmatched.stream().filter(StatementLine::isDebit).map(ReconService::view).toList();
        var credits = unmatched.stream().filter(l -> !l.isDebit()).map(ReconService::view).toList();
        var book = ledger.bookBalanceAsOf(bank.glAccountCode(), bank.fundCode(), date);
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
        access.require(MATCH);
        var bank = bank(bankAccountId);
        var r = reconcile(bankAccountId, asOf);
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
        access.require(READ);
        return records.history(bank(bankAccountId).id());
    }

    @Transactional(readOnly = true)
    public ReconRecords.Kept kept(UUID id) {
        access.require(READ);
        return records.get(id).orElseThrow(() -> new Errors.NotFound("Bank reconciliation " + id));
    }

    private BankAccountDirectory.BankAccountRef bank(UUID id) {
        return banks.find(id).orElseThrow(() -> new Errors.NotFound("Bank account"));
    }

    static LineView view(StatementLine l) {
        return new LineView(l.getPublicId(), l.getTxnDate(), l.getDescription(), l.getReference(), l.getDebit(), l.getCredit(),
                l.getBalance(), l.getBankRef(), l.getStatus(), l.getMatchKind(), l.getMatchRef(), l.getMatchNote());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
