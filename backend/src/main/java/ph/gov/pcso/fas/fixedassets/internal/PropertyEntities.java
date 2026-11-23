package ph.gov.pcso.fas.fixedassets.internal;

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
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Impairment of one PPE item (TOR 22.4.17-18): carrying amount less the recoverable amount PCSO determines. */
@Entity
@Table(name = "impairment", schema = "fa")
class Impairment extends BaseEntity {

    enum Status { PENDING, APPROVED, REJECTED, CANCELLED }

    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "impairment_date", nullable = false, updatable = false)
    private LocalDate impairmentDate;
    @Column(name = "carrying_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal carryingAmount;
    @Column(name = "recoverable_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal recoverableAmount;
    @Column(name = "loss", precision = 19, scale = 4)
    private BigDecimal loss;
    @Column(name = "basis", nullable = false, updatable = false, length = 1000)
    private String basis;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Impairment() {
    }

    Impairment(long assetId, LocalDate date, BigDecimal carrying, BigDecimal recoverable, String basis, long preparedBy, Instant now) {
        this.assetId = assetId;
        this.impairmentDate = date;
        this.carryingAmount = carrying;
        this.recoverableAmount = recoverable;
        this.basis = basis;
        this.preparedBy = preparedBy;
        this.status = Status.PENDING;
        this.createdAt = now;
    }

    void approved(BigDecimal carrying, BigDecimal loss, UUID journal, Long by, String reason, Instant now) {
        decide(by, reason, now);
        this.carryingAmount = carrying;
        this.loss = loss;
        this.journalId = journal;
        this.status = Status.APPROVED;
    }

    void ended(Status s, Long by, String reason, Instant now) {
        decide(by, reason, now);
        this.status = s;
    }

    private void decide(Long by, String reason, Instant now) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("IMPAIRMENT_DECIDED", "This impairment is already " + status);
        }
        this.decidedBy = by;
        this.decidedAt = now;
        this.decisionReason = reason;
    }

    long getAssetId() {
        return assetId;
    }

    LocalDate getImpairmentDate() {
        return impairmentDate;
    }

    BigDecimal getCarryingAmount() {
        return carryingAmount;
    }

    BigDecimal getRecoverableAmount() {
        return recoverableAmount;
    }

    BigDecimal getLoss() {
        return loss;
    }

    String getBasis() {
        return basis;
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

    String getDecisionReason() {
        return decisionReason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}

/** A property tag (TOR 22.4.11). Only one tag of an item is active; replacing a damaged or lost tag supersedes it. */
@Entity
@Table(name = "asset_tag", schema = "fa")
class AssetTag {

    enum Status { ACTIVE, SUPERSEDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "tag_code", nullable = false, updatable = false, length = 80)
    private String tagCode;
    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "reason", updatable = false, length = 500)
    private String reason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "superseded_at")
    private Instant supersededAt;

    protected AssetTag() {
    }

    AssetTag(long assetId, String code, int version, String reason, long by, Instant now) {
        this.assetId = assetId;
        this.tagCode = code;
        this.versionNo = version;
        this.reason = reason;
        this.status = Status.ACTIVE;
        this.createdBy = by;
        this.createdAt = now;
    }

    void superseded(Instant now) {
        status = Status.SUPERSEDED;
        supersededAt = now;
    }

    long getAssetId() {
        return assetId;
    }

    String getTagCode() {
        return tagCode;
    }

    int getVersionNo() {
        return versionNo;
    }

    Status getStatus() {
        return status;
    }

    String getReason() {
        return reason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getSupersededAt() {
        return supersededAt;
    }
}

/** A physical count of one office's PPE or semi-expendables of one fund (RPCPPE / RPCSP). */
@Entity
@Table(name = "physical_count", schema = "fa")
class PropertyCount extends BaseEntity {

    enum Status { OPEN, PENDING, APPROVED, REJECTED, CANCELLED }

