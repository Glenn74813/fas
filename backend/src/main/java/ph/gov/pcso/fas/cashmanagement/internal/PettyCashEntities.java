package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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

/** Petty cash entities (cash schema, V3_2). */
final class PettyCashEntities {
    private PettyCashEntities() {
    }
}

@Entity
@Table(name = "petty_cash_fund", schema = "cash")
class PettyCashFund extends BaseEntity {
    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 30)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "custodian_id", nullable = false)
    private long custodianId;
    @Column(name = "payee_supplier_id", nullable = false)
    private long payeeSupplierId;
    @Column(name = "gl_account_code", nullable = false, updatable = false, length = 50)
    private String glAccountCode;
    @Column(name = "imprest_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal imprestAmount;
    /** PENDING until the fund's setting up is approved through the workflow (increment 72), then ACTIVE (or REJECTED). */
    @Column(name = "status", nullable = false, length = 10)
    private String status = "PENDING";
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "approved_by")
    private Long approvedBy;
    @Column(name = "approved_at")
    private Instant approvedAt;

    protected PettyCashFund() {
    }

    void approved(long by, Instant now) {
        if (!"PENDING".equals(status)) {
            throw new Errors.Conflict("FUND_STATUS", "Petty cash fund " + code + " is " + status + ", not waiting for approval");
        }
        status = "ACTIVE";
        approvedBy = by;
        approvedAt = now;
    }

    void rejected() {
        if ("PENDING".equals(status)) {
            status = "REJECTED";
        }
    }

    long getCreatedBy() {
        return createdBy;
    }

    Long getApprovedBy() {
        return approvedBy;
    }

    PettyCashFund(String code, String name, String fundCode, long orgUnitId, long custodianId, long payeeSupplierId, String glAccountCode,
            BigDecimal imprest, long by, Instant now) {
        this.code = code;
        this.name = name;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.custodianId = custodianId;
        this.payeeSupplierId = payeeSupplierId;
        this.glAccountCode = glAccountCode;
        this.imprestAmount = imprest;
        this.createdBy = by;
        this.createdAt = now;
    }

    boolean active() {
        return "ACTIVE".equals(status);
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    long getCustodianId() {
        return custodianId;
    }

    long getPayeeSupplierId() {
        return payeeSupplierId;
    }

    String getGlAccountCode() {
        return glAccountCode;
    }

    BigDecimal getImprestAmount() {
        return imprestAmount;
    }

    String getStatus() {
        return status;
    }
}

@Entity
@Table(name = "petty_cash_voucher", schema = "cash")
class PettyCashVoucher extends BaseEntity {

    enum Status { ISSUED, REPLENISHMENT_PENDING, REPLENISHED, CANCELLED }

    /** EXPENSE: paid against receipts given at once; ADVANCE: cash given first and liquidated with receipts later (TOR 17.1). */
    enum Kind { EXPENSE, ADVANCE }

