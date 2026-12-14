package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.ForeignExchangeApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The controls every check passes before it is drawn and before it is released (TOR 15.11, 15.13, 15.18), whatever path
 * draws it: one voucher, a batch, a manual check or a replacement.
 *
 * <ul>
 *   <li>15.18: a voucher another preparer has taken (reserved) cannot be prepared by someone else until released or
 *       expired; a voucher with an open manual check request is paid only through that request; a live check to the same
 *       payee for the same amount within {@value #DUPLICATE_KEY} days stops preparation until the preparer states why.</li>
 *   <li>15.11: where an approved assignment rule covers the voucher, the check is drawn on the rule's bank account only.</li>
 *   <li>15.13: the funds available on the bank account (book balance, which already counts every check drawn, less what
 *       is earmarked for transfers out awaiting approval and for open manual check requests) must cover the check. There
 *       is no override: no parameter, permission or role skips it. A refusal is logged in its own transaction (it
 *       survives the refusal), audited and listed on screen. At release the account must still not be overdrawn.</li>
 * </ul>
 */
@Service
class CheckControls {

    static final String DUPLICATE_KEY = "checks.duplicate-window-days";
    static final int DUPLICATE_DAYS = 30;
    private static final Logger LOG = LoggerFactory.getLogger(CheckControls.class);
    private static final ThreadLocal<Context> CONTEXT = new ThreadLocal<>();

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final LedgerApi ledger;
    private final ForeignExchangeApi fx;
    private final ConfigLookup config;
    private final CheckAssignmentRules rules;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate separate;
    @org.springframework.beans.factory.annotation.Autowired
    private FundsRefusalAudit refusalAudit;

    CheckControls(JdbcClient jdbc, BankAccountDirectory banks, LedgerApi ledger, ForeignExchangeApi fx, ConfigLookup config,
            CheckAssignmentRules rules, CurrentUser currentUser, UserDirectory users, AccessGuard access, BusinessClock clock, AuditTrail audit,
            PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.ledger = ledger;
        this.fx = fx;
        this.config = config;
        this.rules = rules;
        this.currentUser = currentUser;
        this.users = users;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
        this.separate = new TransactionTemplate(txm);
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * How the check being drawn on this thread came about: {@code origin} SINGLE, BATCH, MANUAL or REPLACEMENT, its batch
     * or manual request, and the preparer's reason for drawing a possible duplicate. Set by the batch and manual check
     * services around their call to {@link CheckService#prepare}; never a way around the funds check.
     */
    record Context(String origin, Long batchId, Long manualRequestId, String duplicateReason, String stage) {

        static Context single(String duplicateReason) {
            return new Context("SINGLE", null, null, duplicateReason, "PREPARE");
        }
    }

    static <T> T within(Context c, Supplier<T> body) {
        var before = CONTEXT.get();
        CONTEXT.set(c);
        try {
            return body.get();
        } finally {
            if (before == null) {
                CONTEXT.remove();
            } else {
                CONTEXT.set(before);
            }
        }
    }

    private static Context context() {
        var c = CONTEXT.get();
        return c == null ? Context.single(null) : c;
    }

    /** What the funds of a bank account come to now (TOR 15.13). Amounts in the account's currency. */
    record Funds(UUID bankAccountId, String bankAccount, String accountName, String fundCode, String currency, BigDecimal bookBalance,
            BigDecimal pendingTransfers, BigDecimal manualRequests, BigDecimal earmarked, BigDecimal available, BigDecimal unreleasedChecks,
            boolean sharedLedgerAccount) {
    }

    /** A check about to be drawn: the voucher (null for a replacement), the bank account and what it needs. */
    record Attempt(String stage, BankAccountDirectory.BankAccountRef bank, DisbursementApi.Payable dv, BigDecimal amount, BigDecimal foreignAmount,
            LocalDate checkDate, String documentRef, Long ownManualRequestId) {
    }

    // --- before drawing ---

    /** Runs every control on a check about to be drawn; throws (and logs a funds refusal) when one fails. */
    void beforeIssue(Attempt a) {
        var ctx = context();
        if (a.dv() != null) {
            reservedByOther(a.dv());
            if (!"MANUAL".equals(ctx.origin())) {
                var open = jdbc.sql("SELECT request_no FROM chk.manual_check_request WHERE dv_id = :dv AND status IN ('PENDING', 'APPROVED')")
                        .param("dv", a.dv().id()).query(String.class).optional();
                if (open.isPresent()) {
                    throw new Errors.Conflict("MANUAL_CHECK_REQUESTED", "Voucher " + a.dv().dvNo() + " is being paid by manual check request "
                            + open.get() + "; withdraw that request first");
                }
            }
            var rule = rules.resolve(a.dv(), a.checkDate());
            if (rule.isPresent() && rule.get().bankAccountId() != a.bank().id()) {
                var target = banks.findById(rule.get().bankAccountId()).map(BankAccountDirectory.BankAccountRef::code).orElse("?");
                throw new Errors.RuleViolation("RULE_ASSIGNS_OTHER_ACCOUNT", "Assignment rule \"" + rule.get().name() + "\" assigns the check of voucher "
                        + a.dv().dvNo() + " to bank account " + target + ", not " + a.bank().code());
            }
        }
        requireFunds(a);
        if (a.dv() != null) {
            duplicates(a, ctx);
        }
    }

    /** TOR 15.13: refuses (and logs) unless the funds available cover the check. No override exists. */
    void requireFunds(Attempt a) {
        var ctx = CONTEXT.get(); // a manual check being drawn is not counted against its own earmark
        var own = a.ownManualRequestId() != null ? a.ownManualRequestId() : ctx == null ? null : ctx.manualRequestId();
        var f = funds(a.bank(), own);
        var need = a.bank().foreign() && a.foreignAmount() != null ? a.foreignAmount() : a.amount();
        if (f.available().compareTo(need) >= 0) {
            return;
        }
        var cur = a.bank().foreign() ? a.bank().currency() + " " : "";
        var msg = "Bank account " + a.bank().code() + " has " + cur + money(f.available()) + " available (" + cur + money(f.bookBalance()) + " per books"
                + (f.earmarked().signum() == 0 ? "" : " less " + cur + money(f.earmarked()) + " earmarked for transfers and manual checks awaiting approval")
                + "); the check needs " + cur + money(need) + ". Checks cannot be issued without sufficient funds.";
        var e = new Errors.RuleViolation("INSUFFICIENT_FUNDS", msg);
        logRefusal(a, f, need, msg);
        throw e;
    }

    /** At release: the check was taken off the balance when drawn; the account must not be overdrawn now (TOR 15.13). */
    void beforeRelease(Check c) {
        var bank = banks.findById(c.getBankAccountId()).orElseThrow();
        var book = bookBalance(bank);
        if (book.signum() >= 0) {
            return;
        }
        var cur = bank.foreign() ? bank.currency() + " " : "";
        var msg = "Bank account " + bank.code() + " is overdrawn per books (" + cur + money(book) + "): check " + c.getCheckNo()
                + " cannot be released until the account is funded. Checks cannot be issued without sufficient funds.";
        var f = new Funds(bank.publicId(), bank.code(), bank.accountName(), bank.fundCode(), bank.foreign() ? bank.currency() : "PHP", book,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, book, BigDecimal.ZERO, false);
        logRefusal(new Attempt("RELEASE", bank, null, c.getAmount(), c.getFcAmount(), c.getCheckDate(), bank.code() + ":" + c.getCheckNo(), null), f,
                bank.foreign() && c.getFcAmount() != null ? c.getFcAmount() : c.getAmount(), msg);
        throw new Errors.RuleViolation("INSUFFICIENT_FUNDS", msg);
    }

    private void reservedByOther(DisbursementApi.Payable dv) {
        var me = currentUser.requireId();
        jdbc.sql("""
                SELECT reserved_by, expires_at FROM chk.voucher_reservation WHERE dv_id = :dv AND expires_at > :now AND reserved_by <> :me""")
                .param("dv", dv.id()).param("now", utc(clock.now())).param("me", me)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, LocalDateTime.class)}).optional().ifPresent(r -> {
                    throw new Errors.Conflict("VOUCHER_RESERVED", "Voucher " + dv.dvNo() + " is being prepared by " + name((Long) r[0]) + " (held until "
                            + ((LocalDateTime) r[1]).toInstant(ZoneOffset.UTC).atZone(BusinessClock.BUSINESS_ZONE).toLocalTime().withNano(0) + ")");
                });
    }

    private void duplicates(Attempt a, Context ctx) {
        var days = config.effective(DUPLICATE_KEY, clock.today()).map(v -> Integer.parseInt(v.value().trim())).orElse(DUPLICATE_DAYS);
        if (days <= 0) {
            return;
        }
        var date = a.checkDate() == null ? clock.today() : a.checkDate();
        var found = jdbc.sql("""
                SELECT CONCAT(b.code, ' ', c.check_no, ' of ', CONVERT(NVARCHAR(10), c.check_date, 23)) FROM chk.[check] c
                JOIN cash.bank_account b ON b.id = c.bank_account_id
                WHERE c.status NOT IN ('CANCELLED', 'STALE') AND c.dv_id <> :dv AND c.amount = :amt
                  AND UPPER(LTRIM(RTRIM(c.payee_name))) = :payee AND c.check_date BETWEEN :from AND :to""")
                .param("dv", a.dv().id()).param("amt", a.amount().setScale(4, RoundingMode.HALF_UP))
                .param("payee", a.dv().payeeName().trim().toUpperCase(Locale.ROOT)).param("from", date.minusDays(days)).param("to", date.plusDays(days))
                .query(String.class).list();
        if (found.isEmpty()) {
            return;
        }
        if (ctx.duplicateReason() == null || ctx.duplicateReason().isBlank()) {
            throw new Errors.Conflict("POSSIBLE_DUPLICATE", "A check to " + a.dv().payeeName() + " for " + money(a.amount()) + " already exists ("
                    + String.join(", ", found) + "). If this is a different payment, give the reason and prepare it again.");
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", "POSSIBLE_DUPLICATE_ACCEPTED").object("Voucher", a.dv().dvNo())
                .severity(AuditEntry.Severity.MEDIUM).reason(cut(ctx.duplicateReason().trim(), 1000)).after(Map.of("similar", String.join(", ", found))).build());
    }

    // --- after drawing ---

    /** Records how the check came about and frees the voucher's reservation. */
    void afterPrepare(Check check, Long dvId) {
        var ctx = context();
        var dv = dvId == null ? null : jdbc.sql("SELECT public_id FROM ap.disbursement_voucher WHERE id = :id").param("id", dvId).query(UUID.class).optional()
                .orElse(null);
        Long ruleId = null;
        if (dv != null && !"REPLACEMENT".equals(ctx.origin())) {
            ruleId = rules.resolveById(dvId, check.getCheckDate()).map(CheckAssignmentRules.Match::ruleId).orElse(null);
        }
        jdbc.sql("""
                INSERT INTO chk.check_origin (check_id, origin, batch_id, manual_request_id, rule_id, duplicate_reason)
                VALUES (:c, :o, :b, :m, :r, :d)""").param("c", check.getId()).param("o", ctx.origin()).param("b", ctx.batchId(), Types.BIGINT)
                .param("m", ctx.manualRequestId(), Types.BIGINT).param("r", ruleId, Types.BIGINT)
                .param("d", ctx.duplicateReason() == null || ctx.duplicateReason().isBlank() ? null : cut(ctx.duplicateReason().trim(), 1000), Types.NVARCHAR)
                .update();
        if (dvId != null) {
            jdbc.sql("DELETE FROM chk.voucher_reservation WHERE dv_id = :dv").param("dv", dvId).update();
        }
    }

    // --- funds ---

    /** The funds of a bank account now; {@code ownManualRequestId} is not counted against itself. */
    Funds funds(BankAccountDirectory.BankAccountRef bank, Long ownManualRequestId) {
        var book = bookBalance(bank);
        BigDecimal transfers = BigDecimal.ZERO;
        BigDecimal manual = BigDecimal.ZERO;
        if (!bank.foreign()) {
            transfers = jdbc.sql("""
                    SELECT COALESCE((SELECT SUM(amount) FROM cash.fund_transfer WHERE from_account_id = :a AND status = 'PENDING_APPROVAL'), 0)
                         + COALESCE((SELECT SUM(amount) FROM ar.remittance_transfer WHERE collecting_account_id = :a AND status = 'PENDING'), 0)""")
                    .param("a", bank.id()).query(BigDecimal.class).single();
        }
        manual = jdbc.sql("""
                SELECT COALESCE(SUM(amount), 0) FROM chk.manual_check_request
                WHERE bank_account_id = :a AND status IN ('PENDING', 'APPROVED') AND (:own IS NULL OR id <> :own)""")
                .param("a", bank.id()).param("own", ownManualRequestId, Types.BIGINT).query(BigDecimal.class).single();
        if (bank.foreign()) {
            manual = BigDecimal.ZERO; // manual requests are counted in pesos; a foreign account's checks are in its currency
        }
        var earmarked = transfers.add(manual);
        var unreleased = jdbc.sql("""
                SELECT COALESCE(SUM(CASE WHEN :f = 1 AND fc_amount IS NOT NULL THEN fc_amount ELSE amount END), 0) FROM chk.[check]
                WHERE bank_account_id = :a AND status IN ('PREPARED', 'PARTLY_SIGNED', 'AVAILABLE', 'CANCEL_PENDING')""")
                .param("a", bank.id()).param("f", bank.foreign() ? 1 : 0).query(BigDecimal.class).single();
        var shared = jdbc.sql("""
                SELECT COUNT(*) FROM cash.bank_account WHERE gl_account_code = :gl AND fund_code = :f AND status = 'ACTIVE' AND id <> :a""")
                .param("gl", bank.glAccountCode()).param("f", bank.fundCode()).param("a", bank.id()).query(Long.class).optional().orElse(0L) > 0;
        return new Funds(bank.publicId(), bank.code(), bank.accountName(), bank.fundCode(), bank.foreign() ? bank.currency() : "PHP", two(book),
                two(transfers), two(manual), two(earmarked), two(book.subtract(earmarked)), two(unreleased), shared);
    }

    private BigDecimal bookBalance(BankAccountDirectory.BankAccountRef bank) {
        return bank.foreign() ? fx.carrying(bank.glAccountCode(), bank.fundCode(), null, null, bank.currency()).foreign()
                : ledger.bookBalance(bank.glAccountCode(), bank.fundCode());
    }

    /** Funds of every open bank account (or one), for the screen. */
    @Transactional(readOnly = true)
    public List<Funds> fundsView(UUID bankAccountId) {
        var visible = access.requireAny(CheckService.READ);
        if (bankAccountId != null) {
            banks.find(bankAccountId).filter(b -> visible.allows(b.orgUnitId(), b.fundCode()))
                    .orElseThrow(() -> new Errors.NotFound("Bank account")); // Inc 164
        }
        var out = new ArrayList<Funds>();
        for (var b : banks.all()) {
            if (!b.active() || (bankAccountId != null && !bankAccountId.equals(b.publicId())) || !visible.allows(b.orgUnitId(), b.fundCode())) {
                continue;
            }
            out.add(funds(b, null));
        }
        return out;
    }

    record Refusal(UUID id, Instant occurredAt, String stage, String bankAccount, String fundCode, String documentRef, String currency,
            BigDecimal amount, BigDecimal bookBalance, BigDecimal earmarked, BigDecimal available, String user, String message) {
    }

    /** Refusals for insufficient funds in a period, newest first (TOR 15.13). */
    @Transactional(readOnly = true)
    public List<Refusal> refusals(LocalDate from, LocalDate to, UUID bankAccountId) {
        var inScope = BankAccountDirectory.inScope(access.requireAny(CheckService.READ), "r.bank_account_id", "fr"); // Inc 164
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        return jdbc.sql("""
                SELECT r.public_id, r.occurred_at, r.stage, b.code, r.fund_code, r.document_ref, r.currency_code, r.amount, r.book_balance, r.earmarked,
                       r.available, r.user_id, r.message
                FROM chk.funds_refusal r JOIN cash.bank_account b ON b.id = r.bank_account_id
                WHERE r.occurred_at >= :f AND r.occurred_at < :t AND (:b IS NULL OR r.bank_account_id = :b) AND\s""" + inScope.sql()
                + " ORDER BY r.occurred_at DESC, r.id DESC").params(inScope.params()).param("f", f.atStartOfDay()).param("t", t.plusDays(1).atStartOfDay())
                .param("b", bank, Types.BIGINT)
                .query((rs, n) -> new Refusal(rs.getObject(1, UUID.class), rs.getObject(2, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), two(rs.getBigDecimal(8)), two(rs.getBigDecimal(9)),
                        two(rs.getBigDecimal(10)), two(rs.getBigDecimal(11)), name(rs.getObject(12, Long.class)), rs.getString(13))).list();
    }

    /** Writes the refusal in a transaction of its own (so it is kept though the attempt is rolled back); never throws. */
    private void logRefusal(Attempt a, Funds f, BigDecimal need, String msg) {
        var user = RequestContext.current().actorUserId();
        var refusalId = UUID.randomUUID();
        boolean kept = false;
        try {
            separate.executeWithoutResult(s -> {
                jdbc.sql("""
                        INSERT INTO chk.funds_refusal (public_id, occurred_at, stage, bank_account_id, fund_code, dv_id, document_ref, currency_code, amount,
                            book_balance, earmarked, available, user_id, message)
                        VALUES (:id, :at, :st, :b, :f, :dv, :ref, :cur, :amt, :book, :ear, :av, :u, :m)""")
                        .param("id", refusalId).param("at", utc(clock.now())).param("st", stage(a)).param("b", a.bank().id())
                        .param("f", a.bank().fundCode()).param("dv", a.dv() == null ? null : a.dv().id(), Types.BIGINT)
                        .param("ref", cut(a.documentRef() != null ? a.documentRef() : a.dv() != null ? a.dv().dvNo() : null, 100), Types.NVARCHAR)
                        .param("cur", f.currency()).param("amt", need).param("book", f.bookBalance()).param("ear", f.earmarked())
                        .param("av", f.available()).param("u", user, Types.BIGINT).param("m", cut(msg, 1000)).update();
            });
            kept = true;
        } catch (RuntimeException failure) {
            LOG.error("Could not record the funds refusal on {}", a.bank().code(), failure);
        }
        var marked = kept ? refusalId : null;
        var entry = FundsRefusalAudit.entry(a.bank().code(), a.dv() == null ? a.documentRef() : a.dv().dvNo(), msg, refusalId, null);
        // The audit too in a transaction of its own (marking the kept refusal audited), so it outlives the refused attempt's
        // rollback. If the attempt's own transaction already holds the audit chain (e.g. the approval was audited first),
        // waiting for it would deadlock: then it is written as soon as the attempt's transaction ends, committed or rolled
        // back. Should the server stop before that, the refusal audit sweep writes it from the kept refusal.
        try {
            refusalAudit.write(marked, entry, true, false);
        } catch (RuntimeException chainHeld) {
            if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                LOG.error("Could not audit the funds refusal {} on {} (the sweep will)", refusalId, a.bank().code(), chainHeld);
                return;
            }
            var context = RequestContext.current();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    var previous = RequestContext.current();
                    RequestContext.set(context);
                    try {
                        refusalAudit.write(marked, entry, false, false);
                    } catch (RuntimeException failure) {
                        LOG.error("Could not audit the funds refusal {} on {} (the sweep will)", refusalId, a.bank().code(), failure);
                    } finally {
                        RequestContext.set(previous);
                    }
                }
            });
        }
    }

    private static String stage(Attempt a) {
        var ctx = CONTEXT.get();
        if ("PREPARE".equals(a.stage()) && ctx != null && ctx.stage() != null) {
            return ctx.stage();
        }
        return a.stage();
    }

    // --- helpers ---

    private String name(Long id) {
        return id == null ? "the nightly job" : users.find(id).map(UserDirectory.UserRef::displayName).orElse("user " + id);
    }

    static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    static Timestamp ts(Instant i) {
        return Timestamp.from(i);
    }

    static BigDecimal two(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    static String money(BigDecimal v) {
        return String.format(Locale.ENGLISH, "%,.2f", v);
    }

    static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
