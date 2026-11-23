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

    CheckService(CheckRepository checks, CheckBookletRepository booklets, DisbursementApi vouchers, BankAccountDirectory banks,
            LedgerApi ledger, PostingApi posting, AccountDetermination rules, OrgDirectory org, ConfigLookup config,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            JdbcClient jdbc) {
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
            String releasedTo, String statusReason, UUID journalId) {
    }

    record CashPosition(String bankAccountCode, String fundCode, BigDecimal bookBalance, BigDecimal unreleased,
            BigDecimal releasedOutstanding) {
    }

    // --- booklets ---

    @Transactional
    public BookletView registerBooklet(UUID bankAccountId, long firstNo, long lastNo, int digits) {
        access.require(PREPARE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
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
        access.require(READ);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        return booklets.findByBankAccountIdOrderByFirstNoAsc(bank.id()).stream().map(b -> view(b, bank.code())).toList();
    }

    // --- preparation ---

    @Transactional
    public CheckView prepare(UUID dvId, UUID bankAccountId, LocalDate checkDate) {
        access.require(PREPARE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        if (!bank.active()) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + bank.code() + " is closed");
        }
        var active = booklets.lockActive(bank.id()); // serializes preparation on this bank account
        var dv = vouchers.find(dvId).orElseThrow(() -> new Errors.NotFound("Voucher"));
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
        // TOR 15.13: hard stop, no override. The book balance already reflects every check prepared before this one.
        var balance = ledger.bookBalance(bank.glAccountCode(), bank.fundCode());
        if (balance.compareTo(dv.netAmount()) < 0) {
            throw new Errors.RuleViolation("INSUFFICIENT_FUNDS", "Bank account " + bank.code() + " has " + balance.toPlainString()
                    + "; the check needs " + dv.netAmount().toPlainString() + ". Checks cannot be issued without sufficient funds.");
        }
        if (active.isEmpty()) {
            throw new Errors.RuleViolation("NO_CHECK_BOOKLET", "Register a check booklet for bank account " + bank.code());
        }
        var booklet = active.get(0);
        var number = booklet.take();
        vouchers.claimPayment(dv.publicId(), "CHECK", bank.code() + ":" + number);
        var date = checkDate == null ? clock.today() : checkDate;
        var unit = org.unit(bank.orgUnitId()).orElseThrow().publicId();
        var dvUnit = org.unit(dv.orgUnitId()).orElseThrow().publicId();
        var text = "Check " + number + " (" + bank.code() + ") for DV " + dv.dvNo() + " · " + dv.payeeName();
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "CHECK", bank.code() + ":" + number, "PREPARED",
                "check:" + bank.code() + ":" + number, date, date, false, text, List.of(
                        new PostingApi.Line(dv.payableAccount(), dv.fundCode(), dvUnit, dv.netAmount(), null, text, "SUPPLIER", dv.supplierCode()),
                        new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, null, dv.netAmount(), text, null, null))));
        var check = checks.save(new Check(number, bank.id(), booklet.getId(), dv.id(), dv.payeeName(), dv.netAmount(), date,
                currentUser.requireId(), clock.now(), posted.journalId()));
        history(check, null, Check.Status.PREPARED, null);
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_PREPARED").object("Check", bank.code() + ":" + number)
                .transactionRef(dv.dvNo()).after(Map.of("amount", dv.netAmount().toPlainString(), "payee", dv.payeeName())).build());
        return view(check);
    }

    /**
     * Prepares checks for several approved vouchers on one bank account in one go (MP-6.2-04), in the order given and
     * with consecutive numbers from the booklet. All or nothing: if one voucher cannot be paid, no check is prepared.
     */
    @Transactional
    public List<CheckView> prepareBatch(List<UUID> dvIds, UUID bankAccountId, LocalDate checkDate) {
        access.require(PREPARE);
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

    @Transactional
    public CheckView sign(UUID checkId, int level) {
        access.require(level == 1 ? "chk:check:sign1" : "chk:check:sign2");
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        var before = c.getStatus();
        c.sign(level, currentUser.requireId(), clock.now());
        history(c, before, c.getStatus(), level == 1 ? "countersigned" : "principal signature");
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_SIGNED").object("Check", c.getCheckNo())
                .after(Map.of("level", level, "status", c.getStatus().name())).build());
        return view(c);
    }

    @Transactional
    public CheckView release(UUID checkId, String releasedTo) {
        access.require("chk:check:release");
        if (releasedTo == null || releasedTo.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Record who received the check");
        }
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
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
        access.require(PREPARE);
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        var before = c.cancelRequested(requireReason(reason));
        history(c, before, Check.Status.CANCEL_PENDING, reason);
        workflow.start(new WorkflowApi.StartRequest(CANCEL_WORKFLOW, c.getPublicId().toString(), "Cancel check " + c.getCheckNo()
                + " · " + c.getPayeeName(), c.getAmount(), "PHP", null, null, Set.of()));
        return view(c);
    }

    /**
     * A released check reported lost by the payee: after the bank confirms the stop-payment order, it is taken off the bank
     * balance through the same approval as a stale check, whatever its age, so a replacement can be issued.
     */
    @Transactional
    public CheckView requestLost(UUID checkId, String reason) {
        access.require(PREPARE);
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        var why = "Lost (stop-payment order): " + requireReason(reason);
        c.staleRequested(why);
        history(c, Check.Status.RELEASED, Check.Status.STALE_PENDING, why);
        workflow.start(new WorkflowApi.StartRequest(STALE_WORKFLOW, c.getPublicId().toString(), "Lost check " + c.getCheckNo()
                + " · " + c.getPayeeName(), c.getAmount(), "PHP", null, null, Set.of()));
        return view(c);
    }

    /**
     * A replacement for a stale or lost check: a new check from the same bank account to the same payee for the same
     * amount and voucher, paying the stale-checks liability the old check went to (Dr {@code CHECK/STALE} / Cr bank). It
     * is signed and released like any check.
     */
    @Transactional
    public CheckView replace(UUID checkId, LocalDate checkDate, String reason) {
        access.require(PREPARE);
        var old = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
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
        var balance = ledger.bookBalance(bank.glAccountCode(), bank.fundCode());
        if (balance.compareTo(old.getAmount()) < 0) {
            throw new Errors.RuleViolation("INSUFFICIENT_FUNDS", "Bank account " + bank.code() + " has " + balance.toPlainString()
                    + "; the replacement needs " + old.getAmount().toPlainString());
        }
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
                        new PostingApi.Line(rules.account(EVENT, "STALE", bank.fundCode(), null, date), bank.fundCode(), unit, old.getAmount(), null, text, null, null),
                        new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, null, old.getAmount(), text, null, null))));
        var check = checks.save(new Check(number, bank.id(), booklet.getId(), old.getDvId(), old.getPayeeName(), old.getAmount(), date,
                currentUser.requireId(), clock.now(), posted.journalId()));
        history(check, null, Check.Status.PREPARED, "replaces check " + old.getCheckNo() + ": " + why);
        jdbc.sql("""
                INSERT INTO chk.check_replacement (old_check_id, new_check_id, reason, replaced_by, replaced_at)
                VALUES (:o, :n, :r, :by, :at)""").param("o", old.getId()).param("n", check.getId()).param("r", why).param("by", currentUser.requireId())
                .param("at", java.sql.Timestamp.from(clock.now())).update();
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_REPLACED").object("Check", bank.code() + ":" + old.getCheckNo())
                .after(Map.of("replacement", number, "amount", old.getAmount().toPlainString())).reason(why).build());
        return view(check);
    }

    @Transactional
    public CheckView requestStale(UUID checkId, String reason) {
        access.require(PREPARE);
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        var days = config.effective(STALE_KEY, clock.today()).map(v -> Integer.parseInt(v.value().trim()))
                .orElseThrow(() -> new Errors.RuleViolation("STALE_PERIOD_NOT_CONFIGURED", "Approve " + STALE_KEY + " first"));
        if (c.getCheckDate().plusDays(days).isAfter(clock.today())) {
            throw new Errors.RuleViolation("NOT_STALE_YET", "Check " + c.getCheckNo() + " becomes stale after "
                    + c.getCheckDate().plusDays(days));
        }
        c.staleRequested(requireReason(reason));
        history(c, Check.Status.RELEASED, Check.Status.STALE_PENDING, reason);
        workflow.start(new WorkflowApi.StartRequest(STALE_WORKFLOW, c.getPublicId().toString(), "Stale check " + c.getCheckNo()
                + " · " + c.getPayeeName(), c.getAmount(), "PHP", null, null, Set.of()));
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
            c.moveTo(back);
            return;
        }
        if (stale) {
            // TOR 15.8: the stale check's amount returns to the bank balance against the stale-checks liability.
            var unit = org.unit(bank.orgUnitId()).orElseThrow().publicId();
            var text = "Stale check " + c.getCheckNo() + " (" + bank.code() + ") · " + c.getPayeeName();
            var posted = posting.post(new PostingApi.PostingRequest(MODULE, "CHECK", bank.code() + ":" + c.getCheckNo(), "STALE",
                    "check-stale:" + c.getPublicId(), clock.today(), clock.today(), false, text, List.of(
                            new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, c.getAmount(), null, text, null, null),
                            new PostingApi.Line(rules.account(EVENT, "STALE", bank.fundCode(), null, clock.today()), bank.fundCode(), unit,
                                    null, c.getAmount(), text, null, null))));
            c.stale(posted.journalId());
            history(c, Check.Status.STALE_PENDING, Check.Status.STALE, e.reason());
        } else {
            var reversal = posting.reverse(c.getJournalId(), clock.today(), "Check " + c.getCheckNo() + " cancelled: "
                    + c.getStatusReason(), MODULE);
            c.cancelled(reversal.journalId());
            vouchers.releasePayment(dvPublicId(c), bank.code() + ":" + c.getCheckNo());
            history(c, Check.Status.CANCEL_PENDING, Check.Status.CANCELLED, c.getStatusReason());
        }
        audit.record(AuditEntry.of(MODULE, "checks", "CHECK_" + c.getStatus().name()).object("Check", c.getCheckNo())
                .severity(AuditEntry.Severity.HIGH).reason(c.getStatusReason()).build());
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
        access.require(READ);
        Check.Status s = status == null || status.isBlank() ? null : Check.Status.valueOf(status);
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        return checks.search(s, bank, from == null ? LocalDate.of(2000, 1, 1) : from, to == null ? LocalDate.of(2200, 12, 31) : to,
                PageRequest.of(0, 1000)).stream().map(this::view).toList();
    }

    /** Cash position of a bank account (TOR 15.3, 15.6): book balance, checks not yet released, released not yet stale. */
    @Transactional(readOnly = true)
    public CashPosition position(UUID bankAccountId) {
        access.require(READ);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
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
        access.require(PREPARE); // carries the full bank account number
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        var sb = new StringBuilder("account_number,check_no,check_date,amount,payee\n");
        checks.search(null, bank.id(), from, to, PageRequest.of(0, 100_000)).stream()
                .filter(c -> c.getStatus() == Check.Status.AVAILABLE || c.getStatus() == Check.Status.RELEASED)
                .forEach(c -> sb.append(bank.accountNumber()).append(',').append(c.getCheckNo()).append(',').append(c.getCheckDate())
                        .append(',').append(c.getAmount().setScale(2).toPlainString()).append(',')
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
                .param("at", java.sql.Timestamp.from(clock.now()))
                .param("r", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, reason)).update();
    }

    private CheckView view(Check c) {
        var bank = banks.find(bankPublicId(c)).orElseThrow();
        var dv = vouchers.find(dvPublicId(c)).orElseThrow();
        var actor = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        return new CheckView(c.getPublicId(), c.getCheckNo(), bank.code(), dv.dvNo(), dv.publicId(), c.getPayeeName(), c.getAmount(),
                c.getCheckDate(), c.getStatus().name(), actor != null && actor == c.getPreparedBy(), c.getSigned1By() != null,
                c.getSigned2By() != null, c.getReleasedAt(), c.getReleasedTo(), c.getStatusReason(), c.getJournalId());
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

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        return reason.trim();
    }
}
