package ph.gov.pcso.fas.inventory.internal;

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
import jakarta.persistence.Version;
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

/** An inventory category and its approved costing method (TOR 23.13, 23.14). */
@Entity
@Table(name = "item_category", schema = "inv")
class ItemCategory extends BaseEntity {
    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "costing_method", nullable = false, length = 16)
    private String costingMethod;
    @Column(name = "pending_method", length = 16)
    private String pendingMethod;
    @Column(name = "pending_reason", length = 1000)
    private String pendingReason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ItemCategory() {
    }

    ItemCategory(String code, String name, String costingMethod, Instant now) {
        this.code = code;
        this.name = name;
        this.costingMethod = costingMethod;
        this.createdAt = now;
    }

    void rename(String name) {
        this.name = name;
    }

    void changeRequested(String method, String reason) {
        if (pendingMethod != null) {
            throw new Errors.Conflict("CHANGE_PENDING", "A costing method change for " + code + " is already awaiting approval");
        }
        pendingMethod = method;
        pendingReason = reason;
    }

    void changeDecided(boolean approved) {
        if (approved) {
            costingMethod = pendingMethod;
        }
        pendingMethod = null;
        pendingReason = null;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getCostingMethod() {
        return costingMethod;
    }

    String getPendingMethod() {
        return pendingMethod;
    }

    String getPendingReason() {
        return pendingReason;
    }
}

interface ItemCategoryRepository extends JpaRepository<ItemCategory, Long> {
    Optional<ItemCategory> findByCode(String code);

    Optional<ItemCategory> findByPublicId(UUID id);

    List<ItemCategory> findAllByOrderByCodeAsc();
}

/** An item in the centralized master file (TOR 23.3, 23.8). */
@Entity
@Table(name = "item", schema = "inv")
class Item extends BaseEntity {
    @Column(name = "item_code", nullable = false, updatable = false, length = 50)
    private String itemCode;
    @Column(name = "name", nullable = false, length = 300)
    private String name;
    @Column(name = "description", length = 1000)
    private String description;
    @Column(name = "category_id", nullable = false)
    private long categoryId;
    @Column(name = "unit", nullable = false, length = 30)
    private String unit;
    @Column(name = "reorder_point", precision = 19, scale = 4)
    private BigDecimal reorderPoint;
    @Column(name = "critical_level", precision = 19, scale = 4)
    private BigDecimal criticalLevel;
    @Column(name = "active", nullable = false)
    private boolean active = true;
    @Column(name = "stocked", nullable = false)
    private boolean stocked = true;
    @Column(name = "standard_code", length = 50)
    private String standardCode;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Item() {
    }

    Item(String itemCode, Instant now) {
        this.itemCode = itemCode;
        this.createdAt = now;
    }

    void update(String name, String description, long categoryId, String unit, BigDecimal reorderPoint, BigDecimal criticalLevel, boolean active,
            Instant now) {
        this.name = name;
        this.description = description;
        this.categoryId = categoryId;
        this.unit = unit;
        this.reorderPoint = reorderPoint;
        this.criticalLevel = criticalLevel;
        this.active = active;
        this.updatedAt = now;
    }

    String getItemCode() {
        return itemCode;
    }

    String getName() {
        return name;
    }

    String getDescription() {
        return description;
    }

    long getCategoryId() {
        return categoryId;
    }

    String getUnit() {
        return unit;
    }

    BigDecimal getReorderPoint() {
        return reorderPoint;
    }

    BigDecimal getCriticalLevel() {
        return criticalLevel;
    }

    boolean isActive() {
        return active;
    }

    /** Kept in stock: its receipts enter the stock ledger. Property and non-stock items are catalogued only (TOR 22.3.2). */
    boolean isStocked() {
        return stocked;
    }

    String getStandardCode() {
        return standardCode;
    }

    void coding(boolean stocked, String standardCode) {
        this.stocked = stocked;
        this.standardCode = standardCode;
    }
}

interface ItemRepository extends JpaRepository<Item, Long> {
    Optional<Item> findByItemCode(String code);

    Optional<Item> findByPublicId(UUID id);

    List<Item> findAllByOrderByItemCodeAsc();

    boolean existsByCategoryId(long categoryId);

    Optional<Item> findByStandardCode(String standardCode);
}

