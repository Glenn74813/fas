package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Check preparation by batch (TOR 15.19) and by several preparers at once (TOR 15.18).
 *
 * <p>The preparer filters the approved, unpaid vouchers (fund, bank account, payee, dates, amounts), sees each one's bank
 * account as the assignment rules give it (TOR 15.11), the totals per bank account against the funds available, and
 * who else is working on which voucher. Selected vouchers can be taken (reserved) for {@value #RESERVATION_KEY} minutes
 * so that another preparer cannot prepare them meanwhile. Preparing the batch draws one check per voucher, grouped by
 * bank account with consecutive numbers from each account's booklet, all or nothing: one voucher that cannot be paid
 * (funds, duplicate, someone else's reservation, a check already drawn) stops the whole batch and uses no number. The
 * request carries the preparer's key: sending it again (a double click, a retry after a lost connection) returns the
 * batch already prepared instead of a second set of checks.
 */
@Service
class CheckBatches {

    static final String RESERVATION_KEY = "checks.reservation-minutes";
    static final int RESERVATION_MINUTES = 30;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,100}");

    private final JdbcClient jdbc;
    private final CheckService checks;
    private final CheckControls controls;
    private final CheckAssignmentRules rules;
    private final DisbursementApi vouchers;
    private final BankAccountDirectory banks;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final CheckScope scope; // Inc 164

    CheckBatches(JdbcClient jdbc, CheckService checks, CheckControls controls, CheckAssignmentRules rules, DisbursementApi vouchers,
            BankAccountDirectory banks, ConfigLookup config, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock,
            AuditTrail audit, CheckScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.checks = checks;
        this.controls = controls;
        this.rules = rules;
        this.vouchers = vouchers;
        this.banks = banks;
        this.config = config;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    // --- selection ---

    record Filter(String fundCode, UUID bankAccountId, String payee, LocalDate from, LocalDate to, BigDecimal minAmount, BigDecimal maxAmount) {
    }

    record Candidate(UUID dvId, String dvNo, LocalDate dvDate, String payee, String particulars, String fundCode, BigDecimal amount, String currency,
            BigDecimal foreignAmount, String bankAccount, UUID bankAccountId, String bankAccountName, String ruleName, String reservedBy,
            Instant reservedUntil, boolean reservedByMe, String manualRequest) {
    }

    /** Per bank account: the vouchers listed, their total and the funds available. */
    record AccountTotal(String bankAccount, String bankAccountName, int count, BigDecimal total, BigDecimal available, boolean shortfall) {
    }

    record Candidates(List<Candidate> vouchers, List<AccountTotal> totals, int count, BigDecimal total, int unassigned) {
    }

    @Transactional(readOnly = true)
    public Candidates candidates(Filter f) {
        var visible = access.requireAny(CheckService.PREPARE);
        var me = currentUser.requireId();
        var date = clock.today();
        var bankFilter = f.bankAccountId() == null ? null : scope.bank(CheckService.PREPARE, f.bankAccountId());
        var reservations = new LinkedHashMap<Long, Object[]>();
        jdbc.sql("SELECT dv_id, reserved_by, expires_at FROM chk.voucher_reservation WHERE expires_at > :now").param("now", CheckControls.utc(clock.now()))
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDateTime.class)}).list()
                .forEach(r -> reservations.put((Long) r[0], r));
        var manual = new LinkedHashMap<Long, String>();
        jdbc.sql("SELECT dv_id, request_no FROM chk.manual_check_request WHERE status IN ('PENDING', 'APPROVED')")
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).list().forEach(r -> manual.put((Long) r[0], (String) r[1]));
        var payee = f.payee() == null || f.payee().isBlank() ? null : f.payee().trim().toLowerCase(Locale.ROOT);
        var out = new ArrayList<Candidate>();
        for (var dv : vouchers.approvedUnpaid(CheckAssignmentRules.trim(f.fundCode()))) {
            if (dv.paymentMethod() != null || payee != null && !dv.payeeName().toLowerCase(Locale.ROOT).contains(payee)
                    || f.from() != null && dv.dvDate().isBefore(f.from()) || f.to() != null && dv.dvDate().isAfter(f.to())
                    || f.minAmount() != null && dv.netAmount().compareTo(f.minAmount()) < 0
                    || f.maxAmount() != null && dv.netAmount().compareTo(f.maxAmount()) > 0) {
                continue;
            }
            var rule = rules.resolve(dv, date);
            var bank = rule.flatMap(m -> banks.findById(m.bankAccountId())).orElse(null);
            if (bankFilter != null && (bank == null ? !dv.fundCode().equals(bankFilter.fundCode()) : bank.id() != bankFilter.id())) {
                continue;
            }
            // Inc 164: by the assigned account's office and fund, else the voucher's
            if (bank != null ? !visible.allows(bank.orgUnitId(), bank.fundCode()) : !visible.allows(dv.orgUnitId(), dv.fundCode())) {
                continue;
            }
            var res = reservations.get(dv.id());
            out.add(new Candidate(dv.publicId(), dv.dvNo(), dv.dvDate(), dv.payeeName(), dv.particulars(), dv.fundCode(), CheckControls.two(dv.netAmount()),
                    dv.currency(), dv.foreignNet(), bank == null ? null : bank.code(), bank == null ? null : bank.publicId(),
                    bank == null ? null : bank.accountName(), rule.map(CheckAssignmentRules.Match::name).orElse(null),
                    res == null ? null : name((Long) res[1]), res == null ? null : ((LocalDateTime) res[2]).toInstant(ZoneOffset.UTC),
                    res != null && (Long) res[1] == me, manual.get(dv.id())));
        }
        var totals = new LinkedHashMap<String, Object[]>();
        for (var c : out) {
            if (c.bankAccount() == null) {
                continue;
            }
            totals.computeIfAbsent(c.bankAccount(), k -> new Object[] {c.bankAccountId(), c.bankAccountName(), 0, BigDecimal.ZERO});
            var t = totals.get(c.bankAccount());
            t[2] = (int) t[2] + 1;
            t[3] = ((BigDecimal) t[3]).add(c.amount());
        }
        var accountTotals = new ArrayList<AccountTotal>();
        totals.forEach((code, t) -> {
            var bank = banks.find((UUID) t[0]).orElseThrow();
            var funds = controls.funds(bank, null);
            accountTotals.add(new AccountTotal(code, (String) t[1], (int) t[2], CheckControls.two((BigDecimal) t[3]), funds.available(),
                    bank.foreign() ? false : funds.available().compareTo((BigDecimal) t[3]) < 0));
        });
        var total = out.stream().map(Candidate::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Candidates(out, accountTotals, out.size(), CheckControls.two(total), (int) out.stream().filter(c -> c.bankAccount() == null).count());
    }

    // --- reservations (TOR 15.18) ---

    record Reservation(List<String> reserved, List<String> heldByOthers, Instant until) {
    }

    /** Takes the vouchers for this preparer; those another preparer holds are listed and left alone. */
    @Transactional
    public Reservation reserve(List<UUID> dvIds) {
        access.requireAny(CheckService.PREPARE);
        var me = currentUser.requireId();
        var now = clock.now();
        var minutes = config.effective(RESERVATION_KEY, clock.today()).map(v -> Integer.parseInt(v.value().trim())).orElse(RESERVATION_MINUTES);
        var until = now.plusSeconds(60L * Math.max(1, minutes));
        var reserved = new ArrayList<String>();
        var others = new ArrayList<String>();
        for (var id : distinct(dvIds)) {
            var dv = vouchers.find(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
            access.requireRecord(CheckService.PREPARE, dv.orgUnitId(), dv.fundCode(), "Voucher");
            // the row is locked while it is checked and taken, so two preparers cannot both take it
            var holder = jdbc.sql("SELECT reserved_by, expires_at FROM chk.voucher_reservation WITH (UPDLOCK, HOLDLOCK) WHERE dv_id = :dv")
                    .param("dv", dv.id()).query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, LocalDateTime.class)}).optional();
            if (holder.isPresent() && (Long) holder.get()[0] != me && ((LocalDateTime) holder.get()[1]).isAfter(CheckControls.utc(now))) {
                others.add(dv.dvNo() + " (" + name((Long) holder.get()[0]) + ")");
                continue;
            }
            if (holder.isPresent()) {
                jdbc.sql("UPDATE chk.voucher_reservation SET reserved_by = :me, reserved_at = :at, expires_at = :until WHERE dv_id = :dv").param("me", me)
                        .param("at", CheckControls.utc(now)).param("until", CheckControls.utc(until)).param("dv", dv.id()).update();
            } else {
                jdbc.sql("INSERT INTO chk.voucher_reservation (dv_id, reserved_by, reserved_at, expires_at) VALUES (:dv, :me, :at, :until)")
                        .param("dv", dv.id()).param("me", me).param("at", CheckControls.utc(now)).param("until", CheckControls.utc(until)).update();
            }
            reserved.add(dv.dvNo());
        }
        if (!reserved.isEmpty()) {
            audit.record(AuditEntry.of(CheckService.MODULE, "checks", "VOUCHERS_RESERVED").object("Vouchers", String.join(", ", reserved)).build());
        }
        return new Reservation(reserved, others, until);
    }

    /** Lets go of this preparer's reservations of the vouchers. */
    @Transactional
    public int release(List<UUID> dvIds) {
        access.requireAny(CheckService.PREPARE); // only the caller's own reservations are let go
        var me = currentUser.requireId();
        var n = 0;
        for (var id : distinct(dvIds)) {
            var dv = vouchers.find(id).orElse(null);
            if (dv != null) {
                n += jdbc.sql("DELETE FROM chk.voucher_reservation WHERE dv_id = :dv AND reserved_by = :me").param("dv", dv.id()).param("me", me).update();
            }
        }
        return n;
    }

    // --- preparation ---

    /**
     * @param bankAccountId the account for vouchers no assignment rule covers (all of the voucher's fund); vouchers a rule
     *                      covers go to the rule's account
     * @param requestKey    the preparer's key for this request (8-100 letters, digits, . _ : -): a repeat returns the batch
     * @param duplicateReason why checks to the same payee for the same amount are wanted, if the preparer was warned
     */
    record BatchRequest(List<UUID> dvIds, UUID bankAccountId, LocalDate checkDate, String requestKey, String selection, String duplicateReason) {
    }

    record BatchCheck(UUID checkId, String checkNo, String bankAccount, String dvNo, String payee, BigDecimal amount, String status) {
    }

    record BatchView(UUID id, String batchNo, LocalDate checkDate, String selection, int checkCount, BigDecimal totalAmount, String preparedBy,
            Instant preparedAt, boolean replayed, List<BatchCheck> checks) {
    }

    @Transactional
    public BatchView prepare(BatchRequest in) {
        access.requireAny(CheckService.PREPARE); // each check's bank account is checked by checks.prepare
        var me = currentUser.requireId();
        if (in.requestKey() == null || !KEY.matcher(in.requestKey()).matches()) {
            throw new Errors.RuleViolation("REQUEST_KEY_REQUIRED", "The request needs its key (8-100 letters, digits, '.', '_', ':' or '-')");
        }
        var existing = jdbc.sql("SELECT public_id FROM chk.check_batch WHERE prepared_by = :me AND request_key = :k").param("me", me)
                .param("k", in.requestKey()).query(UUID.class).optional();
        if (existing.isPresent()) {
            return view(existing.get(), true, DataScope.all());
        }
        if (in.dvIds() == null || in.dvIds().isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the vouchers to pay");
        }
        if (new HashSet<>(in.dvIds()).size() != in.dvIds().size()) {
            throw new Errors.RuleViolation("DUPLICATE_VOUCHER", "A voucher is listed twice");
        }
        var date = in.checkDate() == null ? clock.today() : in.checkDate();
        var chosen = in.bankAccountId() == null ? null : banks.find(in.bankAccountId()).orElseThrow(() -> new Errors.NotFound("Bank account"));
        // group by bank account (rule, else the account chosen), keeping the order given within each account
        var byAccount = new LinkedHashMap<Long, List<DisbursementApi.Payable>>();
        for (var id : in.dvIds()) {
            var dv = vouchers.find(id).orElseThrow(() -> new Errors.NotFound("Voucher"));
            var rule = rules.resolve(dv, date);
            long account;
            if (rule.isPresent()) {
                account = rule.get().bankAccountId();
            } else if (chosen != null) {
                account = chosen.id();
            } else {
                throw new Errors.RuleViolation("BANK_ACCOUNT_REQUIRED", "No assignment rule covers voucher " + dv.dvNo() + ": choose the bank account for it");
            }
            byAccount.computeIfAbsent(account, k -> new ArrayList<>()).add(dv);
        }
        var batchId = UUID.randomUUID();
        var no = String.format("CB-%d-%05d", clock.today().getYear(), jdbc.sql("SELECT NEXT VALUE FOR chk.check_batch_seq").query(Long.class).single());
        try {
            jdbc.sql("""
                    INSERT INTO chk.check_batch (public_id, batch_no, request_key, check_date, selection, check_count, total_amount, prepared_by, prepared_at)
                    VALUES (:id, :no, :k, :d, :sel, 0, 0, :by, :at)""").param("id", batchId).param("no", no).param("k", in.requestKey()).param("d", date)
                    .param("sel", CheckControls.cut(in.selection(), 2000), Types.NVARCHAR).param("by", me).param("at", CheckControls.utc(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("BATCH_IN_PROGRESS", "This batch was already sent and is being prepared; refresh to see it");
        }
        var internalId = jdbc.sql("SELECT id FROM chk.check_batch WHERE public_id = :id").param("id", batchId).query(Long.class).single();
        var count = 0;
        var total = BigDecimal.ZERO;
        var ordered = new ArrayList<Map.Entry<Long, List<DisbursementApi.Payable>>>(byAccount.entrySet());
        ordered.sort((a, b) -> code(a.getKey()).compareTo(code(b.getKey())));
        for (var e : ordered) {
            var bank = banks.findById(e.getKey()).orElseThrow();
            for (var dv : e.getValue()) {
                var check = CheckControls.within(new CheckControls.Context("BATCH", internalId, null, in.duplicateReason(), "BATCH"),
                        () -> checks.prepare(dv.publicId(), bank.publicId(), date));
                count++;
                total = total.add(check.amount());
            }
        }
        jdbc.sql("UPDATE chk.check_batch SET check_count = :c, total_amount = :t WHERE id = :id").param("c", count).param("t", total).param("id", internalId)
                .update();
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", "CHECK_BATCH_PREPARED").object("CheckBatch", no)
                .after(Map.of("checks", count, "total", total.toPlainString(), "accounts", ordered.size())).build());
        return view(batchId, false, DataScope.all());
    }

    /**
     * One voucher's check on the bank account the assignment rules give it (TOR 15.11), or on {@code bankAccountId} where
     * no rule covers it; {@code duplicateReason} when the preparer was warned of a possible duplicate (TOR 15.18).
     */
    @Transactional
    public CheckService.CheckView prepareOne(UUID dvId, UUID bankAccountId, LocalDate checkDate, String duplicateReason) {
        access.requireAny(CheckService.PREPARE); // checks.prepare checks the bank account's office
        var dv = vouchers.find(dvId).orElseThrow(() -> new Errors.NotFound("Voucher"));
        var date = checkDate == null ? clock.today() : checkDate;
        var bank = rules.resolve(dv, date).map(m -> banks.findById(m.bankAccountId()).orElseThrow().publicId()).orElse(bankAccountId);
        if (bank == null) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_REQUIRED", "No assignment rule covers voucher " + dv.dvNo() + ": choose the bank account");
        }
        return CheckControls.within(CheckControls.Context.single(duplicateReason), () -> checks.prepare(dv.publicId(), bank, date));
    }

    @Transactional(readOnly = true)
    public List<BatchView> batches(LocalDate from, LocalDate to) {
        var visible = access.requireAny(CheckService.READ);
        // Inc 164: a batch has no bank account; a branch user sees the batches with a check of theirs
        var inScope = CheckScope.filter(visible, "c.bank_account_id", "cb");
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        return jdbc.sql("SELECT b.public_id FROM chk.check_batch b WHERE b.prepared_at >= :f AND b.prepared_at < :t AND (" + (visible.everything() ? "1 = 1"
                : "EXISTS (SELECT 1 FROM chk.check_origin o JOIN chk.[check] c ON c.id = o.check_id WHERE o.batch_id = b.id AND " + inScope.sql() + ")")
                + ") ORDER BY b.prepared_at DESC, b.id DESC").params(inScope.params())
                .param("f", f.atStartOfDay()).param("t", t.plusDays(1).atStartOfDay()).query(UUID.class).list().stream()
                .map(id -> view(id, false, visible)).toList();
    }

    /** {@code visible}: the checks listed, and for a branch user the count and total of those only (Inc 164). */
    BatchView view(UUID id, boolean replayed, DataScope visible) {
        var inScope = CheckScope.filter(visible, "c.bank_account_id", "cv");
        var b = jdbc.sql("""
                SELECT id, batch_no, check_date, selection, check_count, total_amount, prepared_by, prepared_at FROM chk.check_batch WHERE public_id = :id""")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getInt(5),
                        rs.getBigDecimal(6), rs.getLong(7), rs.getObject(8, LocalDateTime.class)}).single();
        var list = jdbc.sql("""
                SELECT c.public_id, c.check_no, ba.code, dv.dv_no, c.payee_name, c.amount, c.status FROM chk.check_origin o
                JOIN chk.[check] c ON c.id = o.check_id JOIN cash.bank_account ba ON ba.id = c.bank_account_id
                JOIN ap.disbursement_voucher dv ON dv.id = c.dv_id WHERE o.batch_id = :b AND\s""" + inScope.sql() + " ORDER BY ba.code, c.check_no")
                .params(inScope.params()).param("b", b[0])
                .query((rs, n) -> new BatchCheck(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        CheckControls.two(rs.getBigDecimal(6)), rs.getString(7))).list();
        var count = visible.everything() ? (int) b[4] : list.size();
        var total = visible.everything() ? (BigDecimal) b[5] : list.stream().map(BatchCheck::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new BatchView(id, (String) b[1], (LocalDate) b[2], (String) b[3], count, CheckControls.two(total), name((Long) b[6]),
                ((LocalDateTime) b[7]).toInstant(ZoneOffset.UTC), replayed, list);
    }

    // --- helpers ---

    private String code(long bankId) {
        return banks.findById(bankId).map(BankAccountDirectory.BankAccountRef::code).orElse("");
    }

    private static List<UUID> distinct(List<UUID> ids) {
        return ids == null ? List.of() : ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse(null);
    }
}
