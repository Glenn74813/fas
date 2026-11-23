package ph.gov.pcso.fas.procurement.internal;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import java.math.RoundingMode;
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

/** A purchase request (TOR 24.1). */
@Entity
@Table(name = "purchase_request", schema = "procurement")
class PurchaseRequest extends BaseEntity {

    enum Status { DRAFT, PENDING, APPROVED, REJECTED, CANCELLED, COMPLETED }

    @Column(name = "pr_no", length = 60)
    private String prNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "fund_code", nullable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "category", length = 30)
    private String category;
    @Column(name = "purpose", nullable = false, length = 1000)
    private String purpose;
    @Column(name = "required_by")
    private LocalDate requiredBy;
    @Column(name = "pr_date", nullable = false)
    private LocalDate prDate;
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.DRAFT;
    @Column(name = "budget_acknowledgement", length = 1000)
    private String budgetAcknowledgement;
    @Column(name = "workflow_instance_id")
    private UUID workflowInstanceId;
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
    @JoinColumn(name = "pr_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<PrLine> lines = new ArrayList<>();

    protected PurchaseRequest() {
    }

    PurchaseRequest(long preparedBy, LocalDate prDate, Instant now) {
        this.preparedBy = preparedBy;
        this.prDate = prDate;
        this.createdAt = now;
    }

    void requireDraft() {
        if (status != Status.DRAFT) {
            throw new Errors.Conflict("PR_NOT_DRAFT", "Only a draft purchase request can be changed (this one is " + status + ")");
        }
    }

    void edit(String fundCode, long orgUnitId, String category, String purpose, LocalDate requiredBy, List<PrLine> newLines) {
        requireDraft();
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.category = category;
        this.purpose = purpose;
        this.requiredBy = requiredBy;
        this.lines.clear();
        this.lines.addAll(newLines);
    }

    void submitted(String no, UUID allocation, String ack, UUID instance, Instant now) {
        requireDraft();
        prNo = no;
        numberAllocationId = allocation;
        budgetAcknowledgement = ack;
        workflowInstanceId = instance;
        submittedAt = now;
        status = Status.PENDING;
    }

    void decided(Status s, Long by, Instant now, String reason) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("PR_NOT_PENDING", "This purchase request is " + status);
        }
        status = s;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
    }

    void returned(String reason) {
        status = Status.DRAFT;
        decisionReason = reason;
    }

    void cancelled(String reason) {
        if (status != Status.DRAFT && status != Status.APPROVED) {
            throw new Errors.Conflict("PR_NOT_CANCELLABLE", "A " + status + " purchase request cannot be cancelled");
        }
        status = Status.CANCELLED;
        decisionReason = reason;
    }

    /**
     * Completed once every line is fully ordered or cancelled and no purchase order for it is still awaiting approval
     * (a pending PO's quantity is reserved, and returns to the PR if that PO is rejected or returned).
     */
    void refreshCompletion(boolean poPending) {
        if (status == Status.APPROVED && !poPending && lines.stream().allMatch(l -> l.remaining().signum() == 0)) {
            status = lines.stream().allMatch(l -> l.getOrderedQty().signum() == 0) ? Status.CANCELLED : Status.COMPLETED;
        }
    }

    BigDecimal total() {
        return lines.stream().map(PrLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    String getPrNo() {
        return prNo;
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

    String getCategory() {
        return category;
    }

    String getPurpose() {
        return purpose;
    }

    LocalDate getRequiredBy() {
        return requiredBy;
    }

    LocalDate getPrDate() {
        return prDate;
    }

    Status getStatus() {
        return status;
    }

    String getBudgetAcknowledgement() {
        return budgetAcknowledgement;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    Instant getSubmittedAt() {
        return submittedAt;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<PrLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "pr_line", schema = "procurement")
class PrLine extends BaseEntity {
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;
    @Column(name = "item_code", updatable = false, length = 50)
    private String itemCode;
    @Column(name = "description", nullable = false, updatable = false, length = 1000)
    private String description;
    @Column(name = "unit", nullable = false, updatable = false, length = 30)
    private String unit;
    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "unit_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal unitCost;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "ordered_qty", nullable = false, precision = 19, scale = 4)
    private BigDecimal orderedQty = BigDecimal.ZERO;
    @Column(name = "cancelled_qty", nullable = false, precision = 19, scale = 4)
    private BigDecimal cancelledQty = BigDecimal.ZERO;
    @Column(name = "pre_committed", nullable = false, precision = 19, scale = 4)
    private BigDecimal preCommitted = BigDecimal.ZERO;
    @Column(name = "budget_line_id")
    private UUID budgetLineId;
    @Column(name = "awarded_supplier_id")
    private Long awardedSupplierId;
    @Column(name = "awarded_price", precision = 19, scale = 4)
    private BigDecimal awardedPrice;
    @Column(name = "award_reason", length = 1000)
    private String awardReason;
    @Column(name = "awarded_by")
    private Long awardedBy;
    @Column(name = "awarded_at")
    private Instant awardedAt;

    protected PrLine() {
    }

    PrLine(int lineNo, long orgUnitId, String accountCode, String itemCode, String description, String unit, BigDecimal quantity,
            BigDecimal unitCost) {
        this.lineNo = lineNo;
        this.orgUnitId = orgUnitId;
        this.accountCode = accountCode;
        this.itemCode = itemCode;
        this.description = description;
        this.unit = unit;
        this.quantity = quantity;
        this.unitCost = unitCost;
        this.amount = quantity.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
    }

    /** Still to be ordered. */
    BigDecimal remaining() {
        return quantity.subtract(orderedQty).subtract(cancelledQty);
    }

    void preCommitted(UUID budgetLine, BigDecimal amount) {
        budgetLineId = budgetLine;
        preCommitted = preCommitted.add(amount);
    }

    /**
     * The pre-commitment to release when {@code qty} leaves the line (ordered or cancelled): its share at the estimated
     * cost, or everything left once nothing remains to be ordered, so rounding never strands a centavo.
     */
    BigDecimal preCommitmentFor(BigDecimal qty, boolean lineCloses) {
        var share = lineCloses ? preCommitted : qty.multiply(unitCost).setScale(2, RoundingMode.HALF_UP).min(preCommitted);
        return share;
    }

    void released(BigDecimal amount) {
        preCommitted = preCommitted.subtract(amount);
    }

    void ordered(BigDecimal qty) {
        if (qty.compareTo(remaining()) > 0) {
            throw new Errors.RuleViolation("QUANTITY_EXCEEDS_PR", "Line " + lineNo + ": only " + remaining().stripTrailingZeros().toPlainString()
                    + " " + unit + " remain to be ordered");
        }
        orderedQty = orderedQty.add(qty);
    }

    void unordered(BigDecimal qty) {
        orderedQty = orderedQty.subtract(qty);
    }

    void cancelled(BigDecimal qty) {
        cancelledQty = cancelledQty.add(qty);
    }

    void awarded(long supplierId, BigDecimal price, String reason, long by, Instant now) {
        if (orderedQty.signum() > 0) {
            throw new Errors.Conflict("LINE_ORDERED", "Line " + lineNo + " is already on a purchase order; its award cannot change");
        }
        awardedSupplierId = supplierId;
        awardedPrice = price;
        awardReason = reason;
        awardedBy = by;
        awardedAt = now;
    }

    int getLineNo() {
        return lineNo;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getAccountCode() {
        return accountCode;
    }

    String getItemCode() {
        return itemCode;
    }

    String getDescription() {
        return description;
    }

    String getUnit() {
        return unit;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    BigDecimal getUnitCost() {
        return unitCost;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getOrderedQty() {
        return orderedQty;
    }

    BigDecimal getCancelledQty() {
        return cancelledQty;
    }

    BigDecimal getPreCommitted() {
        return preCommitted;
    }

    UUID getBudgetLineId() {
        return budgetLineId;
    }

    Long getAwardedSupplierId() {
        return awardedSupplierId;
    }

    BigDecimal getAwardedPrice() {
        return awardedPrice;
    }

    String getAwardReason() {
        return awardReason;
    }
}

interface PurchaseRequestRepository extends JpaRepository<PurchaseRequest, Long> {
    Optional<PurchaseRequest> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PurchaseRequest p where p.publicId = :id")
    Optional<PurchaseRequest> lockByPublicId(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PurchaseRequest p where p.id = :id")
    Optional<PurchaseRequest> lockById(@Param("id") long id);

    @Query("""
            select p from PurchaseRequest p where (:status is null or p.status = :status) and p.prDate between :from and :to
            order by p.prDate desc, p.id desc""")
    List<PurchaseRequest> search(@Param("status") PurchaseRequest.Status status, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("select p from PurchaseRequest p join p.lines l where l.id = :lineId")
    Optional<PurchaseRequest> findByLineId(@Param("lineId") long lineId);

    @Query("select distinct p from PurchaseRequest p join p.lines l where l.publicId in :ids")
    List<PurchaseRequest> findByLinePublicIds(@Param("ids") Collection<UUID> ids);
}

/** A supplier's price for a PR line (TOR 24.2.8). */
@Entity
@Table(name = "quotation", schema = "procurement")
class Quotation extends BaseEntity {
    @Column(name = "pr_line_id", nullable = false, updatable = false)
    private long prLineId;
    @Column(name = "supplier_id", nullable = false, updatable = false)
    private long supplierId;
    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;
    @Column(name = "delivery_days")
    private Integer deliveryDays;
    @Column(name = "remarks", length = 500)
    private String remarks;
    @Column(name = "recorded_by", nullable = false)
    private long recordedBy;
    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected Quotation() {
    }

    Quotation(long prLineId, long supplierId) {
        this.prLineId = prLineId;
        this.supplierId = supplierId;
    }

    void quote(BigDecimal price, Integer days, String remarks, long by, Instant now) {
        this.unitPrice = price;
        this.deliveryDays = days;
        this.remarks = remarks;
        this.recordedBy = by;
        this.recordedAt = now;
    }

    long getPrLineId() {
        return prLineId;
    }

    long getSupplierId() {
        return supplierId;
    }

    BigDecimal getUnitPrice() {
        return unitPrice;
    }

    Integer getDeliveryDays() {
        return deliveryDays;
    }

    String getRemarks() {
        return remarks;
    }
}

interface QuotationRepository extends JpaRepository<Quotation, Long> {
    Optional<Quotation> findByPrLineIdAndSupplierId(long prLineId, long supplierId);

    List<Quotation> findByPrLineIdIn(Collection<Long> lineIds);

    @Query("select q from Quotation q where q.prLineId in (select l.id from PrLine l where l.itemCode = :item or l.description = :item)")
    List<Quotation> forItem(@Param("item") String item);
}

/** A purchase order (TOR 24.2). */
@Entity
@Table(name = "purchase_order", schema = "procurement")
class PurchaseOrder extends BaseEntity {

    enum Status { DRAFT, PENDING, APPROVED, PARTIALLY_SERVED, SERVED, REJECTED, CANCEL_PENDING, CANCELLED }

    @Column(name = "po_no", length = 60)
    private String poNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "supplier_id", nullable = false)
    private long supplierId;
    @Column(name = "fund_code", nullable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "po_date", nullable = false)
    private LocalDate poDate;
    @Column(name = "expected_delivery", nullable = false)
    private LocalDate expectedDelivery;
    @Column(name = "delivery_place", length = 500)
    private String deliveryPlace;
    @Column(name = "payment_terms", length = 200)
    private String paymentTerms;
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "status", nullable = false, length = 18)
    private Status status = Status.DRAFT;
    @Column(name = "total_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount = BigDecimal.ZERO;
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
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "po_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<PoLine> lines = new ArrayList<>();

    protected PurchaseOrder() {
    }

    PurchaseOrder(long supplierId, String fundCode, long orgUnitId, LocalDate poDate, LocalDate expectedDelivery, String deliveryPlace,
            String paymentTerms, List<PoLine> lines, long preparedBy, Instant now) {
        this.supplierId = supplierId;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.poDate = poDate;
        this.expectedDelivery = expectedDelivery;
        this.deliveryPlace = deliveryPlace;
        this.paymentTerms = paymentTerms;
        this.lines.addAll(lines);
        this.totalAmount = lines.stream().map(PoLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void requireDraft() {
        if (status != Status.DRAFT) {
            throw new Errors.Conflict("PO_NOT_DRAFT", "Only a draft purchase order can be changed (this one is " + status + ")");
        }
    }

    void editTerms(LocalDate expectedDelivery, String deliveryPlace, String paymentTerms) {
        requireDraft();
        this.expectedDelivery = expectedDelivery;
        this.deliveryPlace = deliveryPlace;
        this.paymentTerms = paymentTerms;
    }

    void submitted(String no, UUID allocation, String ack, Instant now) {
        requireDraft();
        poNo = no;
        numberAllocationId = allocation;
        budgetAcknowledgement = ack;
        submittedAt = now;
        status = Status.PENDING;
    }

    void decided(Status s, Long by, Instant now, String reason) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("PO_NOT_PENDING", "This purchase order is " + status);
        }
        status = s;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
    }

    void returned(String reason) {
        status = Status.DRAFT;
        decisionReason = reason;
    }

    void discarded(String reason) {
        requireDraft();
        status = Status.CANCELLED;
        cancelReason = reason;
    }

    void cancelRequested(String reason) {
        if (status != Status.APPROVED || lines.stream().anyMatch(l -> l.getDeliveredQty().signum() > 0)) {
            throw new Errors.Conflict("PO_NOT_CANCELLABLE", "Only an approved purchase order with nothing delivered can be cancelled");
        }
        status = Status.CANCEL_PENDING;
        cancelReason = reason;
    }

    void cancelDecided(boolean approved) {
        status = approved ? Status.CANCELLED : Status.APPROVED;
    }

    /** Open, partially served or served, from deliveries recorded on the lines (TOR 24.2.6). */
    void refreshServed() {
        if (status != Status.APPROVED && status != Status.PARTIALLY_SERVED && status != Status.SERVED) {
            return;
        }
        var delivered = lines.stream().map(PoLine::getDeliveredQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        var full = lines.stream().allMatch(l -> l.getDeliveredQty().compareTo(l.getQuantity()) >= 0);
        status = full ? Status.SERVED : delivered.signum() > 0 ? Status.PARTIALLY_SERVED : Status.APPROVED;
    }

    String getPoNo() {
        return poNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getSupplierId() {
        return supplierId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    LocalDate getPoDate() {
        return poDate;
    }

    LocalDate getExpectedDelivery() {
        return expectedDelivery;
    }

    String getDeliveryPlace() {
        return deliveryPlace;
    }

    String getPaymentTerms() {
        return paymentTerms;
    }

    Status getStatus() {
        return status;
    }

    BigDecimal getTotalAmount() {
        return totalAmount;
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

    String getCancelReason() {
        return cancelReason;
    }

    List<PoLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "po_line", schema = "procurement")
class PoLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "pr_line_id", nullable = false, updatable = false)
    private long prLineId;
    @Column(name = "description", nullable = false, updatable = false, length = 1000)
    private String description;
    @Column(name = "unit", nullable = false, updatable = false, length = 30)
    private String unit;
    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "unit_price", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "delivered_qty", nullable = false, precision = 19, scale = 4)
    private BigDecimal deliveredQty = BigDecimal.ZERO;
    @Column(name = "budget_line_id")
    private UUID budgetLineId;

    protected PoLine() {
    }

    PoLine(int lineNo, long prLineId, String description, String unit, BigDecimal quantity, BigDecimal unitPrice) {
        this.lineNo = lineNo;
        this.prLineId = prLineId;
        this.description = description;
        this.unit = unit;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.amount = quantity.multiply(unitPrice).setScale(2, RoundingMode.HALF_UP);
    }

    void committed(UUID budgetLine) {
        budgetLineId = budgetLine;
    }

    void delivered(BigDecimal qty) {
        if (qty.signum() <= 0 || deliveredQty.add(qty).compareTo(quantity) > 0) {
            throw new Errors.RuleViolation("DELIVERY_EXCEEDS_PO", "PO line " + lineNo + ": only " + quantity.subtract(deliveredQty).stripTrailingZeros()
                    .toPlainString() + " " + unit + " remain to be delivered");
        }
        deliveredQty = deliveredQty.add(qty);
    }

    /** Goods returned to the supplier: they count as undelivered again, so a replacement can be received. */
    void returned(BigDecimal qty) {
        if (qty.signum() <= 0 || qty.compareTo(deliveredQty) > 0) {
            throw new Errors.RuleViolation("RETURN_EXCEEDS_DELIVERED", "PO line " + lineNo + ": only " + deliveredQty.stripTrailingZeros().toPlainString()
                    + " " + unit + " were delivered");
        }
        deliveredQty = deliveredQty.subtract(qty);
    }

    Long getId() {
        return id;
    }

    int getLineNo() {
        return lineNo;
    }

    long getPrLineId() {
        return prLineId;
    }

    String getDescription() {
        return description;
    }

    String getUnit() {
        return unit;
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

    BigDecimal getDeliveredQty() {
        return deliveredQty;
    }

    UUID getBudgetLineId() {
        return budgetLineId;
    }
}

interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, Long> {
    Optional<PurchaseOrder> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PurchaseOrder p where p.publicId = :id")
    Optional<PurchaseOrder> lockByPublicId(@Param("id") UUID id);

    @Query("select p from PurchaseOrder p where (:status is null or p.status = :status) order by p.poDate desc, p.id desc")
    List<PurchaseOrder> search(@Param("status") PurchaseOrder.Status status);

    @Query("select distinct p from PurchaseOrder p join p.lines l where l.prLineId in :lineIds")
    List<PurchaseOrder> forPrLines(@Param("lineIds") Collection<Long> prLineIds);

    @Query("select p from PurchaseOrder p where p.status in ('APPROVED', 'PARTIALLY_SERVED') order by p.expectedDelivery, p.id")
    List<PurchaseOrder> receivable();
}

/** A file attached as the basis of a PR or PO. */
@Entity
@Table(name = "attachment", schema = "procurement")
class ProcAttachment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "owner_kind", nullable = false, updatable = false, length = 2)
    private String ownerKind;
    @Column(name = "owner_id", nullable = false, updatable = false)
    private long ownerId;
    @Column(name = "attachment_id", nullable = false, updatable = false)
    private UUID attachmentId;
    @Column(name = "file_name", nullable = false, updatable = false, length = 255)
    private String fileName;
    @Column(name = "uploaded_by", nullable = false, updatable = false)
    private long uploadedBy;
    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    protected ProcAttachment() {
    }

    ProcAttachment(String ownerKind, long ownerId, UUID attachmentId, String fileName, long uploadedBy, Instant now) {
        this.ownerKind = ownerKind;
        this.ownerId = ownerId;
        this.attachmentId = attachmentId;
        this.fileName = fileName;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = now;
    }

    UUID getAttachmentId() {
        return attachmentId;
    }

    String getFileName() {
        return fileName;
    }

    Instant getUploadedAt() {
        return uploadedAt;
    }
}

interface ProcAttachmentRepository extends JpaRepository<ProcAttachment, Long> {
    List<ProcAttachment> findByOwnerKindAndOwnerIdOrderByUploadedAtAsc(String ownerKind, long ownerId);
}
