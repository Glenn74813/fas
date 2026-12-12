package ph.gov.pcso.fas.accountspayable.internal;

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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Accounts payable entities (ap schema, V3_1). */
final class ApEntities {
    private ApEntities() {
    }
}

@Entity
@Table(name = "disbursement_voucher", schema = "ap")
class DisbursementVoucher extends BaseEntity {

    enum Status { DRAFT, PENDING_APPROVAL, APPROVED, PAID, CANCEL_PENDING, CANCELLED, REJECTED }

    @Column(name = "dv_no", length = 60)
    private String dvNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "fund_code", nullable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "supplier_id", nullable = false)
    private long supplierId;
    @Column(name = "payee_name", nullable = false, length = 300)
    private String payeeName;
    @Column(name = "dv_date", nullable = false)
    private LocalDate dvDate;
    @Column(name = "particulars", nullable = false, length = 2000)
    private String particulars;
    @Column(name = "gross_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal grossAmount = BigDecimal.ZERO;
    @Column(name = "tax_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal taxAmount = BigDecimal.ZERO;
    @Column(name = "net_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal netAmount = BigDecimal.ZERO;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.DRAFT;
    @Column(name = "budget_acknowledgement", length = 1000)
    private String budgetAcknowledgement;
    /** The approved tax exemption the withholding was computed under (TOR 11.3), if any. */
    @Column(name = "tax_exemption_id")
    private Long taxExemptionId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "prepared_at", nullable = false, updatable = false)
    private Instant preparedAt;
    @Column(name = "approved_by")
    private Long approvedBy;
    @Column(name = "approved_at")
    private Instant approvedAt;
    @Column(name = "payable_account", length = 50)
    private String payableAccount;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "cancel_journal_id")
    private UUID cancelJournalId;
    @Column(name = "workflow_instance_id")
    private UUID workflowInstanceId;
    @Column(name = "paid_at")
    private Instant paidAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;
    @Column(name = "invoice_id", updatable = false)
    private Long invoiceId;
    @Column(name = "claim_type", length = 30)
    private String claimType;
    @Column(name = "penalty_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal penaltyAmount = BigDecimal.ZERO;
    @Column(name = "penalty_account", length = 50)
    private String penaltyAccount;
    @Column(name = "currency_code", length = 3)
    private String currencyCode;
    @Column(name = "fx_rate", precision = 19, scale = 8)
    private BigDecimal fxRate;
    @Column(name = "fx_rate_date")
    private LocalDate fxRateDate;
    @Column(name = "fx_rate_reason", length = 500)
    private String fxRateReason;
    @Column(name = "fc_gross", precision = 19, scale = 4)
    private BigDecimal fcGross;
    @Column(name = "fc_net", precision = 19, scale = 4)
    private BigDecimal fcNet;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "dv_id", nullable = false, updatable = false)
    private List<DvBilling> billings = new ArrayList<>();

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "dv_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<DvLine> lines = new ArrayList<>();

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "dv_id", nullable = false, updatable = false)
    private List<DvTax> taxes = new ArrayList<>();

    protected DisbursementVoucher() {
    }

    DisbursementVoucher(long preparedBy, Instant now) {
        this.preparedBy = preparedBy;
        this.preparedAt = now;
    }

    /** A voucher paying a matched supplier invoice (TOR 13.4); its lines were charged to the budget at receipt. */
    DisbursementVoucher(long preparedBy, Instant now, long invoiceId) {
        this(preparedBy, now);
        this.invoiceId = invoiceId;
    }

    Long getInvoiceId() {
        return invoiceId;
    }

    String getClaimType() {
        return claimType;
    }

    /** The kind of claim, which sets the supporting documents it needs (setting ap.claim-types); open until approval. */
    void claimType(String code) {
        if (status != Status.DRAFT && status != Status.PENDING_APPROVAL) {
            throw new ph.gov.pcso.fas.shared.error.Errors.Conflict("DV_STATUS", "The kind of claim can change only before approval");
        }
        claimType = code;
    }

    /** An approved late-delivery penalty (TOR 13.13) withheld from what is paid and credited to {@code account}. */
    void withholdPenalty(BigDecimal amount, String account) {
        require(Status.DRAFT);
        penaltyAmount = amount;
        penaltyAccount = account;
        netAmount = grossAmount.subtract(taxAmount).subtract(penaltyAmount);
        if (netAmount.signum() <= 0) {
            throw new Errors.RuleViolation("NET_NOT_POSITIVE", "The penalty leaves nothing to pay");
        }
    }

    BigDecimal getPenaltyAmount() {
        return penaltyAmount;
    }

    String getPenaltyAccount() {
        return penaltyAccount;
    }

    /** Replaces a draft's content (call {@link #clearChildren} and flush first when editing). */
    void edit(String fundCode, long orgUnitId, long supplierId, String payeeName, LocalDate dvDate, String particulars,
            List<DvBilling> billings, List<DvLine> lines) {
        require(Status.DRAFT);
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.supplierId = supplierId;
        this.payeeName = payeeName;
        this.dvDate = dvDate;
        this.particulars = particulars;
        this.billings.addAll(billings);
        this.lines.addAll(lines);
        this.grossAmount = lines.stream().map(DvLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.taxAmount = BigDecimal.ZERO;
        this.netAmount = grossAmount;
    }

    /** The voucher's foreign currency (TOR 1.14): null for pesos; the PHP amounts were translated at {@code rate}. */
    void foreign(String currency, BigDecimal rate, LocalDate rateDate, String reason, BigDecimal gross) {
        require(Status.DRAFT);
        currencyCode = currency;
        fxRate = currency == null ? null : rate;
        fxRateDate = currency == null ? null : rateDate;
        fxRateReason = currency == null ? null : reason;
        fcGross = currency == null ? null : gross;
        fcNet = fcGross;
    }

    /** The foreign amount payable to the supplier: gross less the pesos withheld, translated back at the voucher's rate. */
    void foreignNet(BigDecimal net) {
        fcNet = net;
    }

    String getCurrencyCode() {
        return currencyCode == null ? null : currencyCode.trim();
    }

    BigDecimal getFxRate() {
        return fxRate;
    }

    LocalDate getFxRateDate() {
        return fxRateDate;
    }

    String getFxRateReason() {
        return fxRateReason;
    }

    BigDecimal getFcGross() {
        return fcGross;
    }

    BigDecimal getFcNet() {
        return fcNet;
    }

    void clearChildren() {
        require(Status.DRAFT);
        billings.clear();
        lines.clear();
        taxes.clear();
    }

    void submitted(String dvNo, UUID allocationId, List<DvTax> computed, String budgetAck, UUID instance) {
        require(Status.DRAFT);
        if (this.dvNo == null) {
            this.dvNo = dvNo;
            this.numberAllocationId = allocationId;
        }
        taxes.clear();
        taxes.addAll(computed);
        taxAmount = computed.stream().map(DvTax::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        netAmount = grossAmount.subtract(taxAmount).subtract(penaltyAmount);
        if (netAmount.signum() <= 0) {
            throw new Errors.RuleViolation("NET_NOT_POSITIVE", "Taxes withheld and penalties leave nothing to pay");
        }
        budgetAcknowledgement = budgetAck;
        workflowInstanceId = instance;
        status = Status.PENDING_APPROVAL;
    }

    void approved(Long by, Instant now, UUID journal, String payableAccount) {
        require(Status.PENDING_APPROVAL);
        approvedBy = by;
        approvedAt = now;
        journalId = journal;
        this.payableAccount = payableAccount;
        status = Status.APPROVED;
    }

    void returned(String reason) {
        require(Status.PENDING_APPROVAL);
        status = Status.DRAFT;
        decisionReason = "Returned: " + reason;
        workflowInstanceId = null;
    }

    void rejected(String reason) {
        require(Status.PENDING_APPROVAL);
        status = Status.REJECTED;
        decisionReason = reason;
    }

    void cancelDraft(String reason) {
        require(Status.DRAFT);
        status = Status.CANCELLED;
        decisionReason = reason;
    }

    void cancelRequested(String reason, UUID instance) {
        require(Status.APPROVED);
        status = Status.CANCEL_PENDING;
        decisionReason = reason;
        workflowInstanceId = instance;
    }

    void cancelled(UUID reversal) {
        require(Status.CANCEL_PENDING);
        status = Status.CANCELLED;
        cancelJournalId = reversal;
    }

    void cancelRefused() {
        require(Status.CANCEL_PENDING);
        status = Status.APPROVED;
    }

    @Column(name = "payment_method", length = 10)
    private String paymentMethod;
    @Column(name = "payment_ref", length = 60)
    private String paymentRef;
    @Column(name = "payment_reopened", nullable = false)
    private int paymentReopened;

    /** The voucher is being paid by check or in cash; it cannot be paid another way meanwhile. */
    void claimPayment(String method, String ref) {
        require(Status.APPROVED);
        if (paymentMethod != null) {
            throw new Errors.Conflict("DV_PAYMENT_IN_PROGRESS", "Voucher " + dvNo + " is already being paid by " + paymentMethod.toLowerCase()
                    + " (" + paymentRef + ")");
        }
        paymentMethod = method;
        paymentRef = ref;
    }

    /** The payment was withdrawn (e.g. the check was cancelled): the voucher can be paid again. */
    void releasePayment(String ref) {
        if (paymentRef != null && paymentRef.equals(ref)) {
            paymentMethod = null;
            paymentRef = null;
        }
    }

    String getPaymentMethod() {
        return paymentMethod;
    }

    String getPaymentRef() {
        return paymentRef;
    }

    void paid(Instant now) {
        require(Status.APPROVED);
        status = Status.PAID;
        paidAt = now;
    }

    /**
     * Increment 110 (TOR 15.10): the released check that paid it was voided, returned uncashed; the voucher awaits payment
     * again and can be paid anew.
     */
    void paymentVoided(String ref) {
        require(Status.PAID);
        if (paymentRef != null && ref != null && !paymentRef.equals(ref)) {
            throw new Errors.Conflict("DV_PAYMENT_REF", "Voucher " + dvNo + " was paid by " + paymentRef + ", not " + ref);
        }
        status = Status.APPROVED;
        paidAt = null;
        paymentMethod = null;
        paymentRef = null;
        paymentReopened++;
    }

    int getPaymentReopened() {
        return paymentReopened;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("DV_STATUS", "Voucher " + (dvNo == null ? "(draft)" : dvNo) + " is " + status + ", expected " + s);
        }
    }

    String getDvNo() {
        return dvNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    long getSupplierId() {
        return supplierId;
    }

    String getPayeeName() {
        return payeeName;
    }

    Instant getApprovedAt() {
        return approvedAt;
    }

    LocalDate getDvDate() {
        return dvDate;
    }

    String getParticulars() {
        return particulars;
    }

    BigDecimal getGrossAmount() {
        return grossAmount;
    }

    BigDecimal getTaxAmount() {
        return taxAmount;
    }

    BigDecimal getNetAmount() {
        return netAmount;
    }

    Status getStatus() {
        return status;
    }

    String getBudgetAcknowledgement() {
        return budgetAcknowledgement;
    }

    Long getTaxExemptionId() {
        return taxExemptionId;
    }

    void setTaxExemptionId(Long taxExemptionId) {
        this.taxExemptionId = taxExemptionId;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    Instant getPreparedAt() {
        return preparedAt;
    }

    Long getApprovedBy() {
        return approvedBy;
    }

    String getPayableAccount() {
        return payableAccount;
    }

    UUID getJournalId() {
        return journalId;
    }

    UUID getWorkflowInstanceId() {
        return workflowInstanceId;
    }

    Instant getPaidAt() {
        return paidAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<DvBilling> getBillings() {
        return billings;
    }

    List<DvLine> getLines() {
        return lines;
    }

    List<DvTax> getTaxes() {
        return taxes;
    }
}

@Entity
@Table(name = "dv_billing", schema = "ap")
class DvBilling {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "invoice_no", nullable = false, length = 60)
    private String invoiceNo;
    @Column(name = "invoice_date", nullable = false)
    private LocalDate invoiceDate;
    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "description", length = 500)
    private String description;
    @Column(name = "fc_amount", precision = 19, scale = 4)
    private BigDecimal fcAmount;

    protected DvBilling() {
    }

    DvBilling foreign(BigDecimal amount) {
        fcAmount = amount;
        return this;
    }

    BigDecimal getFcAmount() {
        return fcAmount;
    }

    DvBilling(String invoiceNo, LocalDate invoiceDate, BigDecimal amount, String description) {
        this.invoiceNo = invoiceNo;
        this.invoiceDate = invoiceDate;
        this.amount = amount;
        this.description = description;
    }

    String getInvoiceNo() {
        return invoiceNo;
    }

    LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getDescription() {
        return description;
    }
}

@Entity
@Table(name = "dv_line", schema = "ap")
class DvLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false)
    private int lineNo;
    @Column(name = "account_code", nullable = false, length = 50)
    private String accountCode;
    @Column(name = "description", length = 500)
    private String description;
    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "budget_line_id")
    private UUID budgetLineId;
    @Column(name = "pre_charged", nullable = false)
    private boolean preCharged;
    @Column(name = "fc_amount", precision = 19, scale = 4)
    private BigDecimal fcAmount;

    protected DvLine() {
    }

    DvLine foreign(BigDecimal amount) {
        fcAmount = amount;
        return this;
    }

    BigDecimal getFcAmount() {
        return fcAmount;
    }

    /** A line whose budget moved to actual when the goods were accepted (IAR); the voucher does not charge it again. */
    static DvLine preCharged(int lineNo, String accountCode, String description, BigDecimal amount, UUID budgetLineId) {
        var l = new DvLine(lineNo, accountCode, description, amount);
        l.budgetLineId = budgetLineId;
        l.preCharged = true;
        return l;
    }

    boolean isPreCharged() {
        return preCharged;
    }

    DvLine(int lineNo, String accountCode, String description, BigDecimal amount) {
        this.lineNo = lineNo;
        this.accountCode = accountCode;
        this.description = description;
        this.amount = amount;
    }

    void charged(UUID budgetLineId) {
        this.budgetLineId = budgetLineId;
    }

    int getLineNo() {
        return lineNo;
    }

    String getAccountCode() {
        return accountCode;
    }

    String getDescription() {
        return description;
    }

    BigDecimal getAmount() {
        return amount;
    }

    UUID getBudgetLineId() {
        return budgetLineId;
    }
}

