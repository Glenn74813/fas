package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Cash management entities (cash schema, V3_0). */
final class CashEntities {
    private CashEntities() {
    }
}

@Entity
@Table(name = "bank_account", schema = "cash")
class BankAccount extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 30)
    private String code;
    @Column(name = "bank_name", nullable = false, updatable = false, length = 200)
    private String bankName;
    @Column(name = "branch", updatable = false, length = 200)
    private String branch;
    @Column(name = "account_name", nullable = false, updatable = false, length = 300)
    private String accountName;
    @Column(name = "account_number", nullable = false, updatable = false, length = 40)
    private String accountNumber;
    @Column(name = "account_type", nullable = false, updatable = false, length = 10)
    private String accountType;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "gl_account_code", nullable = false, updatable = false, length = 50)
    private String glAccountCode;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "ACTIVE";
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected BankAccount() {
    }

    BankAccount(String code, String bankName, String branch, String accountName, String accountNumber, String accountType,
            String fundCode, long orgUnitId, String glAccountCode, Instant now) {
        this.code = code;
        this.bankName = bankName;
        this.branch = branch;
        this.accountName = accountName;
        this.accountNumber = accountNumber;
        this.accountType = accountType;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.glAccountCode = glAccountCode;
        this.createdAt = now;
    }

    void close() {
        if (!active()) {
            throw new Errors.Conflict("BANK_ACCOUNT_CLOSED", "Bank account " + code + " is already closed");
        }
        status = "CLOSED";
    }

    boolean active() {
        return "ACTIVE".equals(status);
    }

    String getCode() {
        return code;
    }

    String getBankName() {
        return bankName;
    }

    String getBranch() {
        return branch;
    }

    String getAccountName() {
        return accountName;
    }

    String getAccountNumber() {
        return accountNumber;
    }

    String getAccountType() {
        return accountType;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getGlAccountCode() {
        return glAccountCode;
    }

    String getStatus() {
        return status;
    }
}

@Entity
@Table(name = "bank_account_request", schema = "cash")
class BankAccountRequest extends BaseEntity {

    enum Kind { OPEN, CLOSE }

    enum Status { PENDING_APPROVAL, APPLIED, REJECTED, WITHDRAWN }

    @Column(name = "bank_account_code", nullable = false, updatable = false, length = 30)
    private String bankAccountCode;
    @Enumerated(EnumType.STRING)
    @Column(name = "change_type", nullable = false, updatable = false, length = 10)
    private Kind kind;
    @Column(name = "payload_json", nullable = false, updatable = false)
    private String payloadJson;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;
    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;

    protected BankAccountRequest() {
    }

    BankAccountRequest(String code, Kind kind, String payloadJson, String reason, long by, Instant now) {
        this.bankAccountCode = code;
        this.kind = kind;
        this.payloadJson = payloadJson;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    void decide(Status outcome, Long by, Instant now) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("REQUEST_STATUS", "Request is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
    }

    String getBankAccountCode() {
        return bankAccountCode;
    }

    Kind getKind() {
        return kind;
    }

    String getPayloadJson() {
        return payloadJson;
    }

    Status getStatus() {
        return status;
    }

    String getReason() {
        return reason;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }
}

@Entity
@Table(name = "order_of_payment", schema = "cash")
class OrderOfPayment extends BaseEntity {

    enum Status { OPEN, PAID, CANCELLED }