    @Column(name = "pcv_no", nullable = false, unique = true, updatable = false, length = 60)
    private String pcvNo;
    @Column(name = "number_allocation_id", nullable = false, updatable = false)
    private UUID numberAllocationId;
    @Column(name = "fund_id", nullable = false, updatable = false)
    private long fundId;
    @Column(name = "pcv_date", nullable = false, updatable = false)
    private LocalDate pcvDate;
    @Column(name = "payee", nullable = false, updatable = false, length = 300)
    private String payee;
    @Column(name = "purpose", nullable = false, updatable = false, length = 1000)
    private String purpose;
    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 25)
    private Status status = Status.ISSUED;
    @Column(name = "replenishment_dv")
    private UUID replenishmentDv;
    @Column(name = "issued_by", nullable = false, updatable = false)
    private long issuedBy;
    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private Kind kind = Kind.EXPENSE;
    @Column(name = "liquidated_on")
    private LocalDate liquidatedOn;
    @Column(name = "liquidated_by")
    private Long liquidatedBy;
    @Column(name = "expense_total", precision = 19, scale = 4)
    private BigDecimal expenseTotal;
    @Column(name = "refund_amount", precision = 19, scale = 4)
    private BigDecimal refundAmount;
    @Column(name = "additional_amount", precision = 19, scale = 4)
    private BigDecimal additionalAmount;
    @Column(name = "replenished_on")
    private LocalDate replenishedOn;
    @Column(name = "cancelled_on")
    private LocalDate cancelledOn;

    protected PettyCashVoucher() {
    }

    PettyCashVoucher kind(Kind k) {
        this.kind = k;
        return this;
    }

    /** The receipts matched to the voucher: unspent cash returned to the fund, or the overspend paid out of it (TOR 17.1). */
    void liquidated(BigDecimal expenses, LocalDate on, long by) {
        require(Status.ISSUED);
        if (liquidatedOn != null) {
            throw new Errors.Conflict("PCV_LIQUIDATED", "Petty cash voucher " + pcvNo + " was liquidated on " + liquidatedOn);
        }
        var diff = amount.subtract(expenses);
        expenseTotal = expenses;
        refundAmount = diff.signum() > 0 ? diff : BigDecimal.ZERO;
        additionalAmount = diff.signum() < 0 ? diff.negate() : BigDecimal.ZERO;
        liquidatedOn = on;
        liquidatedBy = by;
    }

    boolean liquidated() {
        return liquidatedOn != null;
    }

    /** What the voucher has taken out of the fund: the cash given until liquidated, then the receipts. */
    BigDecimal cashOut() {
        return liquidatedOn == null ? amount : expenseTotal;
    }

    PettyCashVoucher(String pcvNo, UUID allocation, long fundId, LocalDate date, String payee, String purpose, String accountCode,
            BigDecimal amount, long by, Instant now) {
        this.pcvNo = pcvNo;
        this.numberAllocationId = allocation;
        this.fundId = fundId;
        this.pcvDate = date;
        this.payee = payee;
        this.purpose = purpose;
        this.accountCode = accountCode;
        this.amount = amount;
        this.issuedBy = by;
        this.issuedAt = now;
    }

    void replenishing(UUID dv) {
        require(Status.ISSUED);
        status = Status.REPLENISHMENT_PENDING;
        replenishmentDv = dv;
    }

    void replenished(LocalDate on) {
        require(Status.REPLENISHMENT_PENDING);
        status = Status.REPLENISHED;
        replenishedOn = on;
    }

    void replenishmentWithdrawn() {
        require(Status.REPLENISHMENT_PENDING);
        status = Status.ISSUED;
        replenishmentDv = null;
    }

    void cancel(String reason, LocalDate on) {
        require(Status.ISSUED);
        status = Status.CANCELLED;
        cancelReason = reason;
        cancelledOn = on;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("PCV_STATUS", "Petty cash voucher " + pcvNo + " is " + status);
        }
    }

    String getPcvNo() {
        return pcvNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getFundId() {
        return fundId;
    }

    LocalDate getPcvDate() {
        return pcvDate;
    }

    String getPayee() {
        return payee;
    }

    String getPurpose() {
        return purpose;
    }

    String getAccountCode() {
        return accountCode;
    }

    BigDecimal getAmount() {
        return amount;
    }

    Status getStatus() {
        return status;
    }

    UUID getReplenishmentDv() {
        return replenishmentDv;
    }

    String getCancelReason() {
        return cancelReason;
    }

    Instant getIssuedAt() {
        return issuedAt;
    }

    Kind getKind() {
        return kind;
    }

    LocalDate getLiquidatedOn() {
        return liquidatedOn;
    }

    BigDecimal getExpenseTotal() {
        return expenseTotal;
    }

    BigDecimal getRefundAmount() {
        return refundAmount;
    }

    BigDecimal getAdditionalAmount() {
        return additionalAmount;
    }

    LocalDate getReplenishedOn() {
        return replenishedOn;
    }

    LocalDate getCancelledOn() {
        return cancelledOn;
    }
}