    @Column(name = "doc_no", nullable = false, updatable = false, length = 60)
    private String docNo;
    @Column(name = "number_allocation_id", nullable = false, updatable = false)
    private UUID numberAllocationId;
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private AssetClass.Kind kind;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "count_date", nullable = false, updatable = false)
    private LocalDate countDate;
    @Column(name = "committee", length = 1000)
    private String committee;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @JoinColumn(name = "count_id", nullable = false, updatable = false)
    private List<PropertyCountLine> lines = new ArrayList<>();

    protected PropertyCount() {
    }

    PropertyCount(String docNo, UUID allocation, AssetClass.Kind kind, String fundCode, long orgUnitId, LocalDate date, String committee, long by,
            Instant now) {
        this.docNo = docNo;
        this.numberAllocationId = allocation;
        this.kind = kind;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.countDate = date;
        this.committee = committee;
        this.preparedBy = by;
        this.status = Status.OPEN;
        this.createdAt = now;
    }

    void requireOpen() {
        if (status != Status.OPEN) {
            throw new Errors.Conflict("COUNT_NOT_OPEN", "Count " + docNo + " is " + status);
        }
    }

    /** Submitted: items not found are missing. */
    void submitted() {
        requireOpen();
        lines.stream().filter(l -> l.getResult() == PropertyCountLine.Result.NOT_YET).forEach(PropertyCountLine::missing);
        status = Status.PENDING;
    }

    /** Sent back for more counting: missing items are not yet counted again. */
    void reopened(String reason) {
        status = Status.OPEN;
        decisionReason = reason;
        lines.stream().filter(l -> l.getResult() == PropertyCountLine.Result.MISSING).forEach(PropertyCountLine::notYet);
    }

    void decided(Status s, Long by, String reason, Instant now) {
        if (status != Status.PENDING && !(status == Status.OPEN && s == Status.CANCELLED)) {
            throw new Errors.Conflict("COUNT_STATUS", "Count " + docNo + " is " + status);
        }
        status = s;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
    }

    String getDocNo() {
        return docNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    AssetClass.Kind getKind() {
        return kind;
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

    String getCommittee() {
        return committee;
    }

    Status getStatus() {
        return status;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<PropertyCountLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "physical_count_line", schema = "fa")
class PropertyCountLine {

    enum Result { NOT_YET, FOUND, MISSING, FOUND_ELSEWHERE, UNKNOWN_TAG }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "asset_id", updatable = false)
    private Long assetId;
    @Column(name = "expected", nullable = false, updatable = false)
    private boolean expected;
    @Enumerated(EnumType.STRING)
    @Column(name = "result", nullable = false, length = 16)
    private Result result;
    @Column(name = "custodian_id", updatable = false)
    private Long custodianId;
    @Column(name = "cost", updatable = false, precision = 19, scale = 4)
    private BigDecimal cost;
    @Column(name = "scanned_code", length = 80)
    private String scannedCode;
    @Column(name = "condition_found", length = 200)
    private String conditionFound;
    @Column(name = "location_found", length = 300)
    private String locationFound;
    @Column(name = "remarks", length = 1000)
    private String remarks;
    @Column(name = "counted_at")
    private Instant countedAt;
    @Column(name = "counted_by")
    private Long countedBy;

    protected PropertyCountLine() {
    }

    /** An item on the office's records when the count started. */
    static PropertyCountLine expected(Asset a) {
        var l = new PropertyCountLine();
        l.assetId = a.getId();
        l.expected = true;
        l.result = Result.NOT_YET;
        l.custodianId = a.getCustodianId();
        l.cost = a.getAcquisitionCost();
        return l;
    }

    /** Something found that is not on the office's records: another office's item, or a tag the register does not know. */
    static PropertyCountLine unexpected(Asset a, String scanned) {
        var l = new PropertyCountLine();
        l.assetId = a == null ? null : a.getId();
        l.expected = false;
        l.result = a == null ? Result.UNKNOWN_TAG : Result.FOUND_ELSEWHERE;
        l.custodianId = a == null ? null : a.getCustodianId();
        l.cost = a == null ? null : a.getAcquisitionCost();
        l.scannedCode = scanned;
        return l;
    }

    void counted(String scanned, String condition, String location, String remarks, long by, Instant now) {
        if (expected) {
            result = Result.FOUND;
        }
        scannedCode = scanned;
        conditionFound = condition;
        locationFound = location;
        this.remarks = remarks;
        countedBy = by;
        countedAt = now;
    }

    void missing() {
        result = Result.MISSING;
    }

    void notYet() {
        result = Result.NOT_YET;
    }

    Long getAssetId() {
        return assetId;
    }

    boolean isExpected() {
        return expected;
    }

    Result getResult() {
        return result;
    }

    Long getCustodianId() {
        return custodianId;
    }

    BigDecimal getCost() {
        return cost;
    }

    String getScannedCode() {
        return scannedCode;
    }

    String getConditionFound() {
        return conditionFound;
    }

    String getLocationFound() {
        return locationFound;
    }

    String getRemarks() {
        return remarks;
    }

    Instant getCountedAt() {
        return countedAt;
    }
}

/** A repair or maintenance job on an item (MP-10.3-06; TOR 22.9.1(13)). */
@Entity
@Table(name = "repair", schema = "fa")
class Repair extends BaseEntity {

    enum Status { OPEN, CLOSED }

    enum Outcome { REPAIRED, BEYOND_REPAIR }

    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "sent_date", nullable = false, updatable = false)
    private LocalDate sentDate;
    @Column(name = "repairer", nullable = false, updatable = false, length = 300)
    private String repairer;
    @Column(name = "supplier_id", updatable = false)
    private Long supplierId;
    @Column(name = "problem", nullable = false, updatable = false, length = 1000)
    private String problem;
    @Column(name = "reference", updatable = false, length = 100)
    private String reference;
    @Column(name = "estimated_cost", updatable = false, precision = 19, scale = 4)
    private BigDecimal estimatedCost;
    @Column(name = "actual_cost", precision = 19, scale = 4)
    private BigDecimal actualCost;
    @Column(name = "returned_date")
    private LocalDate returnedDate;
    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 14)
    private Outcome outcome;
    @Column(name = "remarks", length = 1000)
    private String remarks;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "closed_by")
    private Long closedBy;

    protected Repair() {
    }

    Repair(long assetId, LocalDate sent, String repairer, Long supplierId, String problem, String reference, BigDecimal estimated, long by, Instant now) {
        this.assetId = assetId;
        this.sentDate = sent;
        this.repairer = repairer;
        this.supplierId = supplierId;
        this.problem = problem;
        this.reference = reference;
        this.estimatedCost = estimated;
        this.status = Status.OPEN;
        this.createdBy = by;
        this.createdAt = now;
    }

    void closed(LocalDate returned, Outcome outcome, BigDecimal actual, String remarks, long by) {
        if (status != Status.OPEN) {
            throw new Errors.Conflict("REPAIR_CLOSED", "This repair is already closed");
        }
        this.returnedDate = returned;
        this.outcome = outcome;
        this.actualCost = actual;
        this.remarks = remarks;
        this.closedBy = by;
        this.status = Status.CLOSED;
    }

    long getAssetId() {
        return assetId;
    }

    LocalDate getSentDate() {
        return sentDate;
    }

    String getRepairer() {
        return repairer;
    }

    Long getSupplierId() {
        return supplierId;
    }

    String getProblem() {
        return problem;
    }

    String getReference() {
        return reference;
    }

    BigDecimal getEstimatedCost() {
        return estimatedCost;
    }

    BigDecimal getActualCost() {
        return actualCost;
    }

    LocalDate getReturnedDate() {
        return returnedDate;
    }

    Outcome getOutcome() {
        return outcome;
    }

    String getRemarks() {
        return remarks;
    }

    Status getStatus() {
        return status;
    }
}

