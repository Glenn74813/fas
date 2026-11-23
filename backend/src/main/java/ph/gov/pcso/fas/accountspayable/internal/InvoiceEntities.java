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

/** Supplier invoices and the three-way match (ap schema, V4_2). */
final class InvoiceEntities {
    private InvoiceEntities() {
    }
}

/** A supplier's invoice against a PO, matched with the PO and the accepted deliveries (TOR 13.3). */
@Entity
@Table(name = "supplier_invoice", schema = "ap")
class SupplierInvoice extends BaseEntity {

    enum Status { DRAFT, PENDING_APPROVAL, APPROVED, VOUCHERED, PAID, REJECTED, CANCELLED }

    enum Match { MATCHED, EXCEPTION }

    @Column(name = "supplier_id", nullable = false, updatable = false)
    private long supplierId;
    @Column(name = "po_id", nullable = false, updatable = false)
    private UUID poId;
    @Column(name = "po_no", nullable = false, updatable = false, length = 60)
    private String poNo;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "invoice_no", nullable = false, length = 60)
    private String invoiceNo;
    @Column(name = "invoice_date", nullable = false)
    private LocalDate invoiceDate;
    @Column(name = "received_date", nullable = false)
    private LocalDate receivedDate;
    @Column(name = "stated_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal statedTotal;
    @Column(name = "total_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount = BigDecimal.ZERO;
    @Column(name = "receipt_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal receiptAmount = BigDecimal.ZERO;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.DRAFT;
    @Enumerated(EnumType.STRING)
    @Column(name = "match_status", length = 10)
    private Match matchStatus;
    @Column(name = "matched_at")
    private Instant matchedAt;
    @Column(name = "tolerance_version_id")
    private UUID toleranceVersionId;
    @Column(name = "clearing_account", length = 50)
    private String clearingAccount;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "dv_id")
    private Long dvId;
    @Column(name = "workflow_instance_id")
    private UUID workflowInstanceId;
    @Column(name = "remarks", length = 1000)
    private String remarks;
    @Column(name = "budget_acknowledgement", length = 1000)
    private String budgetAcknowledgement;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "submitted_at")
    private Instant submittedAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "invoice_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<InvoiceLine> lines = new ArrayList<>();

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "invoice_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<MatchException> exceptions = new ArrayList<>();

    protected SupplierInvoice() {
    }

    SupplierInvoice(long supplierId, UUID poId, String poNo, String fundCode, long orgUnitId, long preparedBy, Instant now) {
        this.supplierId = supplierId;
        this.poId = poId;
        this.poNo = poNo;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    /** Replaces the header and lines of a draft (call {@link #clearLines} and flush first when editing). */
    void edit(String invoiceNo, LocalDate invoiceDate, LocalDate receivedDate, BigDecimal statedTotal, String remarks, List<InvoiceLine> lines) {
        require(Status.DRAFT);
        this.invoiceNo = invoiceNo;
        this.invoiceDate = invoiceDate;
        this.receivedDate = receivedDate;
        this.statedTotal = statedTotal;
        this.remarks = remarks;
        this.lines.addAll(lines);
        this.matchStatus = null;
        this.matchedAt = null;
    }

    void clearLines() {
        require(Status.DRAFT);
        lines.clear();
        exceptions.clear();
    }

    /** Records the result of matching (the lines already carry their allocations). */
    void matched(List<MatchException> found, UUID toleranceVersion, Instant now) {
        exceptions.clear();
        exceptions.addAll(found);
        matchStatus = found.isEmpty() ? Match.MATCHED : Match.EXCEPTION;
        toleranceVersionId = toleranceVersion;
        matchedAt = now;
        totalAmount = lines.stream().map(InvoiceLine::getPayable).reduce(BigDecimal.ZERO, BigDecimal::add);
        receiptAmount = lines.stream().map(InvoiceLine::getReceiptAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void submitted(UUID instance, Instant now, String budgetAcknowledgement) {
        require(Status.DRAFT);
        if (matchStatus != Match.MATCHED) {
            throw new Errors.RuleViolation("NOT_MATCHED", "Invoice " + invoiceNo + " does not match its PO and deliveries; see its exceptions");
        }
        workflowInstanceId = instance;
        submittedAt = now;
        this.budgetAcknowledgement = budgetAcknowledgement;
        status = Status.PENDING_APPROVAL;
    }

    void approved(Long by, Instant now, String clearingAccount, UUID journal) {
        require(Status.PENDING_APPROVAL);
        decidedBy = by;
        decidedAt = now;
        this.clearingAccount = clearingAccount;
        journalId = journal;
        status = Status.APPROVED;
    }

    void returned(String reason) {
        require(Status.PENDING_APPROVAL);
        status = Status.DRAFT;
        decisionReason = "Returned: " + reason;
        workflowInstanceId = null;
    }

    void rejected(Long by, Instant now, String reason) {
        require(Status.PENDING_APPROVAL);
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
        status = Status.REJECTED;
    }

    void cancelDraft(String reason) {
        require(Status.DRAFT);
        decisionReason = reason;
        status = Status.CANCELLED;
    }

    void vouchered(long dvId) {
        require(Status.APPROVED);
        this.dvId = dvId;
        status = Status.VOUCHERED;
    }

    /** The voucher will not pay it (rejected, cancelled): the invoice can be vouchered again. */
    void voucherWithdrawn() {
        require(Status.VOUCHERED);
        dvId = null;
        status = Status.APPROVED;
    }

    void paid() {
        require(Status.VOUCHERED);
        status = Status.PAID;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("INVOICE_STATUS", "Invoice " + invoiceNo + " is " + status + ", expected " + s);
        }
    }

    long getSupplierId() {
        return supplierId;
    }

    UUID getPoId() {
        return poId;
    }

    String getPoNo() {
        return poNo;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getInvoiceNo() {
        return invoiceNo;
    }

    LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    LocalDate getReceivedDate() {
        return receivedDate;
    }

    BigDecimal getStatedTotal() {
        return statedTotal;
    }

    BigDecimal getTotalAmount() {
        return totalAmount;
    }

    BigDecimal getReceiptAmount() {
        return receiptAmount;
    }

    Status getStatus() {
        return status;
    }

    Match getMatchStatus() {
        return matchStatus;
    }

    Instant getMatchedAt() {
        return matchedAt;
    }

    String getClearingAccount() {
        return clearingAccount;
    }

    UUID getJournalId() {
        return journalId;
    }

    Long getDvId() {
        return dvId;
    }

    String getRemarks() {
        return remarks;
    }

    String getBudgetAcknowledgement() {
        return budgetAcknowledgement;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<InvoiceLine> getLines() {
        return lines;
    }

    List<MatchException> getExceptions() {
        return exceptions;
    }
}

@Entity
@Table(name = "supplier_invoice_line", schema = "ap")
class InvoiceLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false)
    private int lineNo;
    @Column(name = "po_line_id", nullable = false)
    private long poLineId;
    @Column(name = "description", nullable = false, length = 1000)
    private String description;
    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;
    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount = BigDecimal.ZERO;
    @Column(name = "po_unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal poUnitPrice;
    @Column(name = "receipt_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal receiptAmount = BigDecimal.ZERO;
    @Column(name = "variance", nullable = false, precision = 19, scale = 4)
    private BigDecimal variance = BigDecimal.ZERO;
    @Column(name = "discount", nullable = false, precision = 19, scale = 4)
    private BigDecimal discount = BigDecimal.ZERO;
    @Column(name = "budget_line_id")
    private UUID budgetLineId;
    @Column(name = "budget_account", length = 50)
    private String budgetAccount;
    @Column(name = "charged_org_unit")
    private UUID chargedOrgUnit;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "invoice_line_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<InvoiceReceipt> receipts = new ArrayList<>();

    protected InvoiceLine() {
    }

    InvoiceLine(int lineNo, long poLineId, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount, BigDecimal poUnitPrice,
            UUID budgetLineId, String budgetAccount, UUID chargedOrgUnit) {
        this.lineNo = lineNo;
        this.discount = discount;
        this.poLineId = poLineId;
        this.description = description;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.poUnitPrice = poUnitPrice;
        this.budgetLineId = budgetLineId;
        this.budgetAccount = budgetAccount;
        this.chargedOrgUnit = chargedOrgUnit;
    }

    void matched(MatchRules.LineResult r) {
        receipts.clear();
        r.allocations().forEach(a -> receipts.add(new InvoiceReceipt(a.iarLineId(), a.iarNo(), a.drNo(), a.orgUnitId(), a.quantity(), a.amount())));
        amount = r.amount();
        receiptAmount = r.receiptAmount();
        variance = r.variance();
    }

    Long getId() {
        return id;
    }

    int getLineNo() {
        return lineNo;
    }

    long getPoLineId() {
        return poLineId;
    }

    String getDescription() {
        return description;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    BigDecimal getUnitPrice() {
        return unitPrice;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getPoUnitPrice() {
        return poUnitPrice;
    }

    BigDecimal getReceiptAmount() {
        return receiptAmount;
    }

    BigDecimal getVariance() {
        return variance;
    }

    /** Purchase discount stated on the invoice for this line (TOR 22.4.8). */
    BigDecimal getDiscount() {
        return discount;
    }

    /** What the line pays: its amount less the discount. */
    BigDecimal getPayable() {
        return amount.subtract(discount);
    }

    UUID getBudgetLineId() {
        return budgetLineId;
    }

    String getBudgetAccount() {
        return budgetAccount;
    }

    UUID getChargedOrgUnit() {
        return chargedOrgUnit;
    }

    List<InvoiceReceipt> getReceipts() {
        return receipts;
    }
}

@Entity
@Table(name = "invoice_receipt", schema = "ap")
class InvoiceReceipt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "iar_line_id", nullable = false)
    private long iarLineId;
    @Column(name = "iar_no", nullable = false, length = 60)
    private String iarNo;
    @Column(name = "dr_no", nullable = false, length = 60)
    private String drNo;
    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;
    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    protected InvoiceReceipt() {
    }

    InvoiceReceipt(long iarLineId, String iarNo, String drNo, UUID orgUnitId, BigDecimal quantity, BigDecimal amount) {
        this.iarLineId = iarLineId;
        this.iarNo = iarNo;
        this.drNo = drNo;
        this.orgUnitId = orgUnitId;
        this.quantity = quantity;
        this.amount = amount;
    }

    long getIarLineId() {
        return iarLineId;
    }

    String getIarNo() {
        return iarNo;
    }

    String getDrNo() {
        return drNo;
    }

    UUID getOrgUnitId() {
        return orgUnitId;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

@Entity
@Table(name = "match_exception", schema = "ap")
class MatchException {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no")
    private Integer lineNo;
    @Column(name = "code", nullable = false, length = 40)
    private String code;
    @Column(name = "message", nullable = false, length = 1000)
    private String message;

    protected MatchException() {
    }

    MatchException(Integer lineNo, String code, String message) {
        this.lineNo = lineNo;
        this.code = code;
        this.message = message;
    }

    Integer getLineNo() {
        return lineNo;
    }

    String getCode() {
        return code;
    }

    String getMessage() {
        return message;
    }
}

interface SupplierInvoiceRepository extends JpaRepository<SupplierInvoice, Long> {
    Optional<SupplierInvoice> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from SupplierInvoice i where i.publicId = :id")
    Optional<SupplierInvoice> lockByPublicId(@Param("id") UUID id);

    Optional<SupplierInvoice> findByDvId(long dvId);

    @Query("""
            select count(i) > 0 from SupplierInvoice i where i.supplierId = :supplier and i.invoiceNo = :no and i.id <> :self
              and i.status not in (ph.gov.pcso.fas.accountspayable.internal.SupplierInvoice.Status.REJECTED,
                                   ph.gov.pcso.fas.accountspayable.internal.SupplierInvoice.Status.CANCELLED)
            """)
    boolean duplicate(@Param("supplier") long supplierId, @Param("no") String invoiceNo, @Param("self") long self);

    @Query("select i from SupplierInvoice i where (:status is null or i.status = :status) order by i.createdAt desc")
    List<SupplierInvoice> search(@Param("status") SupplierInvoice.Status status);

    List<SupplierInvoice> findByMatchStatusAndStatusOrderByReceivedDateAsc(SupplierInvoice.Match match, SupplierInvoice.Status status);
}
