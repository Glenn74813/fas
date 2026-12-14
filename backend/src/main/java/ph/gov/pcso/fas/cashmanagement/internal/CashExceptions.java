package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;

/** A deposited check returned by the bank, and its Notice of Dishonored Checks (GAM Vol. I App. 25). */
@Entity
@Table(name = "dishonored_check", schema = "cash")
class DishonoredCheck extends BaseEntity {
    @Column(name = "notice_no", nullable = false, updatable = false, length = 60)
    private String noticeNo;
    @Column(name = "number_allocation_id", nullable = false, updatable = false)
    private UUID numberAllocationId;
    @Column(name = "receipt_id", nullable = false, updatable = false)
    private long receiptId;
    @Column(name = "payment_id", nullable = false, updatable = false)
    private long paymentId;
    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private long bankAccountId;
    @Column(name = "returned_on", nullable = false, updatable = false)
    private LocalDate returnedOn;
    @Column(name = "reason", nullable = false, updatable = false, length = 200)
    private String reason;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "journal_id", nullable = false, updatable = false)
    private UUID journalId;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "OPEN";
    @Column(name = "redeemed_receipt_id")
    private Long redeemedReceiptId;
    @Column(name = "redeemed_on")
    private LocalDate redeemedOn;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DishonoredCheck() {
    }

    DishonoredCheck(String noticeNo, UUID allocation, long receiptId, long paymentId, long bankAccountId, LocalDate returnedOn, String reason,
            BigDecimal amount, UUID journalId, long createdBy, Instant createdAt) {
        this.noticeNo = noticeNo;
        this.numberAllocationId = allocation;
        this.receiptId = receiptId;
        this.paymentId = paymentId;
        this.bankAccountId = bankAccountId;
        this.returnedOn = returnedOn;
        this.reason = reason;
        this.amount = amount;
        this.journalId = journalId;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    void redeemed(long receipt, LocalDate on) {
        if (!"OPEN".equals(status)) {
            throw new Errors.Conflict("ALREADY_REDEEMED", "The check of notice " + noticeNo + " is already redeemed");
        }
        status = "REDEEMED";
        redeemedReceiptId = receipt;
        redeemedOn = on;
    }

    String getNoticeNo() {
        return noticeNo;
    }

    long getReceiptId() {
        return receiptId;
    }

    long getPaymentId() {
        return paymentId;
    }

    long getBankAccountId() {
        return bankAccountId;
    }

    LocalDate getReturnedOn() {
        return returnedOn;
    }

    String getReason() {
        return reason;
    }

    BigDecimal getAmount() {
        return amount;
    }

    UUID getJournalId() {
        return journalId;
    }

    String getStatus() {
        return status;
    }

    Long getRedeemedReceiptId() {
        return redeemedReceiptId;
    }

    LocalDate getRedeemedOn() {
        return redeemedOn;
    }
}

/** A cash overage or shortage of a collecting officer found on a cash count (GAM Vol. I ch. 5 §35-36). */
@Entity
@Table(name = "cash_variance", schema = "cash")
class CashVariance extends BaseEntity {
    @Column(name = "kind", nullable = false, updatable = false, length = 8)
    private String kind;
    @Column(name = "officer_id", nullable = false, updatable = false)
    private long officerId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "count_date", nullable = false, updatable = false)
    private LocalDate countDate;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "explanation", nullable = false, updatable = false, length = 2000)
    private String explanation;
    @Column(name = "journal_id", nullable = false, updatable = false)
    private UUID journalId;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "RECORDED";
    @Column(name = "restitution_receipt_id")
    private Long restitutionReceiptId;
    @Column(name = "recorded_by", nullable = false, updatable = false)
    private long recordedBy;
    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    protected CashVariance() {
    }

    CashVariance(String kind, long officerId, String fundCode, long orgUnitId, LocalDate countDate, BigDecimal amount, String explanation, UUID journalId,
            long recordedBy, Instant recordedAt) {
        this.kind = kind;
        this.officerId = officerId;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.countDate = countDate;
        this.amount = amount;
        this.explanation = explanation;
        this.journalId = journalId;
        this.recordedBy = recordedBy;
        this.recordedAt = recordedAt;
    }

    void restituted(long receipt) {
        if (!"SHORTAGE".equals(kind) || !"RECORDED".equals(status)) {
            throw new Errors.Conflict("VARIANCE_STATUS", "Only an open shortage can be restituted");
        }
        status = "RESTITUTED";
        restitutionReceiptId = receipt;
    }

    String getKind() {
        return kind;
    }

    long getOfficerId() {
        return officerId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    LocalDate getCountDate() {
        return countDate;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getExplanation() {
        return explanation;
    }

    UUID getJournalId() {
        return journalId;
    }

    String getStatus() {
        return status;
    }

    Long getRestitutionReceiptId() {
        return restitutionReceiptId;
    }
}

interface DishonoredCheckRepository extends JpaRepository<DishonoredCheck, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DishonoredCheck d where d.publicId = :id")
    Optional<DishonoredCheck> lockByPublicId(@Param("id") UUID id);

    boolean existsByPaymentId(long paymentId);

    boolean existsByRedeemedReceiptId(long receiptId);

    List<DishonoredCheck> findAllByOrderByReturnedOnDescIdDesc();
}