/** A receipt recorded against a petty cash voucher by its PCV number (TOR 17.1; V13_2). */
@Entity
@Table(name = "petty_cash_expense", schema = "cash")
class PettyCashExpense extends BaseEntity {

    enum ReceiptType { OFFICIAL_RECEIPT, SALES_INVOICE, CASH_INVOICE, CERTIFICATION, NONE }

    @Column(name = "voucher_id", nullable = false, updatable = false)
    private long voucherId;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "expense_date", nullable = false, updatable = false)
    private LocalDate expenseDate;
    @Enumerated(EnumType.STRING)
    @Column(name = "receipt_type", nullable = false, updatable = false, length = 20)
    private ReceiptType receiptType;
    @Column(name = "receipt_no", updatable = false, length = 60)
    private String receiptNo;
    @Column(name = "supplier_name", nullable = false, updatable = false, length = 300)
    private String supplierName;
    @Column(name = "supplier_tin", updatable = false, length = 20)
    private String supplierTin;
    @Column(name = "particulars", nullable = false, updatable = false, length = 1000)
    private String particulars;
    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "recorded_by", nullable = false, updatable = false)
    private long recordedBy;
    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    protected PettyCashExpense() {
    }

    PettyCashExpense(long voucherId, int lineNo, LocalDate expenseDate, ReceiptType receiptType, String receiptNo, String supplierName,
            String supplierTin, String particulars, String accountCode, BigDecimal amount, long by, Instant now) {
        this.voucherId = voucherId;
        this.lineNo = lineNo;
        this.expenseDate = expenseDate;
        this.receiptType = receiptType;
        this.receiptNo = receiptNo;
        this.supplierName = supplierName;
        this.supplierTin = supplierTin;
        this.particulars = particulars;
        this.accountCode = accountCode;
        this.amount = amount;
        this.recordedBy = by;
        this.recordedAt = now;
    }

    long getVoucherId() {
        return voucherId;
    }

    int getLineNo() {
        return lineNo;
    }

    LocalDate getExpenseDate() {
        return expenseDate;
    }

    ReceiptType getReceiptType() {
        return receiptType;
    }

    String getReceiptNo() {
        return receiptNo;
    }

    String getSupplierName() {
        return supplierName;
    }

    String getSupplierTin() {
        return supplierTin;
    }

    String getParticulars() {
        return particulars;
    }

    String getAccountCode() {
        return accountCode;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

/** A replenishment of a petty cash fund and its computation (TOR 17.2; V13_2). */
@Entity
@Table(name = "petty_cash_replenishment", schema = "cash")
class PettyCashReplenishment extends BaseEntity {
    @Column(name = "fund_id", nullable = false, updatable = false)
    private long fundId;
    @Column(name = "dv_id", nullable = false, updatable = false)
    private UUID dvId;
    @Column(name = "requested_on", nullable = false, updatable = false)
    private LocalDate requestedOn;
    @Column(name = "imprest", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal imprest;
    @Column(name = "balance_before", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal balanceBefore;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "balance_after", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal balanceAfter;
    @Column(name = "advances_out", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal advancesOut;
    @Column(name = "voucher_count", nullable = false, updatable = false)
    private int voucherCount;
    @Column(name = "cash_counted", updatable = false, precision = 19, scale = 4)
    private BigDecimal cashCounted;
    @Column(name = "count_variance", updatable = false, precision = 19, scale = 4)
    private BigDecimal countVariance;
    @Column(name = "count_note", updatable = false, length = 1000)
    private String countNote;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "PENDING";
    @Column(name = "released_on")
    private LocalDate releasedOn;
    @Column(name = "balance_released", precision = 19, scale = 4)
    private BigDecimal balanceReleased;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    protected PettyCashReplenishment() {
    }

    PettyCashReplenishment(long fundId, UUID dvId, LocalDate requestedOn, BigDecimal imprest, BigDecimal balanceBefore, BigDecimal amount,
            BigDecimal advancesOut, int voucherCount, BigDecimal cashCounted, String countNote, long by, Instant now) {
        this.fundId = fundId;
        this.dvId = dvId;
        this.requestedOn = requestedOn;
        this.imprest = imprest;
        this.balanceBefore = balanceBefore;
        this.amount = amount;
        this.balanceAfter = balanceBefore.add(amount);
        this.advancesOut = advancesOut;
        this.voucherCount = voucherCount;
        this.cashCounted = cashCounted;
        this.countVariance = cashCounted == null ? null : cashCounted.subtract(balanceBefore);
        this.countNote = countNote;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    void released(LocalDate on, BigDecimal balance) {
        if ("PENDING".equals(status)) {
            status = "RELEASED";
            releasedOn = on;
            balanceReleased = balance;
        }
    }

    void withdrawn() {
        if ("PENDING".equals(status)) {
            status = "WITHDRAWN";
        }
    }

    long getFundId() {
        return fundId;
    }

    UUID getDvId() {
        return dvId;
    }

    LocalDate getRequestedOn() {
        return requestedOn;
    }

    BigDecimal getImprest() {
        return imprest;
    }

    BigDecimal getBalanceBefore() {
        return balanceBefore;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getBalanceAfter() {
        return balanceAfter;
    }

    BigDecimal getAdvancesOut() {
        return advancesOut;
    }

    int getVoucherCount() {
        return voucherCount;
    }

    BigDecimal getCashCounted() {
        return cashCounted;
    }

    BigDecimal getCountVariance() {
        return countVariance;
    }

    String getCountNote() {
        return countNote;
    }

    String getStatus() {
        return status;
    }

    LocalDate getReleasedOn() {
        return releasedOn;
    }

    BigDecimal getBalanceReleased() {
        return balanceReleased;
    }
}

interface PettyCashExpenseRepository extends JpaRepository<PettyCashExpense, Long> {
    List<PettyCashExpense> findByVoucherIdOrderByLineNoAsc(long voucherId);

    List<PettyCashExpense> findByReceiptNo(String receiptNo);
}

interface PettyCashReplenishmentRepository extends JpaRepository<PettyCashReplenishment, Long> {
    Optional<PettyCashReplenishment> findByDvId(UUID dvId);

    List<PettyCashReplenishment> findByFundIdOrderByRequestedOnDescIdDesc(long fundId);
}

interface PettyCashFundRepository extends JpaRepository<PettyCashFund, Long> {
    Optional<PettyCashFund> findByPublicId(UUID id);

    Optional<PettyCashFund> findByCode(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from PettyCashFund f where f.publicId = :id")
    Optional<PettyCashFund> lockByPublicId(@Param("id") UUID id);

    List<PettyCashFund> findAllByOrderByCodeAsc();
}

interface PettyCashVoucherRepository extends JpaRepository<PettyCashVoucher, Long> {
    Optional<PettyCashVoucher> findByPublicId(UUID id);

    Optional<PettyCashVoucher> findByPcvNo(String pcvNo);

    List<PettyCashVoucher> findByFundIdAndPcvDateBetweenOrderByPcvDateAscIdAsc(long fundId, LocalDate from, LocalDate to);

    List<PettyCashVoucher> findByFundIdOrderByPcvDateAscIdAsc(long fundId);

    List<PettyCashVoucher> findByFundIdAndStatusOrderByPcvDateAscIdAsc(long fundId, PettyCashVoucher.Status status);

    List<PettyCashVoucher> findByReplenishmentDv(UUID dv);

    @Query("""
            select coalesce(sum(v.amount), 0) from PettyCashVoucher v
            where v.fundId = :fund and v.pcvDate <= :d and v.status in :statuses
            """)
    BigDecimal total(@Param("fund") long fund, @Param("d") LocalDate asOf, @Param("statuses") Collection<PettyCashVoucher.Status> statuses);
}