interface ImpairmentRepository extends JpaRepository<Impairment, Long> {

    Optional<Impairment> findByPublicId(UUID id);

    boolean existsByAssetIdAndStatus(long assetId, Impairment.Status status);

    @Query("select i from Impairment i where (:status is null or i.status = :status) order by i.createdAt desc")
    List<Impairment> search(@Param("status") Impairment.Status status);
}

interface AssetTagRepository extends JpaRepository<AssetTag, Long> {

    Optional<AssetTag> findByTagCode(String code);

    Optional<AssetTag> findByAssetIdAndStatus(long assetId, AssetTag.Status status);

    List<AssetTag> findByAssetIdOrderByVersionNoAsc(long assetId);
}

interface PropertyCountRepository extends JpaRepository<PropertyCount, Long> {

    Optional<PropertyCount> findByPublicId(UUID id);

    @Query("select c from PropertyCount c where (:status is null or c.status = :status) order by c.createdAt desc")
    List<PropertyCount> search(@Param("status") PropertyCount.Status status);

    @Query("select count(c) > 0 from PropertyCount c where c.orgUnitId = :unit and c.fundCode = :fund and c.kind = :kind and c.status in "
            + "(ph.gov.pcso.fas.fixedassets.internal.PropertyCount.Status.OPEN, ph.gov.pcso.fas.fixedassets.internal.PropertyCount.Status.PENDING)")
    boolean anyOpen(@Param("unit") long unit, @Param("fund") String fund, @Param("kind") AssetClass.Kind kind);
}

interface RepairRepository extends JpaRepository<Repair, Long> {

    Optional<Repair> findByPublicId(UUID id);

    Optional<Repair> findByAssetIdAndStatus(long assetId, Repair.Status status);

    List<Repair> findByAssetIdOrderBySentDateAsc(long assetId);

    @Query("select r from Repair r where r.sentDate <= :to and (r.returnedDate is null or r.returnedDate >= :from) order by r.sentDate, r.id")
    List<Repair> during(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