interface CashVarianceRepository extends JpaRepository<CashVariance, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from CashVariance v where v.publicId = :id")
    Optional<CashVariance> lockByPublicId(@Param("id") UUID id);

    boolean existsByRestitutionReceiptId(long receiptId);

    List<CashVariance> findAllByOrderByCountDateDescIdDesc();
}

/**
 * Exceptions to collections (GAM Vol. I ch. 5 §32-36). A deposited check the bank returns is recorded on a numbered
 * Notice of Dishonored Checks ({@value #NDC_SERIES}); its receipt is cancelled and the amount becomes a receivable from
 * the drawer: Dr {@code COLLECTION/DISHONORED_CHECK} (Other Receivables) / Cr the bank account. It is redeemed by a new
 * official receipt, in cash or certified check, whose nature PCSO maps to the same receivable. A collecting officer's
 * shortage is Dr {@code COLLECTION/OFFICER_SHORTAGE} (Due from Officers and Employees) / Cr {@code COLLECTION/UNDEPOSITED}
 * (Cash-Collecting Officers), restituted by an official receipt; an overage is Dr {@code COLLECTION/UNDEPOSITED} / Cr
 * {@code COLLECTION/OVERAGE} (Miscellaneous Income).
 */
@Service
class CashExceptionService {

    static final String DISHONORED = "cash:dishonored:record";
    static final String VARIANCE = "cash:variance:record";
    static final String NDC_SERIES = "DISHONORED_CHECK";

    record DishonorInput(UUID receiptId, String checkNo, LocalDate returnedOn, String reason) {
    }

    record RedeemInput(UUID receiptId) {
    }

    record DishonoredView(UUID id, String noticeNo, String receiptNo, String payorName, String checkNo, String checkBank, LocalDate checkDate,
            String bankAccountCode, LocalDate returnedOn, String reason, BigDecimal amount, UUID journalId, String status, String redeemedReceiptNo,
            LocalDate redeemedOn) {
    }

    record VarianceInput(String kind, UUID officerId, String fundCode, UUID orgUnitId, LocalDate countDate, BigDecimal amount, String explanation) {
    }

    record VarianceView(UUID id, String kind, String officerName, String fundCode, String orgUnitCode, LocalDate countDate, BigDecimal amount,
            String explanation, UUID journalId, String status, String restitutionReceiptNo) {
    }