@Entity
@Table(name = "dv_tax", schema = "ap")
class DvTax {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tax_code", nullable = false, length = 30)
    private String taxCode;
    @Column(name = "description", nullable = false, length = 200)
    private String description;
    @Column(name = "base_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal baseAmount;
    @Column(name = "rate", nullable = false, precision = 9, scale = 6)
    private BigDecimal rate;
    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    protected DvTax() {
    }

    DvTax(String taxCode, String description, BigDecimal base, BigDecimal rate, BigDecimal amount) {
        this.taxCode = taxCode;
        this.description = description;
        this.baseAmount = base;
        this.rate = rate;
        this.amount = amount;
    }

    String getTaxCode() {
        return taxCode;
    }

    String getDescription() {
        return description;
    }

    BigDecimal getBaseAmount() {
        return baseAmount;
    }

    BigDecimal getRate() {
        return rate;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

interface DisbursementVoucherRepository extends JpaRepository<DisbursementVoucher, Long> {
    Optional<DisbursementVoucher> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DisbursementVoucher d where d.publicId = :id")
    Optional<DisbursementVoucher> lockByPublicId(@Param("id") UUID id);

    @Query("""
            select d from DisbursementVoucher d
            where (:status is null or d.status = :status) and (:fund is null or d.fundCode = :fund)
              and (:supplier is null or d.supplierId = :supplier) and d.dvDate between :from and :to
            order by d.dvDate desc, d.id desc
            """)
    List<DisbursementVoucher> search(@Param("status") DisbursementVoucher.Status status, @Param("fund") String fund,
            @Param("supplier") Long supplier, @Param("from") LocalDate from, @Param("to") LocalDate to,
            org.springframework.data.domain.Pageable page);

    @Query(value = """
            select d from DisbursementVoucher d
            where (:status is null or d.status = :status) and (:fund is null or d.fundCode = :fund)
              and (:supplier is null or d.supplierId = :supplier) and d.dvDate between :from and :to
            """)
    org.springframework.data.domain.Page<DisbursementVoucher> searchPage(@Param("status") DisbursementVoucher.Status status, @Param("fund") String fund,
            @Param("supplier") Long supplier, @Param("from") LocalDate from, @Param("to") LocalDate to, org.springframework.data.domain.Pageable page);

    List<DisbursementVoucher> findByStatusOrderByDvDateAsc(DisbursementVoucher.Status status);

    List<DisbursementVoucher> findBySupplierIdAndStatusInOrderByDvDateAsc(long supplierId, List<DisbursementVoucher.Status> statuses);
}