    @Column(name = "op_no", nullable = false, unique = true, updatable = false, length = 60)
    private String opNo;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "payor_name", nullable = false, updatable = false, length = 300)
    private String payorName;
    @Column(name = "payor_address", updatable = false, length = 500)
    private String payorAddress;
    @Column(name = "payor_tin", updatable = false, length = 20)
    private String payorTin;
    @Column(name = "op_date", nullable = false, updatable = false)
    private LocalDate opDate;
    @Column(name = "reference", updatable = false, length = 100)
    private String reference;
    @Column(name = "total_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.OPEN;
    @Column(name = "issued_by", nullable = false, updatable = false)
    private long issuedBy;
    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;

    @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
    @JoinColumn(name = "op_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<OpLine> lines = new ArrayList<>();

    protected OrderOfPayment() {
    }

    OrderOfPayment(String opNo, String fundCode, long orgUnitId, String payorName, String payorAddress, String payorTin,
            LocalDate opDate, String reference, List<OpLine> lines, long by, Instant now) {
        this.opNo = opNo;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.payorName = payorName;
        this.payorAddress = payorAddress;
        this.payorTin = payorTin;
        this.opDate = opDate;
        this.reference = reference;
        this.lines.addAll(lines);
        this.totalAmount = lines.stream().map(OpLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.issuedBy = by;
        this.issuedAt = now;
    }

    void paid() {
        require(Status.OPEN);
        status = Status.PAID;
    }

    void reopen() {
        require(Status.PAID);
        status = Status.OPEN;
    }

    void cancel(String reason) {
        require(Status.OPEN);
        status = Status.CANCELLED;
        cancelReason = reason;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("OP_STATUS", "Order of payment " + opNo + " is " + status);
        }
    }

    String getOpNo() {
        return opNo;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getPayorName() {
        return payorName;
    }

    String getPayorAddress() {
        return payorAddress;
    }

    String getPayorTin() {
        return payorTin;
    }

    LocalDate getOpDate() {
        return opDate;
    }

    String getReference() {
        return reference;
    }

    BigDecimal getTotalAmount() {
        return totalAmount;
    }

    Status getStatus() {
        return status;
    }

    long getIssuedBy() {
        return issuedBy;
    }

    String getCancelReason() {
        return cancelReason;
    }

    List<OpLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "order_of_payment_line", schema = "cash")
class OpLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "nature", nullable = false, updatable = false, length = 40)
    private String nature;
    @Column(name = "description", updatable = false, length = 500)
    private String description;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    protected OpLine() {
    }

    OpLine(int lineNo, String nature, String description, BigDecimal amount) {
        this.lineNo = lineNo;
        this.nature = nature;
        this.description = description;
        this.amount = amount;
    }

    int getLineNo() {
        return lineNo;
    }

    String getNature() {
        return nature;
    }

    String getDescription() {
        return description;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

@Entity
@Table(name = "receipt", schema = "cash")
class Receipt extends BaseEntity {

    enum Status { ISSUED, CANCEL_PENDING, CANCELLED, DISHONORED }

    @Column(name = "receipt_no", nullable = false, unique = true, updatable = false, length = 60)
    private String receiptNo;
    @Column(name = "number_allocation_id", nullable = false, updatable = false)
    private UUID numberAllocationId;
    @Column(name = "op_id", nullable = false, updatable = false)
    private long opId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "payor_name", nullable = false, updatable = false, length = 300)
    private String payorName;
    @Column(name = "payor_address", updatable = false, length = 500)
    private String payorAddress;
    @Column(name = "payor_tin", updatable = false, length = 20)
    private String payorTin;
    @Column(name = "receipt_date", nullable = false, updatable = false)
    private LocalDate receiptDate;
    @Column(name = "total_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.ISSUED;
    @Column(name = "cashier_id", nullable = false, updatable = false)
    private long cashierId;
    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "deposit_id")
    private Long depositId;
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;
    @Column(name = "cancel_journal_id")
    private UUID cancelJournalId;

    @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
    @JoinColumn(name = "receipt_id", nullable = false, updatable = false)
    private List<ReceiptPayment> payments = new ArrayList<>();

    protected Receipt() {
    }

    Receipt(String receiptNo, UUID allocationId, OrderOfPayment op, LocalDate date, List<ReceiptPayment> payments, long cashier,
            Instant now) {
        this.receiptNo = receiptNo;
        this.numberAllocationId = allocationId;
        this.opId = op.getId();
        this.fundCode = op.getFundCode();
        this.orgUnitId = op.getOrgUnitId();
        this.payorName = op.getPayorName();
        this.payorAddress = op.getPayorAddress();
        this.payorTin = op.getPayorTin();
        this.receiptDate = date;
        this.totalAmount = op.getTotalAmount();
        this.payments.addAll(payments);
        this.cashierId = cashier;
        this.issuedAt = now;
    }

    void posted(UUID journalId) {
        this.journalId = journalId;
    }

    void deposited(long depositId) {
        if (status != Status.ISSUED || this.depositId != null) {
            throw new Errors.Conflict("RECEIPT_NOT_UNDEPOSITED", "Receipt " + receiptNo + " is not an undeposited issued receipt");
        }
        this.depositId = depositId;
    }

    void cancelRequested(String reason) {
        if (status != Status.ISSUED) {
            throw new Errors.Conflict("RECEIPT_STATUS", "Receipt " + receiptNo + " is " + status);
        }
        if (depositId != null) {
            throw new Errors.RuleViolation("RECEIPT_DEPOSITED", "Receipt " + receiptNo + " is already deposited; it cannot be cancelled");
        }
        status = Status.CANCEL_PENDING;
        cancelReason = reason;
    }

    void cancelled(UUID reversalJournalId) {
        status = Status.CANCELLED;
        cancelJournalId = reversalJournalId;
    }

    void cancelRefused() {
        status = Status.ISSUED;
    }

    /** A deposited check on this receipt was dishonored: the receipt is cancelled per the Notice of Dishonored Checks (GAM Vol. I ch. 5 §32). */
    void dishonored(String reason) {
        if (status != Status.ISSUED || depositId == null) {
            throw new ph.gov.pcso.fas.shared.error.Errors.Conflict("RECEIPT_STATUS", "Receipt " + receiptNo + " is not an issued, deposited receipt");
        }
        status = Status.DISHONORED;
        cancelReason = reason;
    }

    BigDecimal total(String method) {
        return payments.stream().filter(p -> p.getMethod().equals(method)).map(ReceiptPayment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    String getReceiptNo() {
        return receiptNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getOpId() {
        return opId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getPayorName() {
        return payorName;
    }

    String getPayorAddress() {
        return payorAddress;
    }

    String getPayorTin() {
        return payorTin;
    }

    LocalDate getReceiptDate() {
        return receiptDate;
    }

    BigDecimal getTotalAmount() {
        return totalAmount;
    }

    Status getStatus() {
        return status;
    }

    long getCashierId() {
        return cashierId;
    }

    UUID getJournalId() {
        return journalId;
    }

    Long getDepositId() {
        return depositId;
    }

    String getCancelReason() {
        return cancelReason;
    }

    List<ReceiptPayment> getPayments() {
        return payments;
    }
}

@Entity
@Table(name = "receipt_payment", schema = "cash")
class ReceiptPayment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "method", nullable = false, updatable = false, length = 10)
    private String method;

    Long getId() {
        return id;
    }
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "check_no", updatable = false, length = 30)
    private String checkNo;
    @Column(name = "check_bank", updatable = false, length = 200)
    private String checkBank;
    @Column(name = "check_date", updatable = false)
    private LocalDate checkDate;

    protected ReceiptPayment() {
    }

    ReceiptPayment(String method, BigDecimal amount, String checkNo, String checkBank, LocalDate checkDate) {
        this.method = method;
        this.amount = amount;
        this.checkNo = checkNo;
        this.checkBank = checkBank;
        this.checkDate = checkDate;
    }

    String getMethod() {
        return method;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getCheckNo() {
        return checkNo;
    }

    String getCheckBank() {
        return checkBank;
    }

    LocalDate getCheckDate() {
        return checkDate;
    }
}

@Entity
@Table(name = "deposit", schema = "cash")
class Deposit extends BaseEntity {
    @Column(name = "deposit_no", nullable = false, unique = true, updatable = false, length = 60)
    private String depositNo;
    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private long bankAccountId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "deposit_date", nullable = false, updatable = false)
    private LocalDate depositDate;
    @Column(name = "total_cash", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalCash;
    @Column(name = "total_check", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalCheck;
    @Column(name = "total_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount;
    @Column(name = "journal_id", nullable = false)
    private UUID journalId;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "cleared_on")
    private LocalDate clearedOn;
    @Column(name = "cleared_line")
    private UUID clearedLine;

    protected Deposit() {
    }

    Deposit(String depositNo, long bankAccountId, String fundCode, LocalDate date, BigDecimal cash, BigDecimal check,
            UUID journalId, long by, Instant now) {
        this.depositNo = depositNo;
        this.bankAccountId = bankAccountId;
        this.fundCode = fundCode;
        this.depositDate = date;
        this.totalCash = cash;
        this.totalCheck = check;
        this.totalAmount = cash.add(check);
        this.journalId = journalId;
        this.createdBy = by;
        this.createdAt = now;
    }

    void cleared(LocalDate on, UUID line) {
        if (clearedOn != null) {
            throw new Errors.Conflict("DEPOSIT_CLEARED", "Deposit " + depositNo + " was already credited on " + clearedOn);
        }
        clearedOn = on;
        clearedLine = line;
    }

    /** The statement line that credited it was unmatched (bank reconciliation correction). */
    void uncleared() {
        clearedOn = null;
        clearedLine = null;
    }

    LocalDate getClearedOn() {
        return clearedOn;
    }

    String getDepositNo() {
        return depositNo;
    }

    long getBankAccountId() {
        return bankAccountId;
    }

    String getFundCode() {
        return fundCode;
    }

    LocalDate getDepositDate() {
        return depositDate;
    }

    BigDecimal getTotalCash() {
        return totalCash;
    }

    BigDecimal getTotalCheck() {
        return totalCheck;
    }

    BigDecimal getTotalAmount() {
        return totalAmount;
    }

    UUID getJournalId() {
        return journalId;
    }
}

@Entity
@Table(name = "fund_transfer", schema = "cash")
class FundTransfer extends BaseEntity {

    enum Status { PENDING_APPROVAL, POSTED, REJECTED, WITHDRAWN }

    @Column(name = "from_account_id", nullable = false, updatable = false)
    private long fromAccountId;
    @Column(name = "to_account_id", nullable = false, updatable = false)
    private long toAccountId;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "transfer_date", nullable = false, updatable = false)
    private LocalDate transferDate;
    @Column(name = "reference", updatable = false, length = 100)
    private String reference;
    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;

    protected FundTransfer() {
    }

    FundTransfer(long from, long to, BigDecimal amount, LocalDate date, String reference, String reason, long by, Instant now) {
        this.fromAccountId = from;
        this.toAccountId = to;
        this.amount = amount;
        this.transferDate = date;
        this.reference = reference;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    void decide(Status outcome, Long by, Instant now, UUID journal) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("TRANSFER_STATUS", "Transfer is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        journalId = journal;
    }

    long getFromAccountId() {
        return fromAccountId;
    }

    long getToAccountId() {
        return toAccountId;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getTransferDate() {
        return transferDate;
    }

    String getReference() {
        return reference;
    }

    String getReason() {
        return reason;
    }

    Status getStatus() {
        return status;
    }

    UUID getJournalId() {
        return journalId;
    }

    long getRequestedBy() {
        return requestedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }
}

interface BankAccountRepository extends JpaRepository<BankAccount, Long> {
    Optional<BankAccount> findByPublicId(UUID id);

    Optional<BankAccount> findByCode(String code);

    boolean existsByBankNameAndAccountNumber(String bankName, String accountNumber);

    List<BankAccount> findAllByOrderByCodeAsc();
}

interface BankAccountRequestRepository extends JpaRepository<BankAccountRequest, Long> {
    Optional<BankAccountRequest> findByPublicId(UUID id);

    boolean existsByBankAccountCodeAndStatus(String code, BankAccountRequest.Status status);

    List<BankAccountRequest> findByStatusOrderByRequestedAtAsc(BankAccountRequest.Status status);
}

interface OrderOfPaymentRepository extends JpaRepository<OrderOfPayment, Long> {
    Optional<OrderOfPayment> findByPublicId(UUID id);

    Optional<OrderOfPayment> findByOpNo(String opNo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OrderOfPayment o where o.id = :id")
    Optional<OrderOfPayment> lockById(@Param("id") long id);

    @Query("""
            select o from OrderOfPayment o
            where (:status is null or o.status = :status) and o.opDate between :from and :to order by o.opDate desc, o.id desc
            """)
    List<OrderOfPayment> search(@Param("status") OrderOfPayment.Status status, @Param("from") LocalDate from,
            @Param("to") LocalDate to, org.springframework.data.domain.Pageable page);
}

interface ReceiptRepository extends JpaRepository<Receipt, Long> {
    Optional<Receipt> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Receipt r where r.publicId in :ids")
    List<Receipt> lockByPublicIds(@Param("ids") Collection<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Receipt r where r.publicId = :id")
    Optional<Receipt> lockByPublicId(@Param("id") UUID id);

    @Query("""
            select r from Receipt r where r.status = 'ISSUED' and r.depositId is null
              and (:fund is null or r.fundCode = :fund) order by r.receiptDate, r.id
            """)
    List<Receipt> undeposited(@Param("fund") String fund);

    @Query("select r from Receipt r where r.receiptDate between :from and :to order by r.receiptDate, r.id")
    List<Receipt> between(@Param("from") LocalDate from, @Param("to") LocalDate to);

    List<Receipt> findByDepositId(long depositId);
}

interface DepositRepository extends JpaRepository<Deposit, Long> {
    Optional<Deposit> findByPublicId(UUID id);

    Optional<Deposit> findByClearedLine(UUID line);

    @Query("select d from Deposit d where d.depositDate between :from and :to order by d.depositDate, d.id")
    List<Deposit> between(@Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("select d from Deposit d where d.bankAccountId = :bank and d.clearedOn is null and d.depositDate <= :d order by d.depositDate, d.id")
    List<Deposit> inTransit(@Param("bank") long bank, @Param("d") LocalDate asOf);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Deposit d where d.publicId = :id")
    Optional<Deposit> lockByPublicId(@Param("id") UUID id);
}

interface FundTransferRepository extends JpaRepository<FundTransfer, Long> {
    Optional<FundTransfer> findByPublicId(UUID id);

    List<FundTransfer> findAllByOrderByRequestedAtDesc();
}