    private final DishonoredCheckRepository dishonored;
    private final CashVarianceRepository variances;
    private final ReceiptRepository receipts;
    private final DepositRepository deposits;
    private final BankAccountRepository banks;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final UserDirectory users;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CashExceptionService(DishonoredCheckRepository dishonored, CashVarianceRepository variances, ReceiptRepository receipts, DepositRepository deposits,
            BankAccountRepository banks, PostingApi posting, AccountDetermination rules, NumberingApi numbering, OrgDirectory org, UserDirectory users,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.dishonored = dishonored;
        this.variances = variances;
        this.receipts = receipts;
        this.deposits = deposits;
        this.banks = banks;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.org = org;
        this.users = users;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    // --- dishonored checks ---

    @Transactional
    public DishonoredView dishonor(DishonorInput in) {
        access.requireAny(DISHONORED);
        var r = receipts.lockByPublicId(in.receiptId()).orElseThrow(() -> new Errors.NotFound("Receipt"));
        access.requireRecord(DISHONORED, r.getOrgUnitId(), r.getFundCode(), "Receipt");
        if (r.getDepositId() == null) {
            throw new Errors.RuleViolation("NOT_DEPOSITED", "Receipt " + r.getReceiptNo() + " is not deposited yet; cancel it instead");
        }
        var checkNo = in.checkNo() == null ? "" : in.checkNo().trim();
        var payment = r.getPayments().stream().filter(p -> "CHECK".equals(p.getMethod()) && checkNo.equals(p.getCheckNo())).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CHECK", "Receipt " + r.getReceiptNo() + " has no check number " + checkNo));
        if (dishonored.existsByPaymentId(payment.getId())) {
            throw new Errors.Conflict("ALREADY_DISHONORED", "Check " + checkNo + " is already recorded as dishonored");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the bank's reason, e.g. drawn against insufficient funds");
        }
        var deposit = deposits.findById(r.getDepositId()).orElseThrow();
        var bank = banks.findById(deposit.getBankAccountId()).orElseThrow();
        var today = clock.today();
        var on = in.returnedOn() == null ? today : in.returnedOn();
        if (on.isAfter(today) || on.isBefore(deposit.getDepositDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The check was returned on or after its deposit, and not in the future");
        }
        var unit = org.unit(bank.getOrgUnitId()).orElseThrow();
        var id = UUID.randomUUID();
        var number = numbering.allocate(NDC_SERIES, CollectionService.scope(r.getFundCode(), unit.code()), on, "DISHONORED_CHECK", id.toString());
        var text = "Notice of Dishonored Checks " + number.number() + ": check " + checkNo + " of " + r.getPayorName() + " (" + r.getReceiptNo() + ")";
        var posted = posting.post(new PostingApi.PostingRequest(CollectionService.MODULE, "DISHONORED_CHECK", number.number(), "DISHONORED",
                "dishonored-check:" + id, on, on, false, text, List.of(
                        new PostingApi.Line(rules.account(CollectionService.EVENT, "DISHONORED_CHECK", r.getFundCode(), null, on), r.getFundCode(),
                                unit.publicId(), payment.getAmount(), null, text, null, null),
                        new PostingApi.Line(bank.getGlAccountCode(), r.getFundCode(), unit.publicId(), null, payment.getAmount(), text, null, null))));
        r.dishonored("Cancelled " + on + " per Notice of Dishonored Checks " + number.number() + ": " + in.reason().trim());
        var d = dishonored.save(new DishonoredCheck(number.number(), number.id(), r.getId(), payment.getId(), bank.getId(), on, in.reason().trim(),
                payment.getAmount(), posted.journalId(), currentUser.requireId(), Instant.from(clock.now())));
        audit.record(AuditEntry.of(CollectionService.MODULE, "collections", "CHECK_DISHONORED").object("Receipt", r.getReceiptNo())
                .severity(AuditEntry.Severity.HIGH).transactionRef(number.number()).after(Map.of("check", checkNo, "amount", payment.getAmount().toPlainString()))
                .reason(in.reason()).build());
        return view(d);
    }

    /** The drawer paid again, in cash or certified check, on a new official receipt (GAM Vol. I ch. 5 §32d). */
    @Transactional
    public DishonoredView redeem(UUID id, RedeemInput in) {
        access.requireAny(DISHONORED);
        var d = dishonored.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Dishonored check"));
        var account = banks.findById(d.getBankAccountId()).orElseThrow();
        access.requireRecord(DISHONORED, account.getOrgUnitId(), account.getFundCode(), "Dishonored check"); // placed by its bank account (Inc 164)
        var r = paidBy(DISHONORED, in.receiptId(), d.getAmount());
        if (dishonored.existsByRedeemedReceiptId(r.getId())) {
            throw new Errors.Conflict("RECEIPT_USED", "Receipt " + r.getReceiptNo() + " already redeemed a dishonored check");
        }
        d.redeemed(r.getId(), r.getReceiptDate());
        audit.record(AuditEntry.of(CollectionService.MODULE, "collections", "DISHONORED_CHECK_REDEEMED").object("DishonoredCheck", d.getNoticeNo())
                .transactionRef(r.getReceiptNo()).build());
        return view(d);
    }

    @Transactional(readOnly = true)
    public List<DishonoredView> dishonoredChecks() {
        var visible = access.requireAny(CollectionService.REPORT);
        var inScope = new java.util.HashMap<Long, Boolean>();
        return dishonored.findAllByOrderByReturnedOnDescIdDesc().stream()
                .filter(d -> visible.everything() || inScope.computeIfAbsent(d.getBankAccountId(),
                        b -> banks.findById(b).map(a -> visible.allows(a.getOrgUnitId(), a.getFundCode())).orElse(false)))
                .map(this::view).toList();
    }

    // --- overages and shortages ---

    @Transactional
    public VarianceView recordVariance(VarianceInput in) {
        access.requireAny(VARIANCE);
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT);
        if (!kind.equals("OVERAGE") && !kind.equals("SHORTAGE")) {
            throw new Errors.RuleViolation("INVALID_KIND", "Record an OVERAGE or a SHORTAGE");
        }
        var officer = in.officerId() == null ? null : users.findByPublicId(in.officerId()).orElse(null);
        if (officer == null) {
            throw new Errors.RuleViolation("UNKNOWN_OFFICER", "Choose the collecting officer whose cash was counted");
        }
        if (officer.id() == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-CASH-COUNT", "Another person records the result of your own cash count");
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        var today = clock.today();
        var date = in.countDate() == null ? today : in.countDate();
        if (date.isAfter(today)) {
            throw new Errors.RuleViolation("FUTURE_DATE", "The count cannot be dated in the future");
        }
        var unit = in.orgUnitId() == null ? null : org.unitOn(in.orgUnitId(), date).orElse(null);
        if (unit == null) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the collecting office");
        }
        access.require(VARIANCE, AccessGuard.Scope.of(unit.id(), fund));
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the amount, a positive amount in centavos");
        }
        if (in.explanation() == null || in.explanation().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the officer's explanation or the result of the count");
        }
        var cash = rules.account(CollectionService.EVENT, CollectionService.UNDEPOSITED, fund, null, date);
        var other = rules.account(CollectionService.EVENT, kind.equals("SHORTAGE") ? "OFFICER_SHORTAGE" : "OVERAGE", fund, null, date);
        var text = "Cash " + kind.toLowerCase(Locale.ROOT) + " of " + officer.displayName() + " on the count of " + date;
        var id = UUID.randomUUID();
        var debit = kind.equals("SHORTAGE") ? other : cash;
        var credit = kind.equals("SHORTAGE") ? cash : other;
        var posted = posting.post(new PostingApi.PostingRequest(CollectionService.MODULE, "CASH_" + kind, officer.displayName() + " " + date + " " + id.toString().substring(0, 8),
                "RECORDED", "cash-variance:" + id, date, date,
                false, text, List.of(new PostingApi.Line(debit, fund, unit.publicId(), in.amount(), null, text, null, null),
                        new PostingApi.Line(credit, fund, unit.publicId(), null, in.amount(), text, null, null))));
        var v = variances.save(new CashVariance(kind, officer.id(), fund, unit.id(), date, in.amount(), in.explanation().trim(), posted.journalId(),
                currentUser.requireId(), Instant.from(clock.now())));
        audit.record(AuditEntry.of(CollectionService.MODULE, "collections", "CASH_" + kind + "_RECORDED").object("CashVariance", v.getPublicId().toString())
                .severity(AuditEntry.Severity.HIGH).after(Map.of("officer", officer.displayName(), "amount", in.amount().toPlainString())).build());
        return view(v);
    }

