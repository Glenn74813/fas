package ph.gov.pcso.fas.inventory.internal;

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

/** Transfers, adjustments, purchase returns and physical counts (inv schema, V4_3). */
final class MovementEntities {
    private MovementEntities() {
    }
}

/** A transfer between warehouses, a stock adjustment or a purchase return; {@link Type} decides which fields apply. */
@Entity
@Table(name = "stock_document", schema = "inv")
class StockDocument extends BaseEntity {

    enum Type { TRANSFER, ADJUSTMENT, RETURN }

    enum Status { DRAFT, PENDING, APPROVED, REJECTED, CANCELLED }

    @Enumerated(EnumType.STRING)
    @Column(name = "doc_type", nullable = false, updatable = false, length = 12)
    private Type type;
    @Column(name = "doc_no", length = 60)
    private String docNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private long warehouseId;
    @Column(name = "to_warehouse_id", updatable = false)
    private Long toWarehouseId;
    @Column(name = "doc_date", nullable = false)
    private LocalDate docDate;
    @Column(name = "reason", nullable = false, length = 1000)
    private String reason;
    @Column(name = "iar_id", updatable = false)
    private UUID iarId;
    @Column(name = "iar_no", updatable = false, length = 60)
    private String iarNo;
    @Column(name = "po_id", updatable = false)
    private UUID poId;
    @Column(name = "po_no", updatable = false, length = 60)
    private String poNo;
    @Column(name = "supplier_id", updatable = false)
    private Long supplierId;
    @Column(name = "count_id", updatable = false)
    private Long countId;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private Status status = Status.DRAFT;
    @Column(name = "journal_id")
    private UUID journalId;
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
    @JoinColumn(name = "document_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<StockDocLine> lines = new ArrayList<>();

    protected StockDocument() {
    }

    private StockDocument(Type type, String fundCode, long warehouseId, Long toWarehouseId, LocalDate docDate, String reason, List<StockDocLine> lines,
            long preparedBy, Instant now) {
        this.type = type;
        this.fundCode = fundCode;
        this.warehouseId = warehouseId;
        this.toWarehouseId = toWarehouseId;
        this.docDate = docDate;
        this.reason = reason;
        this.lines.addAll(lines);
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    static StockDocument transfer(String fund, long from, long to, LocalDate date, String reason, List<StockDocLine> lines, long by, Instant now) {
        return new StockDocument(Type.TRANSFER, fund, from, to, date, reason, lines, by, now);
    }

    static StockDocument adjustment(String fund, long warehouse, LocalDate date, String reason, List<StockDocLine> lines, long by, Instant now) {
        return new StockDocument(Type.ADJUSTMENT, fund, warehouse, null, date, reason, lines, by, now);
    }

    /** The adjustment a physical count produced, approved with the count. */
    static StockDocument fromCount(PhysicalCount c, String reason, List<StockDocLine> lines, long by, Instant now) {
        var d = new StockDocument(Type.ADJUSTMENT, c.getFundCode(), c.getWarehouseId(), null, c.getCountDate(), reason, lines, by, now);
        d.countId = c.getId();
        return d;
    }

    static StockDocument purchaseReturn(String fund, long warehouse, LocalDate date, String reason, UUID iarId, String iarNo, UUID poId, String poNo,
            long supplierId, List<StockDocLine> lines, long by, Instant now) {
        var d = new StockDocument(Type.RETURN, fund, warehouse, null, date, reason, lines, by, now);
        d.iarId = iarId;
        d.iarNo = iarNo;
        d.poId = poId;
        d.poNo = poNo;
        d.supplierId = supplierId;
        return d;
    }

    void submitted(String no, UUID allocation, Instant now) {
        require(Status.DRAFT);
        if (docNo == null) {
            docNo = no;
            numberAllocationId = allocation;
        }
        submittedAt = now;
        status = Status.PENDING;
    }

    /** Numbered and approved at once (an adjustment from an approved count). */
    void approvedWith(String no, UUID allocation, Long by, Instant now) {
        docNo = no;
        numberAllocationId = allocation;
        decidedBy = by;
        decidedAt = now;
        status = Status.APPROVED;
    }

    void decided(Status outcome, Long by, Instant now, String reason) {
        require(Status.PENDING);
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
    }

    void applied(UUID journal) {
        journalId = journal;
    }

    void returned(String reason) {
        require(Status.PENDING);
        status = Status.DRAFT;
        decisionReason = "Returned: " + reason;
    }

    void cancelled(String reason) {
        require(Status.DRAFT);
        status = Status.CANCELLED;
        decisionReason = reason;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("STOCK_DOC_STATUS", type.name().toLowerCase() + " " + (docNo == null ? "(draft)" : docNo) + " is " + status
                    + ", expected " + s);
        }
    }

    Type getType() {
        return type;
    }

    String getDocNo() {
        return docNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getWarehouseId() {
        return warehouseId;
    }

    Long getToWarehouseId() {
        return toWarehouseId;
    }

    LocalDate getDocDate() {
        return docDate;
    }

    String getReason() {
        return reason;
    }

    UUID getIarId() {
        return iarId;
    }

    String getIarNo() {
        return iarNo;
    }

    UUID getPoId() {
        return poId;
    }

    String getPoNo() {
        return poNo;
    }

    Long getSupplierId() {
        return supplierId;
    }

    Long getCountId() {
        return countId;
    }

    Status getStatus() {
        return status;
    }

    UUID getJournalId() {
        return journalId;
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

    List<StockDocLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "stock_document_line", schema = "inv")
class StockDocLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "item_id", updatable = false)
    private Long itemId;
    @Column(name = "iar_line_id", updatable = false)
    private Long iarLineId;
    @Column(name = "description", nullable = false, updatable = false, length = 1000)
    private String description;
    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "unit_cost", precision = 19, scale = 4)
    private BigDecimal unitCost;
    @Column(name = "amount", precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "cost_out", precision = 19, scale = 4)
    private BigDecimal costOut;

