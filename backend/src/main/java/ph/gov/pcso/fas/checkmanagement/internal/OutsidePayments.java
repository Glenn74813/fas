package ph.gov.pcso.fas.checkmanagement.internal;

import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.abbreviate;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.instant;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.text;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.utc;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Increment 110, TOR 15.5: vouchers paid outside FAS, by an advice to debit account (ADA), an auto-debit arrangement or a
 * debit the bank initiated. Each voucher is tagged paid on its own, by hand (method, bank reference and date) or from a
 * bank statement debit line (the FAS statement upload, or a bank's file through its interface profile's statement
 * layout), where FAS suggests the vouchers the line may pay by amount, payee and reference and the user confirms one. The
 * treasurer approves ({@value #WORKFLOW}), never the requester; the approval posts the payment as a cash payment is posted
 * (Dr the voucher's payable with the supplier / Cr the bank account), tags the voucher paid and matches the statement line.
 * Nothing is tagged in bulk.
 *
 * <p>Increment 131: a payment tagged by hand is linked to its statement line when the statement arrives
 * ({@link OutsidePaymentLinks}), and a foreign-currency voucher may be paid this way: the peso amount at the day's
 * approved rate or the bank's rate given on the request (or implied by the statement debit), the payable cleared at its
 * carrying amount and the realized exchange gain or loss posted, as a check from {@code CheckService#prepare} is.
 */
@Service
class OutsidePayments {

    static final String WORKFLOW = "CHK_OUTSIDE_PAY";
    static final Set<String> METHODS = Set.of("ADA", "AUTO_DEBIT", "BANK_DEBIT");

    private final JdbcClient jdbc;
    private final DisbursementApi vouchers;
    private final BankAccountDirectory banks;
    private final PostingApi posting;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final UserDirectory users;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ph.gov.pcso.fas.accounting.ForeignExchangeApi fx;
    private final OutsidePaymentLinks links;
    private final CheckScope scope; // Inc 164

    OutsidePayments(JdbcClient jdbc, DisbursementApi vouchers, BankAccountDirectory banks, PostingApi posting, OrgDirectory org, WorkflowApi workflow,
            UserDirectory users, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ph.gov.pcso.fas.accounting.ForeignExchangeApi fx, OutsidePaymentLinks links, CheckScope scope) {
        this.scope = scope;
        this.fx = fx;
        this.links = links;
        this.jdbc = jdbc;
        this.vouchers = vouchers;
        this.banks = banks;
        this.posting = posting;
        this.org = org;
        this.workflow = workflow;
        this.users = users;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /**
     * @param fxRate       for a voucher payable in foreign currency paid from a peso account: the bank's rate (pesos per
     *                     unit), with {@code fxRateReason}; null for the day's approved rate (or the rate implied by the
     *                     statement line picked)
     */
    record PaymentInput(UUID dvId, UUID bankAccountId, String method, String bankRef, LocalDate paidOn, UUID statementLineId, String note,
            BigDecimal fxRate, String fxRateReason) {

        PaymentInput(UUID dvId, UUID bankAccountId, String method, String bankRef, LocalDate paidOn, UUID statementLineId, String note) {
            this(dvId, bankAccountId, method, bankRef, paidOn, statementLineId, note, null, null);
        }
    }

    /**
     * @param currencyCode the voucher's foreign currency (null for pesos), with the foreign amount, the rate used and,
     *                     once approved, the realized exchange gain (+) or loss (-)
     * @param lineLinked   how the statement line was linked: REQUEST, AUTO (when the statement arrived) or CONFIRMED
     */
    record OutsidePayment(UUID id, UUID dvId, String dvNo, String payee, String fundCode, String bankAccountCode, String method, String methodLabel,
            String bankRef, LocalDate paidOn, BigDecimal amount, UUID statementLineId, String statementLine, String note, String status,
            String requestedBy, Instant requestedAt, String decidedBy, Instant decidedAt, String decisionReason, String journalNo,
            String currencyCode, BigDecimal foreignAmount, BigDecimal fxRate, String fxRateReason, BigDecimal realizedFx, String lineLinked,
            String lineLinkedBy, Instant lineLinkedAt) {
    }

    /** {@code currencyCode} and {@code foreignNet} for a foreign-currency voucher, whose {@code netAmount} is then a peso estimate. */
    record Candidate(UUID dvId, String dvNo, LocalDate dvDate, String payee, BigDecimal netAmount, int score, List<String> matchedOn,
            String currencyCode, BigDecimal foreignNet) {
    }

    record Suggestion(UUID lineId, String bankAccountCode, UUID bankAccountId, LocalDate txnDate, String reference, String bankRef, String description,
            BigDecimal amount, List<Candidate> candidates) {
    }

    private void requireTagger() {
        scope.requireAnyOf(CheckTagging.RELEASE, CheckService.PREPARE);
    }

    /** Inc 164: a tagger acts where either permission reaches. */
    private boolean taggerAllows(Long unit, String fund) {
        return access.scopeOf(CheckTagging.RELEASE).allows(unit, fund) || access.scopeOf(CheckService.PREPARE).allows(unit, fund);
    }

    /**
     * The unmatched debit lines of the bank statements (a period, one bank account or all) that are not checks, each with
     * the approved unpaid vouchers of the account's fund it may pay: the same amount, the voucher number in its reference
     * or narration, or the payee's name in the narration. Best match first; nothing is tagged until a user confirms one.
     */
    @Transactional(readOnly = true)
    public List<Suggestion> suggestions(UUID bankAccountId, LocalDate from, LocalDate to) {
        requireTagger();
        var byRelease = CheckScope.filter(access.scopeOf(CheckTagging.RELEASE), "l.bank_account_id", "sr");
        var byPrepare = CheckScope.filter(access.scopeOf(CheckService.PREPARE), "l.bank_account_id", "sp");
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        var f = from == null ? clock.today().minusMonths(3) : from;
        var t = to == null ? clock.today() : to;
        record Line(UUID id, long bankId, LocalDate date, String reference, String bankRef, String description, BigDecimal amount) {
        }
        var lines = jdbc.sql("""
                SELECT l.public_id, l.bank_account_id, l.txn_date, l.reference, l.bank_ref, l.description, l.debit
                FROM brec.statement_line l
                WHERE l.status = 'UNMATCHED' AND l.debit > 0 AND l.txn_date BETWEEN :f AND :t AND (:b IS NULL OR l.bank_account_id = :b)
                  AND NOT EXISTS (SELECT 1 FROM chk.[check] c WHERE c.bank_account_id = l.bank_account_id AND c.check_no = l.reference)
                  AND NOT EXISTS (SELECT 1 FROM chk.outside_payment p WHERE p.statement_line_id = l.id AND p.status IN ('PENDING', 'APPROVED'))
                  AND (""" + byRelease.sql() + " OR " + byPrepare.sql() + ") ORDER BY l.txn_date, l.id").params(byRelease.params())
                .params(byPrepare.params()).param("f", f).param("t", t).param("b", new SqlParameterValue(Types.BIGINT, bank))
                .query((rs, n) -> new Line(UUID.fromString(rs.getString(1)), rs.getLong(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBigDecimal(7))).list();
        var out = new ArrayList<Suggestion>();
        var unpaidByFund = new java.util.HashMap<String, List<Unpaid>>();
        for (var l : lines) {
            var b = banks.findById(l.bankId()).orElseThrow();
            var text = ((l.reference() == null ? "" : l.reference()) + " " + (l.description() == null ? "" : l.description())).toUpperCase(Locale.ROOT);
            var candidates = new ArrayList<Candidate>();
            for (var dv : unpaidByFund.computeIfAbsent(b.fundCode(), this::unpaid)) {
                var on = new ArrayList<String>();
                var net = dv.net();
                if (dv.currency() != null) {
                    net = pesoEstimate(dv, l.date());
                    // a foreign voucher's peso debit depends on the bank's rate: within 3% of the day's rate counts
                    if (net != null && l.amount().subtract(net).abs().compareTo(net.multiply(new BigDecimal("0.03"))) <= 0) {
                        on.add("amount");
                    }
                } else if (dv.net().compareTo(l.amount()) == 0) {
                    on.add("amount");
                }
                if (text.contains(dv.dvNo().toUpperCase(Locale.ROOT))) {
                    on.add("reference");
                }
                if (payeeIn(dv.payee(), text)) {
                    on.add("payee");
                }
                if (on.isEmpty() || (on.size() == 1 && on.contains("payee"))) {
                    continue; // the payee's name alone is too weak to suggest
                }
                var score = (on.contains("amount") ? 2 : 0) + (on.contains("reference") ? 2 : 0) + (on.contains("payee") ? 1 : 0);
                candidates.add(new Candidate(dv.id(), dv.dvNo(), dv.dvDate(), dv.payee(), net == null ? dv.net() : net, score, List.copyOf(on), dv.currency(),
                        dv.foreignNet()));
            }
            candidates.sort(Comparator.comparingInt(Candidate::score).reversed().thenComparing(Candidate::dvNo));
            out.add(new Suggestion(l.id(), b.code(), b.publicId(), l.date(), l.reference(), l.bankRef(), l.description(), l.amount(),
                    List.copyOf(candidates.subList(0, Math.min(5, candidates.size())))));
        }
        return out;
    }

    private record Unpaid(UUID id, String dvNo, LocalDate dvDate, String payee, BigDecimal net, String currency, long orgUnitId, String fundCode) {

        BigDecimal foreignNet() {
            return currency == null ? null : net;
        }
    }

    /** Approved unpaid vouchers of the fund; a foreign-currency voucher's {@code net} is its foreign net (increment 131). */
    private List<Unpaid> unpaid(String fund) {
        return jdbc.sql("""
                SELECT public_id FROM ap.disbursement_voucher
                WHERE status = 'APPROVED' AND payment_method IS NULL AND fund_code = :f ORDER BY dv_date, dv_no""")
                .param("f", fund).query(UUID.class).list().stream().map(id -> vouchers.find(id).orElseThrow())
                .filter(dv -> taggerAllows(dv.orgUnitId(), dv.fundCode())) // only the user's offices' vouchers are suggested (Inc 164)
                .map(dv -> new Unpaid(dv.publicId(), dv.dvNo(), dv.dvDate(), dv.payeeName(), dv.foreign() ? dv.foreignNet() : dv.netAmount(),
                        dv.foreign() ? dv.currency() : null, dv.orgUnitId(), dv.fundCode())).toList();
    }

    /** The foreign net at the approved rate of the day, or null when there is none. */
    private BigDecimal pesoEstimate(Unpaid dv, LocalDate date) {
        try {
            return fx.translate(dv.currency(), dv.net(), date, null, null).php();
        } catch (Errors.RuleViolation e) {
            return null;
        }
    }

    static boolean payeeIn(String payee, String text) {
        if (payee == null) {
            return false;
        }
        var words = java.util.Arrays.stream(payee.toUpperCase(Locale.ROOT).split("[^A-Z0-9]+")).filter(w -> w.length() >= 4
                && !Set.of("INC", "CORP", "CORPORATION", "COMPANY", "DEMO", "PHILIPPINES", "SERVICES", "TRADING", "ENTERPRISES").contains(w)).toList();
        return !words.isEmpty() && words.stream().anyMatch(text::contains);
    }

    /** Tags one voucher paid outside FAS, for approval; the voucher is held from any other payment meanwhile. */
    @Transactional
    public OutsidePayment request(PaymentInput in) {
        requireTagger();
        if (in.dvId() == null) {
            throw new Errors.RuleViolation("REQUIRED", "Pick the voucher that was paid");
        }
        var method = in.method() == null || in.method().isBlank() ? "ADA" : in.method().trim().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(method)) {
            throw new Errors.RuleViolation("INVALID_METHOD", "A payment outside FAS is an ADA, an auto-debit or a debit the bank initiated");
        }
        var dv = vouchers.find(in.dvId()).orElseThrow(() -> new Errors.NotFound("Voucher"));
        if (!dv.payable() || dv.paymentMethod() != null) {
            throw new Errors.Conflict("DV_NOT_PAYABLE", "Voucher " + dv.dvNo() + " is " + dv.status().toLowerCase(Locale.ROOT)
                    + (dv.paymentMethod() == null ? "" : ", being paid by " + CheckLifeCycleReports.methodLabel(dv.paymentMethod()).toLowerCase(Locale.ROOT))
                    + "; only an approved, unpaid voucher is tagged paid");
        }
        Long lineId = null;
        BigDecimal lineDebit = null;
        String lineRef = null;
        LocalDate lineDate = null;
        UUID bankId = in.bankAccountId();
        if (in.statementLineId() != null) {
            var line = jdbc.sql("""
                    SELECT l.id, l.bank_account_id, l.txn_date, l.debit, l.status, COALESCE(NULLIF(l.reference, ''), l.bank_ref)
                    FROM brec.statement_line l WHERE l.public_id = :id""").param("id", in.statementLineId())
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class), rs.getBigDecimal(4), rs.getString(5),
                            rs.getString(6)}).optional().orElseThrow(() -> new Errors.NotFound("Statement line"));
            if (!"UNMATCHED".equals(line[4]) || ((BigDecimal) line[3]).signum() <= 0) {
                throw new Errors.Conflict("LINE_NOT_OPEN", "The statement line is already matched, or is not a debit");
            }
            lineDebit = (BigDecimal) line[3];
            lineId = (Long) line[0];
            lineDate = (LocalDate) line[2];
            lineRef = (String) line[5];
            var b = scope.requireEither(CheckTagging.RELEASE, CheckService.PREPARE, (Long) line[1], "Statement line");
            if (bankId != null && !bankId.equals(b.publicId())) {
                throw new Errors.RuleViolation("BANK_DIFFERS", "The statement line is of bank account " + b.code());
            }
            bankId = b.publicId();
        }
        if (bankId == null) {
            throw new Errors.RuleViolation("REQUIRED", "Pick the bank account that was debited");
        }
        var bank = banks.find(bankId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        scope.requireForEither(CheckTagging.RELEASE, CheckService.PREPARE, bank);
        var dvScope = ph.gov.pcso.fas.shared.security.AccessGuard.Scope.of(dv.orgUnitId(), dv.fundCode());
        if (!access.can(CheckTagging.RELEASE, dvScope) && !access.can(CheckService.PREPARE, dvScope)) {
            throw access.outOfScope(CheckService.PREPARE, "Voucher"); // the voucher's office too (Inc 164)
        }
        if (!bank.fundCode().equals(dv.fundCode())) {
            throw new Errors.RuleViolation("FUND_DIFFERS", "Bank account " + bank.code() + " is of fund " + bank.fundCode() + "; voucher " + dv.dvNo()
                    + " is of fund " + dv.fundCode());
        }
        var bankRef = in.bankRef() == null || in.bankRef().isBlank() ? lineRef : in.bankRef().trim();
        if (bankRef == null || bankRef.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the bank's reference of the debit (the ADA or debit advice number)");
        }
        if (bankRef.length() > 40) {
            throw new Errors.RuleViolation("TOO_LONG", "The bank reference is at most 40 characters");
        }
        var paidOn = in.paidOn() != null ? in.paidOn() : lineDate != null ? lineDate : clock.today();
        if (paidOn.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "A payment cannot be dated in the future");
        }
        if (paidOn.isBefore(dv.dvDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "Voucher " + dv.dvNo() + " is dated " + dv.dvDate() + "; it was not paid before that");
        }
        // increment 131: a foreign-currency voucher paid in pesos (or from an account in its currency), settled at the day's
        // approved rate or the bank's rate given here (or implied by the statement debit), as a check is (PAS 21.28)
        var amount = dv.netAmount();
        String currency = null;
        BigDecimal foreign = null;
        BigDecimal rate = null;
        String rateReason = null;
        if (bank.foreign() && !dv.foreign()) {
            throw new Errors.RuleViolation("CURRENCY_MISMATCH", "Bank account " + bank.code() + " holds " + bank.currency() + "; voucher " + dv.dvNo()
                    + " is payable in pesos");
        }
        if (dv.foreign()) {
            if (bank.foreign() && !bank.currency().equals(dv.currency())) {
                throw new Errors.RuleViolation("CURRENCY_MISMATCH", "Bank account " + bank.code() + " holds " + bank.currency() + "; voucher " + dv.dvNo()
                        + " is payable in " + dv.currency());
            }
            currency = dv.currency();
            foreign = dv.foreignNet();
            var override = in.fxRate();
            rateReason = in.fxRateReason() == null || in.fxRateReason().isBlank() ? null : in.fxRateReason().trim();
            if (override != null && rateReason == null) {
                throw new Errors.RuleViolation("RATE_OVERRIDE_REASON", "Say where the bank's rate comes from (e.g. the bank's debit advice)");
            }
            if (override == null && lineDebit != null && !bank.foreign()) {
                override = lineDebit.divide(foreign, 8, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
                rateReason = "Bank's rate implied by the statement debit of " + lineDate + " (" + lineRef + ")";
            }
            if (override == null) {
                rateReason = null;
            }
            var settlement = fx.settle(new ph.gov.pcso.fas.accounting.ForeignExchangeApi.SettleRequest(dv.payableAccount(), dv.fundCode(),
                    org.unit(dv.orgUnitId()).orElseThrow().publicId(), "SUPPLIER", dv.supplierCode(), currency, foreign, true, paidOn, override, rateReason,
                    "Payment outside FAS of DV " + dv.dvNo()));
            amount = settlement.settled().php();
            rate = settlement.settled().rate();
        }
        if (lineDebit != null) {
            var expected = bank.foreign() ? foreign : amount;
            if (lineDebit.compareTo(expected) != 0) {
                throw new Errors.RuleViolation("AMOUNT_DIFFERS", "The bank debited " + lineDebit.toPlainString() + "; voucher " + dv.dvNo()
                        + " pays " + expected.toPlainString() + (dv.foreign() && !bank.foreign() ? " at the rate given" : ""));
            }
        }
        var ref = method + ":" + bankRef;
        vouchers.claimPayment(dv.publicId(), method, ref); // held from a check or cash payment meanwhile
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.outside_payment (public_id, dv_id, bank_account_id, method, bank_ref, paid_on, amount, statement_line_id, note, status,
                                                 requested_by, requested_at, currency_code, foreign_amount, fx_rate, fx_rate_reason, line_linked_how,
                                                 line_linked_by, line_linked_at)
                VALUES (:id, :dv, :b, :m, :ref, :on, :amt, :line, :note, 'PENDING', :by, :at, :cur, :fa, :rate, :rr, :how, :lby, :lat)""")
                .param("id", id).param("dv", dv.id()).param("b", bank.id())
                .param("m", method).param("ref", bankRef).param("on", paidOn).param("amt", amount)
                .param("cur", new SqlParameterValue(Types.NVARCHAR, currency)).param("fa", new SqlParameterValue(Types.DECIMAL, foreign))
                .param("rate", new SqlParameterValue(Types.DECIMAL, rate)).param("rr", new SqlParameterValue(Types.NVARCHAR, rateReason == null ? null
                        : abbreviate(rateReason, 500)))
                .param("how", new SqlParameterValue(Types.NVARCHAR, lineId == null ? null : "REQUEST"))
                .param("lby", new SqlParameterValue(Types.BIGINT, lineId == null ? null : currentUser.requireId()))
                .param("lat", new SqlParameterValue(Types.TIMESTAMP, lineId == null ? null : utc(clock.now())))
                .param("line", new SqlParameterValue(Types.BIGINT, lineId)).param("note", text(in.note() == null || in.note().isBlank() ? null
                        : abbreviate(in.note().trim(), 1000)))
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), CheckLifeCycleReports.methodLabel(method) + " " + bankRef + " paid DV "
                + dv.dvNo() + " · " + dv.payeeName(), amount, "PHP", dv.fundCode(), null, Set.of()));
        audit.record(AuditEntry.of(CheckService.MODULE, "payments", "OUTSIDE_PAYMENT_TAGGED").object("DisbursementVoucher", dv.dvNo()).transactionRef(ref)
                .after(Map.of("amount", amount.toPlainString(), "bankAccount", bank.code(), "paidOn", paidOn.toString(),
                        "fromStatement", lineId != null, "currency", currency == null ? "PHP" : currency, "rate", rate == null ? "" : rate.toPlainString()))
                .build());
        return find(id);
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        record Row(long dvId, long bankId, String method, String bankRef, LocalDate paidOn, BigDecimal amount, Long lineId, long by, Instant at,
                String currency, BigDecimal foreign, BigDecimal rate, String rateReason) {
        }
        var id = UUID.fromString(e.documentRef());
        var r = jdbc.sql("""
                SELECT dv_id, bank_account_id, method, bank_ref, paid_on, amount, statement_line_id, requested_by, requested_at,
                       currency_code, foreign_amount, fx_rate, fx_rate_reason
                FROM chk.outside_payment WHERE public_id = :id AND status = 'PENDING'""").param("id", id)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getObject(5, LocalDate.class),
                        rs.getBigDecimal(6), rs.getObject(7, Long.class), rs.getLong(8), instant(rs.getObject(9, LocalDateTime.class)), rs.getString(10),
                        rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getString(13))).optional().orElse(null);
        if (r == null) {
            return;
        }
        var dv = vouchers.findById(r.dvId()).orElseThrow();
        var ref = r.method() + ":" + r.bankRef();
        var now = utc(clock.now());
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            var status = switch (e.outcome()) {
                case REJECTED -> "REJECTED";
                case RETURNED -> "RETURNED";
                default -> "WITHDRAWN";
            };
            vouchers.releasePayment(dv.publicId(), ref);
            jdbc.sql("""
                    UPDATE chk.outside_payment SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r
                    WHERE public_id = :id AND status = 'PENDING'""").param("s", status)
                    .param("by", new SqlParameterValue(Types.BIGINT, "WITHDRAWN".equals(status) ? null : e.actorUserId())).param("at", now)
                    .param("r", text(abbreviate(e.reason(), 1000))).param("id", id).update();
            return;
        }
        var bank = banks.findById(r.bankId()).orElseThrow();
        var unit = org.unit(dv.orgUnitId()).orElseThrow().publicId();
        var text = CheckLifeCycleReports.methodLabel(r.method()) + " " + r.bankRef() + " paying DV " + dv.dvNo() + " · " + dv.payeeName();
        var lines = new ArrayList<PostingApi.Line>();
        BigDecimal realized = null;
        if (r.currency() == null) {
            lines.add(new PostingApi.Line(dv.payableAccount(), dv.fundCode(), unit, r.amount(), null, text, "SUPPLIER", dv.supplierCode()));
            lines.add(new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, null, r.amount(), text, null, null));
        } else {
            // the payable cleared at its carrying amount, the bank at the rate used, the difference realized (increments 70, 79)
            var settlement = fx.settle(new ph.gov.pcso.fas.accounting.ForeignExchangeApi.SettleRequest(dv.payableAccount(), dv.fundCode(), unit, "SUPPLIER",
                    dv.supplierCode(), r.currency(), r.foreign(), true, r.paidOn(), r.rateReason() == null ? null : r.rate(), r.rateReason(), text));
            if (settlement.settled().php().compareTo(r.amount()) != 0) {
                throw new Errors.Conflict("FX_RATE_CHANGED", "The approved " + r.currency() + " rate of " + r.paidOn() + " changed since the payment was tagged ("
                        + r.amount().toPlainString() + " then, " + settlement.settled().php().toPlainString() + " now); return it to be tagged again");
            }
            lines.addAll(settlement.lines());
            lines.add(new PostingApi.Line(bank.glAccountCode(), bank.fundCode(), unit, null, r.amount(), text, null, null, bank.foreign()
                    ? new PostingApi.Foreign(bank.currency(), BigDecimal.ZERO, r.foreign(), r.rate()) : null));
            realized = settlement.realized();
        }
        var posted = posting.post(new PostingApi.PostingRequest(CheckService.MODULE, "BANK_PAYMENT", dv.dvNo(), r.method(), "outside-payment:" + id,
                r.paidOn(), clock.today(), false, abbreviate(text, 500), lines)
                .approvedBy(r.by(), r.at(), e.actorUserId(), clock.now()));
        // the paid tag first, so the voucher's paid event finds it (TOR 15.5): tagged by the requester, approved by another
        jdbc.sql("""
                INSERT INTO chk.paid_tag (dv_id, method, payment_ref, check_id, paid_on, tagged_by, tagged_at)
                VALUES (:dv, :m, :ref, NULL, :on, :by, :at)""").param("dv", r.dvId()).param("m", r.method()).param("ref", ref).param("on", r.paidOn())
                .param("by", r.by()).param("at", now).update();
        if (r.lineId() != null) {
            jdbc.sql("""
                    UPDATE brec.statement_line SET status = 'MATCHED', match_kind = 'BOOKED', match_ref = :ref, match_note = :note, matched_by = :by,
                           matched_at = :at, row_version = row_version + 1
                    WHERE id = :id AND status = 'UNMATCHED'""").param("ref", abbreviate(posted.journalNo(), 100))
                    .param("note", abbreviate(text + " (journal " + posted.journalNo() + ")", 1000)).param("by", e.actorUserId()).param("at", now)
                    .param("id", r.lineId()).update();
        }
        vouchers.released(dv.publicId(), r.paidOn(), ref);
        jdbc.sql("""
                UPDATE chk.outside_payment SET status = 'APPROVED', decided_by = :by, decided_at = :at, decision_reason = :r, journal_id = :j, journal_no = :no,
                       realized_fx = :fx
                WHERE public_id = :id AND status = 'PENDING'""").param("by", e.actorUserId()).param("at", now).param("r", text(abbreviate(e.reason(), 1000)))
                .param("j", posted.journalId()).param("no", text(posted.journalNo())).param("fx", new SqlParameterValue(Types.DECIMAL, realized))
                .param("id", id).update();
        if (r.lineId() == null) {
            links.paymentApproved(id); // increment 131: its statement line may have arrived before the approval
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "payments", "OUTSIDE_PAYMENT_POSTED").object("DisbursementVoucher", dv.dvNo())
                .transactionRef(posted.journalNo()).after(Map.of("amount", r.amount().toPlainString(), "reference", ref, "realizedFx", realized == null ? "0" : realized.toPlainString()))
                .build());
    }

    @Transactional(readOnly = true)
    public List<OutsidePayment> list(String status, LocalDate from, LocalDate to) {
        var visible = access.requireAny(CheckService.READ);
        var inScope = CheckScope.filter(visible, "p.bank_account_id", "op");
        var s = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        return jdbc.sql("""
                SELECT p.public_id FROM chk.outside_payment p
                WHERE (:s IS NULL OR p.status = :s) AND (:f IS NULL OR p.paid_on >= :f) AND (:t IS NULL OR p.paid_on <= :t) AND\s""" + inScope.sql()
                + " ORDER BY p.requested_at DESC").params(inScope.params()).param("s", new SqlParameterValue(Types.NVARCHAR, s))
                .param("f", new SqlParameterValue(Types.DATE, from == null ? null : java.sql.Date.valueOf(from)))
                .param("t", new SqlParameterValue(Types.DATE, to == null ? null : java.sql.Date.valueOf(to)))
                .query(UUID.class).list().stream().map(this::find).toList();
    }

    @Transactional(readOnly = true)
    public OutsidePayment get(UUID id) {
        access.requireAny(CheckService.READ);
        var bankId = jdbc.sql("SELECT bank_account_id FROM chk.outside_payment WHERE public_id = :id").param("id", id).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Payment outside FAS"));
        scope.requireRecord(CheckService.READ, bankId, "Payment outside FAS");
        return find(id);
    }

    private OutsidePayment find(UUID id) {
        return jdbc.sql("""
                SELECT p.public_id, d.public_id, d.dv_no, d.payee_name, d.fund_code, b.code, p.method, p.bank_ref, p.paid_on, p.amount, l.public_id,
                       CASE WHEN l.id IS NULL THEN NULL ELSE CONVERT(NVARCHAR(10), l.txn_date, 23) + ' ' + COALESCE(l.reference, l.bank_ref)
                            + COALESCE(' · ' + l.description, '') END,
                       p.note, p.status, p.requested_by, p.requested_at, p.decided_by, p.decided_at, p.decision_reason, p.journal_no,
                       p.currency_code, p.foreign_amount, p.fx_rate, p.fx_rate_reason, p.realized_fx, p.line_linked_how, p.line_linked_by, p.line_linked_at
                FROM chk.outside_payment p JOIN ap.disbursement_voucher d ON d.id = p.dv_id JOIN cash.bank_account b ON b.id = p.bank_account_id
                LEFT JOIN brec.statement_line l ON l.id = p.statement_line_id WHERE p.public_id = :id""").param("id", id).query((rs, n) -> {
                    var decided = rs.getObject(17, Long.class);
                    var linker = rs.getObject(27, Long.class);
                    var line = rs.getString(11);
                    return new OutsidePayment(UUID.fromString(rs.getString(1)), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4),
                            rs.getString(5), rs.getString(6), rs.getString(7), CheckLifeCycleReports.methodLabel(rs.getString(7)), rs.getString(8),
                            rs.getObject(9, LocalDate.class), rs.getBigDecimal(10), line == null ? null : UUID.fromString(line), rs.getString(12),
                            rs.getString(13), rs.getString(14), name(rs.getLong(15)), instant(rs.getObject(16, LocalDateTime.class)),
                            decided == null ? null : name(decided), instant(rs.getObject(18, LocalDateTime.class)), rs.getString(19), rs.getString(20),
                            rs.getString(21), rs.getBigDecimal(22), rs.getBigDecimal(23), rs.getString(24), rs.getBigDecimal(25), rs.getString(26),
                            linker == null ? null : name(linker), instant(rs.getObject(28, LocalDateTime.class)));
                }).single();
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }
}