    /** The officer restituted the shortage on an official receipt whose nature PCSO maps to the receivable. */
    @Transactional
    public VarianceView restitute(UUID id, RedeemInput in) {
        access.requireAny(VARIANCE);
        var v = variances.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Cash variance"));
        access.requireRecord(VARIANCE, v.getOrgUnitId(), v.getFundCode(), "Cash variance");
        var r = paidBy(VARIANCE, in.receiptId(), v.getAmount());
        if (variances.existsByRestitutionReceiptId(r.getId())) {
            throw new Errors.Conflict("RECEIPT_USED", "Receipt " + r.getReceiptNo() + " already restituted a shortage");
        }
        v.restituted(r.getId());
        audit.record(AuditEntry.of(CollectionService.MODULE, "collections", "CASH_SHORTAGE_RESTITUTED").object("CashVariance", v.getPublicId().toString())
                .transactionRef(r.getReceiptNo()).build());
        return view(v);
    }

    record Officer(UUID id, String name) {
    }

    /** Who can be counted: active users who issue official receipts, so the recorder needs no right to browse all users. */
    @Transactional(readOnly = true)
    public List<Officer> collectingOfficers() {
        var visible = access.requireAny(VARIANCE);
        // a branch recorder picks among the cashiers of their offices (Inc 164)
        var holders = new java.util.LinkedHashMap<Long, UserDirectory.UserRef>();
        if (visible.everything()) {
            users.holders(CollectionService.ISSUE_RECEIPT, AccessGuard.Scope.ANY).forEach(u -> holders.put(u.id(), u));
        } else {
            for (var reach : visible.reaches()) {
                var units = reach.orgUnitIds() == null ? java.util.Collections.<Long>singleton(null) : reach.orgUnitIds();
                for (var unit : units) {
                    users.holders(CollectionService.ISSUE_RECEIPT, AccessGuard.Scope.of(unit, reach.fundCode())).forEach(u -> holders.put(u.id(), u));
                }
            }
        }
        return holders.values().stream()
                .sorted(java.util.Comparator.comparing(UserDirectory.UserRef::displayName)).map(u -> new Officer(u.publicId(), u.displayName())).toList();
    }