    protected StockDocLine() {
    }

    StockDocLine(int lineNo, Long itemId, Long iarLineId, String description, BigDecimal quantity, BigDecimal unitCost) {
        this.lineNo = lineNo;
        this.itemId = itemId;
        this.iarLineId = iarLineId;
        this.description = description;
        this.quantity = quantity;
        this.unitCost = unitCost;
    }

    void valued(BigDecimal unitCost, BigDecimal amount, BigDecimal costOut) {
        this.unitCost = unitCost;
        this.amount = amount;
        this.costOut = costOut;
    }

    int getLineNo() {
        return lineNo;
    }

    Long getItemId() {
        return itemId;
    }

    Long getIarLineId() {
        return iarLineId;
    }

    String getDescription() {
        return description;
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

    BigDecimal getCostOut() {
        return costOut;
    }
}

/** A physical count of one warehouse and fund (TOR 23.20). */
@Entity
@Table(name = "physical_count", schema = "inv")
class PhysicalCount extends BaseEntity {

    enum Status { OPEN, PENDING, APPROVED, REJECTED, CANCELLED }

    @Column(name = "count_no", length = 60)
    private String countNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private long warehouseId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "count_date", nullable = false)
    private LocalDate countDate;
    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;
    @Column(name = "remarks", length = 1000)
    private String remarks;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private Status status = Status.OPEN;
    @Column(name = "adjustment_id")
    private Long adjustmentId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "submitted_at")
    private Instant submittedAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "count_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<CountLine> lines = new ArrayList<>();

    protected PhysicalCount() {
    }

    PhysicalCount(long warehouseId, String fundCode, LocalDate countDate, String remarks, List<CountLine> lines, long preparedBy, Instant now) {
        this.warehouseId = warehouseId;
        this.fundCode = fundCode;
        this.countDate = countDate;
        this.remarks = remarks;
        this.lines.addAll(lines);
        this.preparedBy = preparedBy;
        this.openedAt = now;
    }

    void requireOpen() {
        if (status != Status.OPEN) {
            throw new Errors.Conflict("COUNT_NOT_OPEN", "Only an open count can be changed (this one is " + status + ")");
        }
    }

    void add(CountLine line) {
        requireOpen();
        lines.add(line);
    }

    void submitted(String no, UUID allocation, Instant now) {
        requireOpen();
        if (countNo == null) {
            countNo = no;
            numberAllocationId = allocation;
        }
        submittedAt = now;
        status = Status.PENDING;
    }

    void decided(Status outcome, Long by, Instant now, String reason, Long adjustment) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("COUNT_STATUS", "Count " + countNo + " is " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
        adjustmentId = adjustment;
    }

    void returned(String reason) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("COUNT_STATUS", "Count " + countNo + " is " + status);
        }
        status = Status.OPEN;
        decisionReason = "Returned: " + reason;
    }

    void cancelled(String reason) {
        requireOpen();
        status = Status.CANCELLED;
        decisionReason = reason;
    }

    String getCountNo() {
        return countNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getWarehouseId() {
        return warehouseId;
    }

    String getFundCode() {
        return fundCode;
    }

    LocalDate getCountDate() {
        return countDate;
    }

    Instant getOpenedAt() {
        return openedAt;
    }

    String getRemarks() {
        return remarks;
    }

    Status getStatus() {
        return status;
    }

    Long getAdjustmentId() {
        return adjustmentId;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<CountLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "physical_count_line", schema = "inv")
class CountLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false, updatable = false)
    private long itemId;
    @Column(name = "system_qty", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal systemQty;
    @Column(name = "system_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal systemCost;
    @Column(name = "counted_qty", precision = 19, scale = 4)
    private BigDecimal countedQty;
    @Column(name = "unit_cost", precision = 19, scale = 4)
    private BigDecimal unitCost;
    @Column(name = "remarks", length = 500)
    private String remarks;

    protected CountLine() {
    }

    CountLine(long itemId, BigDecimal systemQty, BigDecimal systemCost) {
        this.itemId = itemId;
        this.systemQty = systemQty;
        this.systemCost = systemCost;
    }

    void counted(BigDecimal qty, BigDecimal unitCost, String remarks) {
        this.countedQty = qty;
        this.unitCost = unitCost;
        this.remarks = remarks;
    }

    long getItemId() {
        return itemId;
    }

    BigDecimal getSystemQty() {
        return systemQty;
    }

    BigDecimal getSystemCost() {
        return systemCost;
    }

    BigDecimal getCountedQty() {
        return countedQty;
    }

    BigDecimal getUnitCost() {
        return unitCost;
    }

    String getRemarks() {
        return remarks;
    }
}

interface StockDocumentRepository extends JpaRepository<StockDocument, Long> {
    Optional<StockDocument> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from StockDocument d where d.publicId = :id")
    Optional<StockDocument> lockByPublicId(@Param("id") UUID id);

    @Query("select d from StockDocument d where d.type = :type and (:status is null or d.status = :status) order by d.createdAt desc")
    List<StockDocument> search(@Param("type") StockDocument.Type type, @Param("status") StockDocument.Status status);

    List<StockDocument> findByTypeAndStatus(StockDocument.Type type, StockDocument.Status status);

    /** Approved purchase returns per IAR line: [iarLineId, quantity, value]; all POs when {@code po} is null. */
    @Query("""
            select l.iarLineId, sum(l.quantity), sum(l.amount) from StockDocument d join d.lines l
            where d.type = ph.gov.pcso.fas.inventory.internal.StockDocument.Type.RETURN
              and d.status = ph.gov.pcso.fas.inventory.internal.StockDocument.Status.APPROVED and (:po is null or d.poId = :po)
            group by l.iarLineId""")
    List<Object[]> returned(@Param("po") UUID po);
}

interface PhysicalCountRepository extends JpaRepository<PhysicalCount, Long> {
    Optional<PhysicalCount> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from PhysicalCount c where c.publicId = :id")
    Optional<PhysicalCount> lockByPublicId(@Param("id") UUID id);

    @Query("select c from PhysicalCount c where (:status is null or c.status = :status) order by c.openedAt desc")
    List<PhysicalCount> search(@Param("status") PhysicalCount.Status status);

    boolean existsByWarehouseIdAndFundCodeAndStatusIn(long warehouseId, String fundCode, List<PhysicalCount.Status> statuses);
}
