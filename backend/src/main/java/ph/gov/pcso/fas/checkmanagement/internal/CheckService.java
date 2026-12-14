package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Checks for approved vouchers (TOR 15). Preparing a check takes the next number of the bank account's booklet and,
 * <b>only if the bank account's book balance covers it, with no override of any kind</b> (TOR 15.13), posts
 * Dr AP control (supplier) / Cr cash in bank. Preparation is serialized per bank account (TOR 15.18). The check
 * needs a countersignature and the principal signature, by two people other than the preparer (TOR 10.1.6), and
 * is then available (TOR 15.17) and released to the payee, which marks the voucher paid. An unreleased check is
 * cancelled, and a released one tagged stale, only with approval; both post their entries (TOR 15.8, 15.10).
 */
@Service
class CheckService {

    static final String READ = "chk:check:read";
    static final String PREPARE = "chk:check:prepare";
    static final String CANCEL_WORKFLOW = "CHK_CANCEL";
    /** The signatures, approved level by level through the workflow: signatories by amount band (increment 72). */
    static final String SIGN_WORKFLOW = "CHK_SIGN";
    static final String STALE_WORKFLOW = "CHK_STALE";
    static final String STALE_KEY = "checks.stale-after-days";
    static final String MODULE = "checkmanagement";
    /** Posting rule (G §4) for the liability a stale check is moved to. */
    static final String EVENT = "CHECK";

    private final CheckRepository checks;
    private final CheckBookletRepository booklets;
    private final DisbursementApi vouchers;
    private final BankAccountDirectory banks;
    private final LedgerApi ledger;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final ConfigLookup config;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;
    private final ph.gov.pcso.fas.accounting.ForeignExchangeApi fx;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;
    /** Increment 92: the JEV of a tagging, generated on tagging and posted on its approval (TOR 15.8, 15.10). */
    @org.springframework.beans.factory.annotation.Autowired
    private CheckJournalVouchers jevs;
    /** Increment 92: the stale period, in months or days (TOR 15.7). */
    @org.springframework.beans.factory.annotation.Autowired
    private StalePeriod stalePeriod;
    /** Increment 93: reservations, assignment rules, funds available with earmarks (logged refusals) and duplicates (TOR 15.11, 15.13, 15.18). */
    @org.springframework.beans.factory.annotation.Autowired
    private CheckControls controls;
    /** Inc 164: a check belongs to the office and fund of its bank account. */
    private final CheckScope scope;