/** A warehouse or storage location (TOR 23.16, 23.25). */
@Entity
@Table(name = "warehouse", schema = "inv")
class Warehouse extends BaseEntity {
    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "parent_id")
    private Long parentId;
    @Column(name = "active", nullable = false)
    private boolean active = true;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Warehouse() {
    }

    Warehouse(String code, Instant now) {
        this.code = code;
        this.createdAt = now;
    }

    void update(String name, long orgUnitId, Long parentId, boolean active) {
        this.name = name;
        this.orgUnitId = orgUnitId;
        this.parentId = parentId;
        this.active = active;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    Long getParentId() {
        return parentId;
    }

    boolean isActive() {
        return active;
    }
}

interface WarehouseRepository extends JpaRepository<Warehouse, Long> {
    Optional<Warehouse> findByCode(String code);

    Optional<Warehouse> findByPublicId(UUID id);

    List<Warehouse> findAllByOrderByCodeAsc();
}

/** An Inspection and Acceptance Report for a delivery against a PO (TOR 22.4.1, 22.4.2). */
@Entity
@Table(name = "iar", schema = "inv")
class Iar extends BaseEntity {

    enum Status { DRAFT, PENDING, ACCEPTED, REJECTED, CANCELLED }

    @Column(name = "iar_no", length = 60)
    private String iarNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "po_id", nullable = false, updatable = false)
    private UUID poId;
    @Column(name = "po_no", nullable = false, updatable = false, length = 60)
    private String poNo;
    @Column(name = "supplier_id", nullable = false, updatable = false)
    private long supplierId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "warehouse_id", nullable = false)
    private long warehouseId;
    @Column(name = "delivery_date", nullable = false)
    private LocalDate deliveryDate;
    @Column(name = "dr_no", nullable = false, length = 60)
    private String drNo;
    @Column(name = "si_no", length = 60)
    private String siNo;
    @Column(name = "inspection_remarks", length = 1000)
    private String inspectionRemarks;
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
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
    @JoinColumn(name = "iar_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<IarLine> lines = new ArrayList<>();

    protected Iar() {
    }

    Iar(UUID poId, String poNo, long supplierId, String fundCode, long warehouseId, LocalDate deliveryDate, String drNo, String siNo, String remarks,
            List<IarLine> lines, long preparedBy, Instant now) {
        this.poId = poId;
        this.poNo = poNo;
        this.supplierId = supplierId;
        this.fundCode = fundCode;
        this.warehouseId = warehouseId;
        this.deliveryDate = deliveryDate;
        this.drNo = drNo;
        this.siNo = siNo;
        this.inspectionRemarks = remarks;
        this.lines.addAll(lines);
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void requireDraft() {
        if (status != Status.DRAFT) {
            throw new Errors.Conflict("IAR_NOT_DRAFT", "Only a draft IAR can be changed (this one is " + status + ")");
        }
    }

    void submitted(String no, UUID allocation, Instant now) {
        requireDraft();
        iarNo = no;
        numberAllocationId = allocation;
        submittedAt = now;
        status = Status.PENDING;
    }

    void decided(Status s, Long by, Instant now, String reason, UUID journal) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("IAR_NOT_PENDING", "This IAR is " + status);
        }
        status = s;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
        journalId = journal;
    }

    void returned(String reason) {
        status = Status.DRAFT;
        decisionReason = reason;
    }

    void cancelled(String reason) {
        requireDraft();
        status = Status.CANCELLED;
        decisionReason = reason;
    }

    BigDecimal acceptedAmount() {
        return lines.stream().map(IarLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    String getIarNo() {
        return iarNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    UUID getPoId() {
        return poId;
    }

    String getPoNo() {
        return poNo;
    }

    long getSupplierId() {
        return supplierId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getWarehouseId() {
        return warehouseId;
    }

    LocalDate getDeliveryDate() {
        return deliveryDate;
    }

    String getDrNo() {
        return drNo;
    }

    String getSiNo() {
        return siNo;
    }

    String getInspectionRemarks() {
        return inspectionRemarks;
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

    Instant getDecidedAt() {
        return decidedAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<IarLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "iar_line", schema = "inv")
class IarLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "po_line_id", nullable = false, updatable = false)
    private long poLineId;
    @Column(name = "item_id", updatable = false)
    private Long itemId;
    @Column(name = "description", nullable = false, updatable = false, length = 1000)
    private String description;
    @Column(name = "unit", nullable = false, updatable = false, length = 30)
    private String unit;
    @Column(name = "qty_delivered", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal qtyDelivered;
    @Column(name = "qty_accepted", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal qtyAccepted;
    @Column(name = "unit_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal unitCost;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "batch_no", updatable = false, length = 60)
    private String batchNo;
    @Column(name = "expiry_date", updatable = false)
    private LocalDate expiryDate;

    protected IarLine() {
    }

    Long getId() {
        return id;
    }

    IarLine(int lineNo, long poLineId, Long itemId, String description, String unit, BigDecimal qtyDelivered, BigDecimal qtyAccepted, BigDecimal unitCost,
            String batchNo, LocalDate expiryDate) {
        this.lineNo = lineNo;
        this.poLineId = poLineId;
        this.itemId = itemId;
        this.description = description;
        this.unit = unit;
        this.qtyDelivered = qtyDelivered;
        this.qtyAccepted = qtyAccepted;
        this.unitCost = unitCost;
        this.amount = qtyAccepted.multiply(unitCost).setScale(2, java.math.RoundingMode.HALF_UP);
        this.batchNo = batchNo;
        this.expiryDate = expiryDate;
    }

    int getLineNo() {
        return lineNo;
    }

    long getPoLineId() {
        return poLineId;
    }

    Long getItemId() {
        return itemId;
    }

    String getDescription() {
        return description;
    }

    String getUnit() {
        return unit;
    }

    BigDecimal getQtyDelivered() {
        return qtyDelivered;
    }

    BigDecimal getQtyAccepted() {
        return qtyAccepted;
    }

    BigDecimal getUnitCost() {
        return unitCost;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getBatchNo() {
        return batchNo;
    }

    LocalDate getExpiryDate() {
        return expiryDate;
    }
}

interface IarRepository extends JpaRepository<Iar, Long> {
    Optional<Iar> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Iar i where i.publicId = :id")
    Optional<Iar> lockByPublicId(@Param("id") UUID id);

    List<Iar> findByPoIdAndStatusIn(UUID poId, List<Iar.Status> statuses);

    List<Iar> findByStatus(Iar.Status status);

    boolean existsByPoIdAndDrNoAndStatusIn(UUID poId, String drNo, List<Iar.Status> statuses);

    @Query("select i from Iar i where (:status is null or i.status = :status) order by i.createdAt desc")
    List<Iar> search(@Param("status") Iar.Status status);
}

/** A cost layer of an item in a warehouse and fund (TOR 23.13, 23.19). */
@Entity
@Table(name = "stock_lot", schema = "inv")
class StockLot {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false, updatable = false)
    private long itemId;
    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private long warehouseId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "received_on", nullable = false, updatable = false)
    private LocalDate receivedOn;
    @Column(name = "qty_received", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal qtyReceived;
    @Column(name = "qty_remaining", nullable = false, precision = 19, scale = 4)
    private BigDecimal qtyRemaining;
    @Column(name = "unit_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal unitCost;
    @Column(name = "cost_remaining", nullable = false, precision = 19, scale = 4)
    private BigDecimal costRemaining;
    @Column(name = "batch_no", updatable = false, length = 60)
    private String batchNo;
    @Column(name = "expiry_date", updatable = false)
    private LocalDate expiryDate;
    @Column(name = "supplier_id", updatable = false)
    private Long supplierId;
    @Column(name = "dr_no", updatable = false, length = 60)
    private String drNo;
    @Column(name = "si_no", updatable = false, length = 60)
    private String siNo;
    @Column(name = "source_ref", nullable = false, updatable = false, length = 60)
    private String sourceRef;
    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected StockLot() {
    }

    StockLot(long itemId, long warehouseId, String fundCode, LocalDate receivedOn, BigDecimal qty, BigDecimal unitCost, BigDecimal cost, String batchNo,
            LocalDate expiryDate, Long supplierId, String drNo, String siNo, String sourceRef) {
        this.itemId = itemId;
        this.warehouseId = warehouseId;
        this.fundCode = fundCode;
        this.receivedOn = receivedOn;
        this.qtyReceived = qty;
        this.qtyRemaining = qty;
        this.unitCost = unitCost;
        this.costRemaining = cost;
        this.batchNo = batchNo;
        this.expiryDate = expiryDate;
        this.supplierId = supplierId;
        this.drNo = drNo;
        this.siNo = siNo;
        this.sourceRef = sourceRef;
    }

    void take(BigDecimal qty, BigDecimal cost) {
        qtyRemaining = qtyRemaining.subtract(qty);
        costRemaining = qtyRemaining.signum() == 0 ? BigDecimal.ZERO : costRemaining.subtract(cost).max(BigDecimal.ZERO);
    }

    /** Weighted average: the value left, at the item's average. */
    void revalue(BigDecimal cost) {
        costRemaining = cost;
    }

    Costing.Layer layer() {
        return new Costing.Layer(id, qtyRemaining, costRemaining, unitCost);
    }

    Long getId() {
        return id;
    }

    BigDecimal getLotUnitCost() {
        return unitCost;
    }

    String getSourceRef() {
        return sourceRef;
    }

    LocalDate getReceivedOn() {
        return receivedOn;
    }

    BigDecimal getQtyRemaining() {
        return qtyRemaining;
    }

    String getBatchNo() {
        return batchNo;
    }

    LocalDate getExpiryDate() {
        return expiryDate;
    }

    Long getSupplierId() {
        return supplierId;
    }

    String getDrNo() {
        return drNo;
    }

    String getSiNo() {
        return siNo;
    }
}

interface StockLotRepository extends JpaRepository<StockLot, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select l from StockLot l where l.itemId = :item and l.warehouseId = :wh and l.fundCode = :fund and l.qtyRemaining > 0
            order by l.receivedOn, l.id""")
    List<StockLot> lockOpen(@Param("item") long itemId, @Param("wh") long warehouseId, @Param("fund") String fundCode);
}

/** Quantity and cost on hand of an item in a warehouse and fund. */
@Entity
@Table(name = "stock_balance", schema = "inv")
class StockBalance {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false, updatable = false)
    private long itemId;
    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private long warehouseId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity = BigDecimal.ZERO;
    @Column(name = "total_cost", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalCost = BigDecimal.ZERO;
    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected StockBalance() {
    }

    StockBalance(long itemId, long warehouseId, String fundCode) {
        this.itemId = itemId;
        this.warehouseId = warehouseId;
        this.fundCode = fundCode;
    }

    void add(BigDecimal qty, BigDecimal cost) {
        quantity = quantity.add(qty);
        totalCost = quantity.signum() == 0 ? BigDecimal.ZERO : totalCost.add(cost);
    }

    long getItemId() {
        return itemId;
    }

    long getWarehouseId() {
        return warehouseId;
    }

    String getFundCode() {
        return fundCode;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    BigDecimal getTotalCost() {
        return totalCost;
    }
}

interface StockBalanceRepository extends JpaRepository<StockBalance, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from StockBalance b where b.itemId = :item and b.warehouseId = :wh and b.fundCode = :fund")
    Optional<StockBalance> lock(@Param("item") long itemId, @Param("wh") long warehouseId, @Param("fund") String fundCode);

    List<StockBalance> findByItemId(long itemId);

    List<StockBalance> findByWarehouseIdAndFundCode(long warehouseId, String fundCode);

    Optional<StockBalance> findByItemIdAndWarehouseIdAndFundCode(long itemId, long warehouseId, String fundCode);

    @Query("select coalesce(sum(b.quantity), 0) from StockBalance b where b.itemId in (select i.id from Item i where i.categoryId = :cat)")
    BigDecimal quantityInCategory(@Param("cat") long categoryId);
}

/** One line of a stock card: a receipt or an issue, with the balance after it (TOR 23.19). */
@Entity
@Table(name = "stock_movement", schema = "inv")
class StockMovement {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false, updatable = false)
    private long itemId;
    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private long warehouseId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "movement_date", nullable = false, updatable = false)
    private LocalDate movementDate;
    @Column(name = "movement_type", nullable = false, updatable = false, length = 10)
    private String movementType;
    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "unit_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal unitCost;
    @Column(name = "total_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalCost;
    @Column(name = "balance_qty", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal balanceQty;
    @Column(name = "balance_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal balanceCost;
    @Column(name = "doc_type", nullable = false, updatable = false, length = 10)
    private String docType;
    @Column(name = "doc_no", nullable = false, updatable = false, length = 60)
    private String docNo;
    @Column(name = "org_unit_id", updatable = false)
    private Long orgUnitId;
    @Column(name = "pr_no", updatable = false, length = 60)
    private String prNo;
    @Column(name = "po_no", updatable = false, length = 60)
    private String poNo;
    @Column(name = "supplier_id", updatable = false)
    private Long supplierId;
    @Column(name = "dr_no", updatable = false, length = 60)
    private String drNo;
    @Column(name = "si_no", updatable = false, length = 60)
    private String siNo;
    @Column(name = "batch_no", updatable = false, length = 60)
    private String batchNo;
    @Column(name = "expiry_date", updatable = false)
    private LocalDate expiryDate;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected StockMovement() {
    }

    record Refs(String docType, String docNo, Long orgUnitId, String prNo, String poNo, Long supplierId, String drNo, String siNo, String batchNo,
            LocalDate expiryDate) {
    }

    StockMovement(long itemId, long warehouseId, String fundCode, LocalDate date, String type, BigDecimal qty, BigDecimal unitCost, BigDecimal totalCost,
            BigDecimal balanceQty, BigDecimal balanceCost, Refs r, Instant now) {
        this.itemId = itemId;
        this.warehouseId = warehouseId;
        this.fundCode = fundCode;
        this.movementDate = date;
        this.movementType = type;
        this.quantity = qty;
        this.unitCost = unitCost;
        this.totalCost = totalCost;
        this.balanceQty = balanceQty;
        this.balanceCost = balanceCost;
        this.docType = r.docType();
        this.docNo = r.docNo();
        this.orgUnitId = r.orgUnitId();
        this.prNo = r.prNo();
        this.poNo = r.poNo();
        this.supplierId = r.supplierId();
        this.drNo = r.drNo();
        this.siNo = r.siNo();
        this.batchNo = r.batchNo();
        this.expiryDate = r.expiryDate();
        this.createdAt = now;
    }

    long getItemId() {
        return itemId;
    }

    long getWarehouseId() {
        return warehouseId;
    }

    String getFundCode() {
        return fundCode;
    }

    LocalDate getMovementDate() {
        return movementDate;
    }

    String getMovementType() {
        return movementType;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    BigDecimal getUnitCost() {
        return unitCost;
    }

    BigDecimal getTotalCost() {
        return totalCost;
    }

    BigDecimal getBalanceQty() {
        return balanceQty;
    }

    BigDecimal getBalanceCost() {
        return balanceCost;
    }

    String getDocType() {
        return docType;
    }

    String getDocNo() {
        return docNo;
    }

    Long getOrgUnitId() {
        return orgUnitId;
    }

    String getPrNo() {
        return prNo;
    }

    String getPoNo() {
        return poNo;
    }

    Long getSupplierId() {
        return supplierId;
    }

    String getDrNo() {
        return drNo;
    }

    String getSiNo() {
        return siNo;
    }

    String getBatchNo() {
        return batchNo;
    }

    LocalDate getExpiryDate() {
        return expiryDate;
    }
}

interface StockMovementRepository extends JpaRepository<StockMovement, Long> {
    /** Items of {@code items} whose stock in a warehouse and fund moved after {@code at}. */
    @Query("""
            select distinct m.itemId from StockMovement m where m.warehouseId = :wh and m.fundCode = :fund and m.createdAt > :at
              and m.itemId in :items""")
    List<Long> movedSince(@Param("wh") long warehouseId, @Param("fund") String fund, @Param("at") java.time.Instant at, @Param("items") List<Long> items);

    @Query("""
            select m from StockMovement m where m.itemId = :item and (:wh is null or m.warehouseId = :wh) and m.movementDate <= :to
            order by m.warehouseId, m.fundCode, m.movementDate, m.id""")
    List<StockMovement> card(@Param("item") long itemId, @Param("wh") Long warehouseId, @Param("to") LocalDate to);

    @Query("select m from StockMovement m where m.movementDate <= :d order by m.itemId, m.warehouseId, m.fundCode, m.movementDate, m.id")
    List<StockMovement> upTo(@Param("d") LocalDate date);

    @Query("select m from StockMovement m where m.movementType = 'ISSUE' and m.movementDate between :from and :to order by m.movementDate, m.id")
    List<StockMovement> issuesBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);
}

/** A Requisition and Issue Slip (TOR 23.7, 23.9). */
@Entity
@Table(name = "ris", schema = "inv")
class Ris extends BaseEntity {

    enum Status { DRAFT, PENDING, APPROVED, ISSUED, REJECTED, CANCELLED }

    @Column(name = "ris_no", length = 60)
    private String risNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "warehouse_id", nullable = false)
    private long warehouseId;
    @Column(name = "fund_code", nullable = false, length = 30)
    private String fundCode;
    @Column(name = "purpose", nullable = false, length = 1000)
    private String purpose;
    @Column(name = "ris_date", nullable = false)
    private LocalDate risDate;
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.DRAFT;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "submitted_at")
    private Instant submittedAt;
    @Column(name = "approved_by")
    private Long approvedBy;
    @Column(name = "approved_at")
    private Instant approvedAt;
    @Column(name = "issued_by")
    private Long issuedBy;
    @Column(name = "issued_at")
    private Instant issuedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "ris_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<RisLine> lines = new ArrayList<>();

    protected Ris() {
    }

    Ris(long orgUnitId, long warehouseId, String fundCode, String purpose, LocalDate risDate, List<RisLine> lines, long requestedBy, Instant now) {
        this.orgUnitId = orgUnitId;
        this.warehouseId = warehouseId;
        this.fundCode = fundCode;
        this.purpose = purpose;
        this.risDate = risDate;
        this.lines.addAll(lines);
        this.requestedBy = requestedBy;
        this.createdAt = now;
    }

    void submitted(String no, UUID allocation, Instant now) {
        if (status != Status.DRAFT) {
            throw new Errors.Conflict("RIS_NOT_DRAFT", "Only a draft RIS can be submitted");
        }
        risNo = no;
        numberAllocationId = allocation;
        submittedAt = now;
        status = Status.PENDING;
    }

    void decided(Status s, Long by, Instant now, String reason) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("RIS_NOT_PENDING", "This RIS is " + status);
        }
        status = s;
        approvedBy = by;
        approvedAt = now;
        decisionReason = reason;
    }

    void returned(String reason) {
        status = Status.DRAFT;
        decisionReason = reason;
    }

    void issued(long by, Instant now, UUID journal) {
        if (status != Status.APPROVED) {
            throw new Errors.Conflict("RIS_NOT_APPROVED", "Only an approved RIS can be issued (this one is " + status + ")");
        }
        status = Status.ISSUED;
        issuedBy = by;
        issuedAt = now;
        journalId = journal;
    }

    void cancelled(String reason) {
        if (status != Status.DRAFT && status != Status.APPROVED) {
            throw new Errors.Conflict("RIS_NOT_CANCELLABLE", "A " + status + " RIS cannot be cancelled");
        }
        status = Status.CANCELLED;
        decisionReason = reason;
    }

    String getRisNo() {
        return risNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    long getWarehouseId() {
        return warehouseId;
    }

    String getFundCode() {
        return fundCode;
    }

    String getPurpose() {
        return purpose;
    }

    LocalDate getRisDate() {
        return risDate;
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

    Long getApprovedBy() {
        return approvedBy;
    }

    Instant getApprovedAt() {
        return approvedAt;
    }

    Long getIssuedBy() {
        return issuedBy;
    }

    Instant getIssuedAt() {
        return issuedAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<RisLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "ris_line", schema = "inv")
class RisLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "item_id", nullable = false, updatable = false)
    private long itemId;
    @Column(name = "qty_requested", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal qtyRequested;
    @Column(name = "qty_issued", nullable = false, precision = 19, scale = 4)
    private BigDecimal qtyIssued = BigDecimal.ZERO;
    @Column(name = "unit_cost", precision = 19, scale = 4)
    private BigDecimal unitCost;
    @Column(name = "total_cost", precision = 19, scale = 4)
    private BigDecimal totalCost;

    protected RisLine() {
    }

    RisLine(int lineNo, long itemId, BigDecimal qtyRequested) {
        this.lineNo = lineNo;
        this.itemId = itemId;
        this.qtyRequested = qtyRequested;
    }

    void issued(BigDecimal qty, BigDecimal unitCost, BigDecimal totalCost) {
        this.qtyIssued = qty;
        this.unitCost = unitCost;
        this.totalCost = totalCost;
    }

    int getLineNo() {
        return lineNo;
    }

    long getItemId() {
        return itemId;
    }

    BigDecimal getQtyRequested() {
        return qtyRequested;
    }

    BigDecimal getQtyIssued() {
        return qtyIssued;
    }

    BigDecimal getUnitCost() {
        return unitCost;
    }

    BigDecimal getTotalCost() {
        return totalCost;
    }
}

interface RisRepository extends JpaRepository<Ris, Long> {
    Optional<Ris> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Ris r where r.publicId = :id")
    Optional<Ris> lockByPublicId(@Param("id") UUID id);

    @Query("select r from Ris r where (:status is null or r.status = :status) order by r.createdAt desc")
    List<Ris> search(@Param("status") Ris.Status status);
}