    @Transactional(readOnly = true)
    public List<VarianceView> variances() {
        var visible = access.requireAny(CollectionService.REPORT);
        return variances.findAllByOrderByCountDateDescIdDesc().stream().filter(v -> visible.allows(v.getOrgUnitId(), v.getFundCode())).map(this::view).toList();
    }

    /** An issued receipt for at least {@code amount}, paid in cash or by check. */
    private Receipt paidBy(String permission, UUID receiptId, BigDecimal amount) {
        var r = receiptId == null ? null : receipts.findByPublicId(receiptId).orElse(null);
        if (r == null || !access.scopeOf(permission).allows(r.getOrgUnitId(), r.getFundCode()) || (r.getStatus() != Receipt.Status.ISSUED)) {
            throw new Errors.RuleViolation("UNKNOWN_RECEIPT", "Choose the issued official receipt of the payment");
        }
        if (r.getTotalAmount().compareTo(amount) < 0) {
            throw new Errors.RuleViolation("AMOUNT_SHORT", "Receipt " + r.getReceiptNo() + " is for " + r.getTotalAmount().toPlainString() + "; "
                    + amount.toPlainString() + " is due");
        }
        return r;
    }

    private DishonoredView view(DishonoredCheck d) {
        var r = receipts.findById(d.getReceiptId()).orElseThrow();
        var p = r.getPayments().stream().filter(x -> x.getId() == d.getPaymentId()).findFirst().orElseThrow();
        var bank = banks.findById(d.getBankAccountId()).orElseThrow();
        var redeemed = d.getRedeemedReceiptId() == null ? null : receipts.findById(d.getRedeemedReceiptId()).map(Receipt::getReceiptNo).orElse(null);
        return new DishonoredView(d.getPublicId(), d.getNoticeNo(), r.getReceiptNo(), r.getPayorName(), p.getCheckNo(), p.getCheckBank(), p.getCheckDate(),
                bank.getCode(), d.getReturnedOn(), d.getReason(), d.getAmount(), d.getJournalId(), d.getStatus(), redeemed, d.getRedeemedOn());
    }

    private VarianceView view(CashVariance v) {
        var receipt = v.getRestitutionReceiptId() == null ? null : receipts.findById(v.getRestitutionReceiptId()).map(Receipt::getReceiptNo).orElse(null);
        return new VarianceView(v.getPublicId(), v.getKind(), users.find(v.getOfficerId()).map(UserDirectory.UserRef::displayName).orElse(null),
                v.getFundCode(), org.unit(v.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), v.getCountDate(), v.getAmount(), v.getExplanation(),
                v.getJournalId(), v.getStatus(), receipt);
    }
}

@RestController
@RequestMapping("/api/v1/cash")
class CashExceptionController {

    private final CashExceptionService exceptions;

    CashExceptionController(CashExceptionService exceptions) {
        this.exceptions = exceptions;
    }

    @GetMapping("/dishonored-checks")
    public List<CashExceptionService.DishonoredView> dishonored() {
        return exceptions.dishonoredChecks();
    }

    @PostMapping("/dishonored-checks")
    public CashExceptionService.DishonoredView dishonor(@RequestBody CashExceptionService.DishonorInput b) {
        return exceptions.dishonor(b);
    }

    @PostMapping("/dishonored-checks/{id}/redeem")
    public CashExceptionService.DishonoredView redeem(@PathVariable UUID id, @RequestBody CashExceptionService.RedeemInput b) {
        return exceptions.redeem(id, b);
    }

    @GetMapping("/collecting-officers")
    public List<CashExceptionService.Officer> officers() {
        return exceptions.collectingOfficers();
    }

    @GetMapping("/cash-variances")
    public List<CashExceptionService.VarianceView> variances() {
        return exceptions.variances();
    }

    @PostMapping("/cash-variances")
    public CashExceptionService.VarianceView record(@RequestBody CashExceptionService.VarianceInput b) {
        return exceptions.recordVariance(b);
    }

    @PostMapping("/cash-variances/{id}/restitute")
    public CashExceptionService.VarianceView restitute(@PathVariable UUID id, @RequestBody CashExceptionService.RedeemInput b) {
        return exceptions.restitute(id, b);
    }
}