    CheckService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, ph.gov.pcso.fas.accounting.ForeignExchangeApi fx, CheckRepository checks, CheckBookletRepository booklets, DisbursementApi vouchers, BankAccountDirectory banks,
            LedgerApi ledger, PostingApi posting, AccountDetermination rules, OrgDirectory org, ConfigLookup config,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            JdbcClient jdbc, CheckScope scope) {
        this.scope = scope;
        this.validation = validation;
        this.fx = fx;
        this.checks = checks;
        this.booklets = booklets;
        this.vouchers = vouchers;
        this.banks = banks;
        this.ledger = ledger;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.config = config;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    record BookletView(UUID id, String bankAccountCode, long firstNo, long lastNo, long nextNo, String status) {
    }

    record CheckView(UUID id, String checkNo, String bankAccountCode, String dvNo, UUID dvId, String payeeName, BigDecimal amount,
            LocalDate checkDate, String status, boolean preparedByMe, boolean signed1, boolean signed2, Instant releasedAt,
            String releasedTo, String statusReason, UUID journalId, Instant preparedAt, Instant signedAt, String journalNo, Instant postedAt,
            String currency, BigDecimal foreignAmount, BigDecimal fxRate, BigDecimal realizedFx, boolean signed3, Integer nextSignature,
            int signaturesRequired) {
    }

    record CashPosition(String bankAccountCode, String fundCode, BigDecimal bookBalance, BigDecimal unreleased,
            BigDecimal releasedOutstanding) {
    }

    // --- booklets ---

    @Transactional
    public BookletView registerBooklet(UUID bankAccountId, long firstNo, long lastNo, int digits) {
        access.requireAny(PREPARE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        scope.requireFor(PREPARE, bank);
        if (firstNo <= 0 || lastNo < firstNo || lastNo - firstNo > 100_000 || digits < String.valueOf(lastNo).length() || digits > 20) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a first and last check number (last ≥ first) and enough digits");
        }
        for (var b : booklets.findByBankAccountIdOrderByFirstNoAsc(bank.id())) {
            if (firstNo <= b.getLastNo() && lastNo >= b.getFirstNo()) {
                throw new Errors.Conflict("BOOKLET_OVERLAP", "Numbers " + firstNo + "-" + lastNo + " overlap booklet "
                        + b.getFirstNo() + "-" + b.getLastNo());
            }
        }
        var b = booklets.save(new CheckBooklet(bank.id(), firstNo, lastNo, digits, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MODULE, "booklet", "CHECK_BOOKLET_REGISTERED").object("BankAccount", bank.code())
                .after(Map.of("first", firstNo, "last", lastNo)).build());
        return view(b, bank.code());
    }

    @Transactional(readOnly = true)
    public List<BookletView> booklets(UUID bankAccountId) {
        var bank = scope.bank(READ, bankAccountId);
        return booklets.findByBankAccountIdOrderByFirstNoAsc(bank.id()).stream().map(b -> view(b, bank.code())).toList();
    }

    // --- preparation ---

    @Transactional
    public CheckView prepare(UUID dvId, UUID bankAccountId, LocalDate checkDate) {
        return prepare(dvId, bankAccountId, checkDate, null, null);
    }

    /**
     * As {@link #prepare(UUID, UUID, LocalDate)}; a foreign-currency voucher (TOR 1.14) is paid at the approved rate of the
     * check date, or at {@code fxRate} (e.g. the bank's actual rate) with {@code fxRateReason}. A check on a
     * foreign-currency account is drawn in that currency for the voucher's foreign amount; one on a peso account is the
     * peso equivalent. The difference from the payable's carrying amount is the realized exchange gain or loss (PAS 21.28).
     */
    @Transactional
    public CheckView prepare(UUID dvId, UUID bankAccountId, LocalDate checkDate, java.math.BigDecimal fxRate, String fxRateReason) {
        access.requireAny(PREPARE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        scope.requireFor(PREPARE, bank);
        if (!bank.active()) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + bank.code() + " is closed");
        }
        var active = booklets.lockActive(bank.id()); // serializes preparation on this bank account
        var dv = vouchers.find(dvId).orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(PREPARE, dv.orgUnitId(), dv.fundCode(), "Voucher"); // the voucher's office too, not only the account's (Inc 164)
        if (!dv.payable()) {
            throw new Errors.Conflict("DV_NOT_PAYABLE", "Voucher " + dv.dvNo() + " is " + dv.status() + "; only an approved, unpaid voucher is paid");
        }
        if (!dv.fundCode().equals(bank.fundCode())) {
            throw new Errors.RuleViolation("FUND_MISMATCH", "Voucher " + dv.dvNo() + " is charged to " + dv.fundCode()
                    + "; bank account " + bank.code() + " holds " + bank.fundCode() + " money");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM chk.[check] WHERE dv_id = :dv AND status <> 'CANCELLED'").param("dv", dv.id())
                .query(Long.class).single() > 0) {
            throw new Errors.Conflict("CHECK_EXISTS", "Voucher " + dv.dvNo() + " already has a check");
        }
        if (bank.foreign() && !bank.currency().equals(dv.currency())) {
            throw new Errors.RuleViolation("CURRENCY_MISMATCH", "Bank account " + bank.code() + " holds " + bank.currency() + "; voucher " + dv.dvNo()
                    + " is payable in " + (dv.foreign() ? dv.currency() : "pesos"));
        }
        var date = checkDate == null ? clock.today() : checkDate;
        var unit = org.unit(bank.orgUnitId()).orElseThrow().publicId();
        var dvUnit = org.unit(dv.orgUnitId()).orElseThrow().publicId();
        var text0 = "for DV " + dv.dvNo() + " · " + dv.payeeName();
        // TOR 1.11, 1.12: the user-defined rules for checks
        validation.enforce(CheckValidationTarget.CODE, date, ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject.of(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("bankAccount", bank.code(), "fund", bank.fundCode(),
                "officeCode", org.unit(bank.orgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), "dvNo", dv.dvNo(), "payee", dv.payeeName(),
                "supplierCode", dv.supplierCode(), "checkDate", date, "amount", dv.netAmount())), "check");
        ph.gov.pcso.fas.accounting.ForeignExchangeApi.Settlement settlement = null;
        var amount = dv.netAmount();
        if (dv.foreign()) {
            settlement = fx.settle(new ph.gov.pcso.fas.accounting.ForeignExchangeApi.SettleRequest(dv.payableAccount(), dv.fundCode(), dvUnit, "SUPPLIER",
                    dv.supplierCode(), dv.currency(), dv.foreignNet(), true, date, fxRate, fxRateReason, "Check " + text0));
            amount = settlement.settled().php();
        }
        controls.beforeIssue(new CheckControls.Attempt("PREPARE", bank, dv, amount, dv.foreignNet(), date, dv.dvNo(), null)); // increment 93
        // TOR 15.13: hard stop, no override. The book balance already reflects every check prepared before this one; a
        // foreign-currency account is checked in its own currency.
        if (bank.foreign()) {
            var held = fx.carrying(bank.glAccountCode(), bank.fundCode(), null, null, bank.currency()).foreign();
            if (held.compareTo(dv.foreignNet()) < 0) {
                throw new Errors.RuleViolation("INSUFFICIENT_FUNDS", "Bank account " + bank.code() + " has " + bank.currency() + " " + held.stripTrailingZeros()
                        .toPlainString() + "; the check needs " + bank.currency() + " " + dv.foreignNet().toPlainString()
                        + ". Checks cannot be issued without sufficient funds.");
            }
        } else {
            var balance = ledger.bookBalance(bank.glAccountCode(), bank.fundCode());
            if (balance.compareTo(amount) < 0) {
                throw new Errors.RuleViolation("INSUFFICIENT_FUNDS", "Bank account " + bank.code() + " has " + balance.toPlainString()
                        + "; the check needs " + amount.toPlainString() + ". Checks cannot be issued without sufficient funds.");
            }
        }
        if (active.isEmpty()) {
            throw new Errors.RuleViolation("NO_CHECK_BOOKLET", "Register a check booklet for bank account " + bank.code());
        }
        var booklet = active.get(0);
        var number = booklet.take();
        vouchers.claimPayment(dv.publicId(), "CHECK", bank.code() + ":" + number);
        var text = "Check " + number + " (" + bank.code() + ") " + text0;
        var lines = new java.util.ArrayList<PostingApi.Line>();
        if (settlement == null) {
            lines.add(new PostingApi.Line(dv.payableAccount(), dv.fundCode(), dvUnit, dv.netAmount(), null, text, "SUPPLIER", dv.supplierCode()));
        } else {
            lines.addAll(settlement.lines());
        }
        lines.add(new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, null, amount, text, null, null, bank.foreign()
                ? new PostingApi.Foreign(bank.currency(), BigDecimal.ZERO, dv.foreignNet(), settlement.settled().rate()) : null));
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "CHECK", bank.code() + ":" + number, "PREPARED",
                "check:" + bank.code() + ":" + number, date, date, false, text, lines)
                // the check is drawn on the voucher's approval (TOR 1.7)
                .approvedBy(currentUser.requireId(), clock.now(), dv.approvedBy(), dv.approvedAt()));
        var check = new Check(number, bank.id(), booklet.getId(), dv.id(), dv.payeeName(), amount, date,
                currentUser.requireId(), clock.now(), posted.journalId());
        if (settlement != null) {
            check.foreign(dv.currency(), dv.foreignNet(), settlement.settled().rate(), settlement.settled().overrideReason(), settlement.realized());
        }
        check = checks.save(check);
        controls.afterPrepare(check, dv.id()); // increment 93: how it was drawn, and the voucher's reservation freed
        history(check, null, Check.Status.PREPARED, null);
        startSigning(check);
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_PREPARED").object("Check", bank.code() + ":" + number)
                .transactionRef(dv.dvNo()).after(settlement == null ? Map.of("amount", amount.toPlainString(), "payee", dv.payeeName())
                        : Map.of("amount", amount.toPlainString(), "payee", dv.payeeName(), "currency", dv.currency(), "foreignAmount",
                                dv.foreignNet().toPlainString(), "rate", settlement.settled().rate().toPlainString(), "realizedFx",
                                settlement.realized().toPlainString())).build());
        return view(check);
    }

    /**
     * Prepares checks for several approved vouchers on one bank account in one go (MP-6.2-04), in the order given and
     * with consecutive numbers from the booklet. All or nothing: if one voucher cannot be paid, no check is prepared.
     */
    @Transactional
    public List<CheckView> prepareBatch(List<UUID> dvIds, UUID bankAccountId, LocalDate checkDate) {
        access.requireAny(PREPARE); // each prepare() checks the bank account's office
        if (dvIds == null || dvIds.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the vouchers to pay");
        }
        if (new java.util.HashSet<>(dvIds).size() != dvIds.size()) {
            throw new Errors.RuleViolation("DUPLICATE_VOUCHER", "A voucher is listed twice");
        }
        var out = new java.util.ArrayList<CheckView>();
        for (var dv : dvIds) {
            out.add(prepare(dv, bankAccountId, checkDate));
        }
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_BATCH_PREPARED").object("BankAccount", bankAccountId)
                .after(Map.of("checks", out.size(), "first", out.getFirst().checkNo(), "last", out.getLast().checkNo())).build());
        return out;
    }

    // --- signatures and release ---

    /** The permission of a signature level: 1 countersign, 2 principal, 3 third signatory. */
    static String signPermission(int level) {
        return switch (level) {
            case 1 -> "chk:check:sign1";
            case 2 -> "chk:check:sign2";
            case 3 -> "chk:check:sign3";
            default -> throw new Errors.RuleViolation("INVALID_LEVEL", "Signature level is 1, 2 or 3");
        };
    }

    /** The signature level a signing step stands for (by its permission; otherwise its position). */
    static int levelOf(String permission, int stepNo) {
        return switch (permission) {
            case "chk:check:sign1" -> 1;
            case "chk:check:sign2" -> 2;
            case "chk:check:sign3" -> 3;
            default -> Math.min(stepNo, 3);
        };
    }

    private static String levelName(int level) {
        return level == 1 ? "countersignature" : level == 2 ? "principal signature" : "third signature";
    }

    /** Starts the check's signatures: the levels and amount bands come from the check-signing workflow PCSO approves. */
    private void startSigning(Check c) {
        workflow.start(new WorkflowApi.StartRequest(SIGN_WORKFLOW, c.getPublicId().toString(), "Sign check " + c.getCheckNo() + " · "
                + c.getPayeeName(), c.getAmount(), "PHP", scope.placeOf(c).fundCode(), scope.placeOf(c).orgUnitId(), Set.of()));
    }

    /**
     * Signs a check at a level: the signature is the open level of its signing workflow, decided by this signatory (who may
     * sign from the task list as well). The signatures are recorded on the check by {@link #signed}.
     */
    @Transactional
    public CheckView sign(UUID checkId, int level) {
        access.requireAny(signPermission(level));
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireCheck(signPermission(level), c);
        if (c.getStatus() != Check.Status.PREPARED && c.getStatus() != Check.Status.PARTLY_SIGNED) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + c.getCheckNo() + " is " + c.getStatus() + " and cannot be signed");
        }
        var open = workflow.openStep(SIGN_WORKFLOW, c.getPublicId().toString()).orElseThrow(() -> new Errors.Conflict("NOT_SIGNING",
                "Check " + c.getCheckNo() + " is not waiting for a signature (its signing was refused): cancel it and prepare another"));
        var next = levelOf(open.approverPermission(), open.stepNo());
        if (next != level) {
            throw new Errors.Conflict("SIGNATURE_ORDER", "Check " + c.getCheckNo() + " needs its " + levelName(next) + " now");
        }
        workflow.decide(SIGN_WORKFLOW, c.getPublicId().toString(), true, "Signed (" + levelName(level) + ")");
        return view(c);
    }

    /** A signing level was decided (here or in the task list): the signature is recorded, or the refusal noted. */
    @Transactional
    void signed(WorkflowEvents.TaskActed e) {
        var c = checks.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var level = levelOf(e.approverPermission(), e.stepNo());
        var before = c.getStatus();
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            history(c, before, before, levelName(level) + " refused");
            return;
        }
        c.sign(level, e.actorUserId(), e.actedAt());
        history(c, before, c.getStatus(), levelName(level));
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_SIGNED").object("Check", c.getCheckNo())
                .after(Map.of("level", level, "status", c.getStatus().name())).build());
    }

    /** Every signature the amount needs is on the check: it is available for release (TOR 15.17). */
    @Transactional
    void signingComplete(WorkflowEvents.InstanceCompleted e) {
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            return;
        }
        var c = checks.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var before = c.getStatus();
        if (c.getSigned2By() == null) {
            // TOR 15.17: only the principal signatory's signature makes a check available; a routing without it leaves the check waiting
            history(c, before, before, "not available: the principal signatory has not signed (check the check-signing routing)");
            return;
        }
        c.signaturesComplete();
        history(c, before, c.getStatus(), "available automatically: fully signed, with the principal signature");
    }

    @Transactional
    public CheckView release(UUID checkId, String releasedTo) {
        access.requireAny(CheckTagging.RELEASE);
        if (releasedTo == null || releasedTo.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Record who received the check");
        }
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireCheck(CheckTagging.RELEASE, c);
        controls.beforeRelease(c); // increment 93: TOR 15.13, no release from an overdrawn account
        c.release(currentUser.requireId(), releasedTo.trim(), clock.now());
        history(c, Check.Status.AVAILABLE, Check.Status.RELEASED, "received by " + releasedTo.trim());
        var dv = vouchers.find(dvPublicId(c)).orElseThrow();
        var replacement = jdbc.sql("SELECT COUNT(*) FROM chk.check_replacement WHERE new_check_id = :id").param("id", c.getId()).query(Long.class).single() > 0;
        if (!replacement) { // a replacement pays a voucher already released with the check it replaces
            vouchers.released(dv.publicId(), clock.today(), c.getCheckNo());
        }
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_RELEASED").object("Check", c.getCheckNo()).transactionRef(dv.dvNo()).build());
        return view(c);
    }

    // --- cancellation and stale checks (approved) ---

    @Transactional
    public CheckView requestCancel(UUID checkId, String reason) {
        return requestCancel(checkId, reason, null);
    }

    /** The kinds of taking back an unreleased check (TOR 10.1.14(6)). */
    static final java.util.List<String> CANCEL_KINDS = java.util.List.of("SPOILED", "RETURNED", "CANCELLED");

    /**
     * Asks for an unreleased check to be taken back, approved through {@value #CANCEL_WORKFLOW}: {@code kind} SPOILED (the
     * form was misprinted or damaged and its number is voided), RETURNED (returned unreleased, by a signatory or the payee)
     * or CANCELLED (the default). On approval its journal is reversed and the voucher can be paid again.
     */
    @Transactional
    public CheckView requestCancel(UUID checkId, String reason, String kind) {
        access.requireAny(PREPARE);
        var k = kind == null || kind.isBlank() ? "CANCELLED" : kind.trim().toUpperCase(java.util.Locale.ROOT);
        if ("VOID".equals(k)) {
            k = "SPOILED"; // a check voided after issue (misprinted, damaged or written wrongly) is the spoiled kind (TOR 15.10)
        }
        if (!CANCEL_KINDS.contains(k)) {
            throw new Errors.RuleViolation("INVALID_KIND", "A check is spoiled, returned or cancelled");
        }
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireCheck(PREPARE, c);
        var before = c.cancelRequested(requireReason(reason), k);
        history(c, before, Check.Status.CANCEL_PENDING, ("CANCELLED".equals(k) ? "" : k.charAt(0) + k.substring(1).toLowerCase(java.util.Locale.ROOT) + ": ") + reason);
        workflow.start(new WorkflowApi.StartRequest(CANCEL_WORKFLOW, c.getPublicId().toString(), ("SPOILED".equals(k) ? "Spoiled check " : "RETURNED".equals(k)
                ? "Returned check " : "Cancel check ") + c.getCheckNo()
                + " · " + c.getPayeeName(), c.getAmount(), "PHP", scope.placeOf(c).fundCode(), scope.placeOf(c).orgUnitId(), Set.of()));
        jevs.generate(c, CheckJournalVouchers.eventOfCancelKind(k), reason.trim(), currentUser.requireId()); // TOR 15.10: held until approved
        return view(c);
    }

    /**
     * A released check reported lost by the payee: after the bank confirms the stop-payment order, it is taken off the bank
     * balance through the same approval as a stale check, whatever its age, so a replacement can be issued.
     */
    @Transactional
    public CheckView requestLost(UUID checkId, String reason) {
        access.requireAny(PREPARE);
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireCheck(PREPARE, c);
        var why = "Lost (stop-payment order): " + requireReason(reason);
        c.staleRequested(why);
        history(c, Check.Status.RELEASED, Check.Status.STALE_PENDING, why);
        workflow.start(new WorkflowApi.StartRequest(STALE_WORKFLOW, c.getPublicId().toString(), "Lost check " + c.getCheckNo()
                + " · " + c.getPayeeName(), c.getAmount(), "PHP", scope.placeOf(c).fundCode(), scope.placeOf(c).orgUnitId(), Set.of()));
        jevs.generate(c, "LOST", why, currentUser.requireId()); // held until approved (TOR 15.8)
        return view(c);
    }

    /**
     * A replacement for a stale or lost check: a new check from the same bank account to the same payee for the same
     * amount and voucher, paying the stale-checks liability the old check went to (Dr {@code CHECK/STALE} / Cr bank). It
     * is signed and released like any check.
     */
    @Transactional
    public CheckView replace(UUID checkId, LocalDate checkDate, String reason) {
        access.requireAny(PREPARE);
        var old = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireCheck(PREPARE, old); // the replacement is drawn on the same account
        if (old.getStatus() != Check.Status.STALE) {
            throw new Errors.Conflict("CHECK_STATUS", "Only a check taken off the books as stale or lost is replaced");
        }
        var why = requireReason(reason);
        if (jdbc.sql("SELECT COUNT(*) FROM chk.check_replacement WHERE old_check_id = :id").param("id", old.getId()).query(Long.class).single() > 0) {
            throw new Errors.Conflict("CHECK_REPLACED", "Check " + old.getCheckNo() + " has already been replaced");
        }
        var bank = banks.find(bankPublicId(old)).orElseThrow();
        if (!bank.active()) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + bank.code() + " is closed");
        }
        var active = booklets.lockActive(bank.id());
        var balance = bank.foreign() ? fx.carrying(bank.glAccountCode(), bank.fundCode(), null, null, bank.currency()).foreign()
                : ledger.bookBalance(bank.glAccountCode(), bank.fundCode());
        if (balance.compareTo(old.getFcAmount() != null ? old.getFcAmount() : old.getAmount()) < 0) {
            throw new Errors.RuleViolation("INSUFFICIENT_FUNDS", "Bank account " + bank.code() + " has " + balance.toPlainString()
                    + "; the replacement needs " + old.getAmount().toPlainString());
        }
        controls.requireFunds(new CheckControls.Attempt("REPLACEMENT", bank, null, old.getAmount(), old.getFcAmount(), checkDate,
                bank.code() + ":" + old.getCheckNo(), null)); // increment 93: earmarks counted, refusal logged
        if (active.isEmpty()) {
            throw new Errors.RuleViolation("NO_CHECK_BOOKLET", "Register a check booklet for bank account " + bank.code());
        }
        var booklet = active.get(0);
        var number = booklet.take();
        var date = checkDate == null ? clock.today() : checkDate;
        var unit = org.unit(bank.orgUnitId()).orElseThrow().publicId();
        var text = "Check " + number + " (" + bank.code() + ") replacing check " + old.getCheckNo() + " · " + old.getPayeeName();
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "CHECK", bank.code() + ":" + number, "REPLACEMENT",
                "check:" + bank.code() + ":" + number, date, date, false, text, List.of(
                        new PostingApi.Line(rules.account(EVENT, "STALE", bank.fundCode(), null, date), bank.fundCode(), unit, old.getAmount(), null, text,
                                null, null, foreignOf(old, true)),
                        new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, null, old.getAmount(), text, null, null, foreignOf(old, false))))
                .approvedBy(currentUser.requireId(), clock.now(), null, null));
        var replacement = new Check(number, bank.id(), booklet.getId(), old.getDvId(), old.getPayeeName(), old.getAmount(), date,
                currentUser.requireId(), clock.now(), posted.journalId());
        if (old.getCurrencyCode() != null) {
            replacement.foreign(old.getCurrencyCode(), old.getFcAmount(), old.getFxRate(), old.getFxRateReason(), null);
        }
        var check = checks.save(replacement);
        CheckControls.within(new CheckControls.Context("REPLACEMENT", null, null, null, "REPLACEMENT"), () -> {
            controls.afterPrepare(check, null); // increment 93
            return null;
        });
        history(check, null, Check.Status.PREPARED, "replaces check " + old.getCheckNo() + ": " + why);
        startSigning(check);
        jdbc.sql("""
                INSERT INTO chk.check_replacement (old_check_id, new_check_id, reason, replaced_by, replaced_at)
                VALUES (:o, :n, :r, :by, :at)""").param("o", old.getId()).param("n", check.getId()).param("r", why).param("by", currentUser.requireId())
                .param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC)).update();
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_REPLACED").object("Check", bank.code() + ":" + old.getCheckNo())
                .after(Map.of("replacement", number, "amount", old.getAmount().toPlainString())).reason(why).build());
        return view(check);
    }

    @Transactional
    public CheckView requestStale(UUID checkId, String reason) {
        access.requireAny(PREPARE);
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireCheck(PREPARE, c);
        var period = stalePeriod.on(clock.today())
                .orElseThrow(() -> new Errors.RuleViolation("STALE_PERIOD_NOT_CONFIGURED", "Approve the stale period (" + StalePeriod.MONTHS_KEY + ") first"));
        if (period.staleOn(c.getCheckDate()).isAfter(clock.today())) {
            throw new Errors.RuleViolation("NOT_STALE_YET", "Check " + c.getCheckNo() + " becomes stale on " + period.staleOn(c.getCheckDate())
                    + " (" + period.label() + " after its date)");
        }
        c.staleRequested(requireReason(reason));
        history(c, Check.Status.RELEASED, Check.Status.STALE_PENDING, reason);
        workflow.start(new WorkflowApi.StartRequest(STALE_WORKFLOW, c.getPublicId().toString(), "Stale check " + c.getCheckNo()
                + " · " + c.getPayeeName(), c.getAmount(), "PHP", scope.placeOf(c).fundCode(), scope.placeOf(c).orgUnitId(), Set.of()));
        jevs.generate(c, "STALE", reason.trim(), currentUser.requireId()); // TOR 15.8: the JEV is generated now and held for approval
        return view(c);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var c = checks.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var bank = banks.find(bankPublicId(c)).orElseThrow();
        var stale = STALE_WORKFLOW.equals(e.documentType());
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            var back = stale ? Check.Status.RELEASED : previousStatus(c);
            history(c, c.getStatus(), back, "request " + e.outcome().name().toLowerCase() + ": " + e.reason());
            if (stale) {
                c.moveTo(back);
            } else {
                c.cancelRefused(back);
            }
            jevs.closed(c, e); // nothing posts (TOR 15.8)
            return;
        }
        if (stale) {
            // TOR 15.8: the JEV generated on tagging posts now: the amount returns to the bank against the stale-checks liability.
            var event = c.getStatusReason() != null && c.getStatusReason().startsWith("Lost") ? "LOST" : "STALE";
            c.stale(jevs.post(c, e, event, c.getStatusReason()));
            history(c, Check.Status.STALE_PENDING, Check.Status.STALE, e.reason());
        } else {
            // TOR 15.10: the reversal generated on tagging posts now
            c.cancelled(jevs.post(c, e, CheckJournalVouchers.eventOfCancelKind(c.getCancelKind()), c.getStatusReason()));
            workflow.withdraw(SIGN_WORKFLOW, c.getPublicId().toString(), "Check cancelled");
            vouchers.releasePayment(dvPublicId(c), bank.code() + ":" + c.getCheckNo());
            history(c, Check.Status.CANCEL_PENDING, Check.Status.CANCELLED, c.getStatusReason());
        }
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_" + c.getStatus().name()).object("Check", c.getCheckNo())
                .severity(AuditEntry.Severity.HIGH).reason(c.getStatusReason()).build());
    }

    /**
     * The foreign side of a stale or replaced check's line: a check drawn on a foreign-currency account returns its foreign
     * amount to that account, and the stale-checks liability is then owed in the same currency (both revalued at period end).
     * A peso check paying a foreign voucher has none.
     */
    private PostingApi.Foreign foreignOf(Check c, boolean debit) {
        if (c.getCurrencyCode() == null || !banks.findById(c.getBankAccountId()).map(BankAccountDirectory.BankAccountRef::foreign).orElse(false)) {
            return null;
        }
        var rate = c.getAmount().divide(c.getFcAmount(), 8, java.math.RoundingMode.HALF_UP);
        return new PostingApi.Foreign(c.getCurrencyCode(), debit ? c.getFcAmount() : BigDecimal.ZERO, debit ? BigDecimal.ZERO : c.getFcAmount(), rate);
    }

    private Check.Status previousStatus(Check c) {
        return jdbc.sql("""
                SELECT TOP 1 from_status FROM chk.check_status_history WHERE check_id = :id AND to_status = 'CANCEL_PENDING'
                ORDER BY id DESC""").param("id", c.getId()).query(String.class).optional().map(Check.Status::valueOf)
                .orElse(Check.Status.PREPARED);
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public List<CheckView> search(String status, UUID bankAccountId, LocalDate from, LocalDate to) {
        var visible = access.requireAny(READ);
        Check.Status s = status == null || status.isBlank() ? null : Check.Status.valueOf(status);
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        var f = from == null ? LocalDate.of(2000, 1, 1) : from;
        var t = to == null ? LocalDate.of(2200, 12, 31) : to;
        var inScope = scope.bankIds(visible); // Inc 164: only the user's bank accounts
        if (inScope == null) {
            return checks.search(s, bank, f, t, PageRequest.of(0, 1000)).stream().map(this::view).toList();
        }
        if (inScope.isEmpty() || (bank != null && !inScope.contains(bank))) {
            return List.of();
        }
        return checks.searchIn(s, bank, inScope, f, t, PageRequest.of(0, 1000)).stream().map(this::view).toList();
    }

    /** Cash position of a bank account (TOR 15.3, 15.6): book balance, checks not yet released, released not yet stale. */
    @Transactional(readOnly = true)
    public CashPosition position(UUID bankAccountId) {
        var bank = scope.bank(READ, bankAccountId);
        return new CashPosition(bank.code(), bank.fundCode(), ledger.bookBalance(bank.glAccountCode(), bank.fundCode()),
                checks.total(bank.id(), List.of(Check.Status.PREPARED, Check.Status.PARTLY_SIGNED, Check.Status.AVAILABLE,
                        Check.Status.CANCEL_PENDING)),
                checks.total(bank.id(), List.of(Check.Status.RELEASED, Check.Status.STALE_PENDING)));
    }

    /**
     * Released and available checks of a bank account for the bank's Positive Pay check (TOR 15.14), as a generic CSV
     * (account, check no, date, amount, payee). Each bank's own file format is CL-062.
     */
    @Transactional(readOnly = true)
    public String positivePay(UUID bankAccountId, LocalDate from, LocalDate to) {
        var bank = scope.bank(PREPARE, bankAccountId); // carries the full bank account number
        var sb = new StringBuilder("account_number,check_no,check_date,amount,payee\n");
        checks.search(null, bank.id(), from, to, PageRequest.of(0, 100_000)).stream()
                .filter(c -> c.getStatus() == Check.Status.AVAILABLE || c.getStatus() == Check.Status.RELEASED)
                .forEach(c -> sb.append(bank.accountNumber()).append(',').append(c.getCheckNo()).append(',').append(c.getCheckDate())
                        .append(',').append((c.getFcAmount() != null && bank.foreign() ? c.getFcAmount() : c.getAmount()).setScale(2).toPlainString()).append(',')
                        .append('"').append(c.getPayeeName().replace("\"", "\"\"")).append("\"\n"));
        audit.record(AuditEntry.of(MODULE, "checks", "POSITIVE_PAY_EXPORTED").object("BankAccount", bank.code()).build());
        return sb.toString();
    }

    // --- helpers ---

    private void history(Check c, Check.Status from, Check.Status to, String reason) {
        jdbc.sql("""
                INSERT INTO chk.check_status_history (check_id, from_status, to_status, changed_by, changed_at, reason)
                VALUES (:c, :f, :t, :by, :at, :r)""").param("c", c.getId())
                .param("f", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, from == null ? null : from.name()))
                .param("t", to.name())
                .param("by", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT,
                        ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId()))
                .param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC))
                .param("r", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, reason)).update();
    }

    private CheckView view(Check c) {
        var posted = c.getJournalId() == null ? null : posting.posted(List.of(c.getJournalId())).get(c.getJournalId());
        var bank = banks.find(bankPublicId(c)).orElseThrow();
        var dv = vouchers.find(dvPublicId(c)).orElseThrow();
        var actor = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        var signing = c.getStatus() == Check.Status.PREPARED || c.getStatus() == Check.Status.PARTLY_SIGNED
                ? workflow.openStep(SIGN_WORKFLOW, c.getPublicId().toString()) : java.util.Optional.<WorkflowApi.OpenStep>empty();
        return new CheckView(c.getPublicId(), c.getCheckNo(), bank.code(), dv.dvNo(), dv.publicId(), c.getPayeeName(), c.getAmount(),
                c.getCheckDate(), c.getStatus().name(), actor != null && actor == c.getPreparedBy(), c.getSigned1By() != null,
                c.getSigned2By() != null, c.getReleasedAt(), c.getReleasedTo(), c.getStatusReason(), c.getJournalId(), c.getPreparedAt(),
                c.getSigned2At() != null ? c.getSigned2At() : c.getSigned1At(), posted == null ? null : posted.journalNo(), posted == null ? null : posted.postedAt(),
                c.getCurrencyCode(), c.getFcAmount(), plain(c.getFxRate()), c.getRealizedFx(), c.getSigned3By() != null,
                signing.map(o -> levelOf(o.approverPermission(), o.stepNo())).orElse(null),
                signing.map(WorkflowApi.OpenStep::stepCount).orElse((int) java.util.stream.Stream.of(c.getSigned1By(), c.getSigned2By(), c.getSigned3By())
                        .filter(java.util.Objects::nonNull).count()));
    }

    private BookletView view(CheckBooklet b, String bankCode) {
        return new BookletView(b.getPublicId(), bankCode, b.getFirstNo(), b.getLastNo(), b.getNextNo(), b.getStatus());
    }

    private UUID bankPublicId(Check c) {
        return banks.findById(c.getBankAccountId()).orElseThrow().publicId();
    }

    private UUID dvPublicId(Check c) {
        return vouchers.findById(c.getDvId()).orElseThrow().publicId();
    }

    static BigDecimal plain(BigDecimal v) {
        if (v == null) {
            return null;
        }
        var s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        return reason.trim();
    }
}
