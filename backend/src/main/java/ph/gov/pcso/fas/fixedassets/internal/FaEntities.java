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

/** Property, plant and equipment and semi-expendable property (fa schema, V4_4). */
final class FaEntities {
    private FaEntities() {
    }
}

@Entity
@Table(name = "asset_class", schema = "fa")
class AssetClass extends BaseEntity {

    /**
     * INTANGIBLE: computer software, licences and other intangible assets, amortized like PPE (GAM Vol. I ch. 11; PPSAS 31).
     * INVESTMENT_PROP: land or buildings held to earn rentals or for capital appreciation (PAS 40 ¶5), cost model.
     */
    enum Kind { PPE, SEMI_EXPENDABLE, INTANGIBLE, INVESTMENT_PROP }

    enum Status { PENDING, ACTIVE, REJECTED, INACTIVE }

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private Kind kind;
    @Column(name = "useful_life_months")
    private Integer usefulLifeMonths;
    @Column(name = "residual_percent", precision = 9, scale = 4)
    private BigDecimal residualPercent;
    /** False for PPE that is not depreciated: land, construction in progress (GAM Vol. I ch. 10). */
    @Column(name = "depreciable", nullable = false, updatable = false)
    private boolean depreciable = true;
    /** COST or REVALUATION (PAS 16 ¶29), changed only by an approved change of policy. */
    @Column(name = "measurement", nullable = false, length = 12)
    private String measurement = "COST";
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.PENDING;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AssetClass() {
    }

    AssetClass(String code, String name, Kind kind, Integer usefulLifeMonths, BigDecimal residualPercent, long requestedBy, Instant now) {
        this.code = code;
        this.name = name;
        this.kind = kind;
        this.usefulLifeMonths = usefulLifeMonths;
        this.residualPercent = residualPercent;
        this.requestedBy = requestedBy;
        this.createdAt = now;
    }

    void decided(boolean approved, Long by, String reason) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("CLASS_STATUS", "Class " + code + " is " + status);
        }
        status = approved ? Status.ACTIVE : Status.REJECTED;
        decidedBy = by;
        decisionReason = reason;
    }

    void notDepreciated() {
        depreciable = false;
    }

    boolean depreciable() {
        return depreciable;
    }

    String getMeasurement() {
        return measurement;
    }

    void measurement(String model) {
        measurement = model;
    }

    /** Carried as an asset and depreciated (PPE) or amortized (intangible), rather than a semi-expendable expensed on issue. */
    boolean ppe() {
        return kind != Kind.SEMI_EXPENDABLE;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    Kind getKind() {
        return kind;
    }

    Integer getUsefulLifeMonths() {
        return usefulLifeMonths;
    }

    BigDecimal getResidualPercent() {
        return residualPercent;
    }

    Status getStatus() {
        return status;
    }

    long getRequestedBy() {
        return requestedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }
}

/** One item of property in the register (TOR 22.4.4). */
@Entity
@Table(name = "asset", schema = "fa")
class Asset extends BaseEntity {

    enum Status { PENDING, IN_STORAGE, ISSUED, FOR_REPAIR, UNSERVICEABLE, LOST, STOLEN, DAMAGED, DESTROYED, DISPOSED, REJECTED, LIFE_ENDED }

    /** How the asset came: received on an IAR, held before the system, donated, transferred in from another agency, or built (construction completed). */
    enum Source { IAR, OPENING, DONATION, TRANSFER_IN, CONSTRUCTION }

    @Column(name = "property_no", length = 60)
    private String propertyNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    /** Changed only by an approved reclassification ({@link #reclassified}). */
    @Column(name = "class_id", nullable = false)
    private long classId;
    @Column(name = "description", nullable = false, length = 1000)
    private String description;
    @Column(name = "model", length = 200)
    private String model;
    @Column(name = "serial_no", length = 100)
    private String serialNo;
    @Column(name = "unit", nullable = false, length = 30)
    private String unit;
    /** The cost, including capitalized improvements ({@link #improved}); the original cost is in the asset's history. */
    @Column(name = "acquisition_cost", nullable = false, precision = 19, scale = 4)
    private BigDecimal acquisitionCost;
    @Column(name = "acquisition_date", nullable = false, updatable = false)
    private LocalDate acquisitionDate;
    @Column(name = "residual_value", nullable = false, precision = 19, scale = 4)
    private BigDecimal residualValue;
    @Column(name = "useful_life_months")
    private Integer usefulLifeMonths;
    @Column(name = "improvement_cost", nullable = false, precision = 19, scale = 4)
    private BigDecimal improvementCost = BigDecimal.ZERO;
    @Column(name = "estimate_revised", nullable = false)
    private boolean estimateRevised;
    @Column(name = "depreciation_start")
    private LocalDate depreciationStart;
    @Column(name = "accumulated_depreciation", nullable = false, precision = 19, scale = 4)
    private BigDecimal accumulatedDepreciation = BigDecimal.ZERO;
    @Column(name = "depreciated_through")
    private LocalDate depreciatedThrough;
    @Column(name = "accumulated_impairment", nullable = false, precision = 19, scale = 4)
    private BigDecimal accumulatedImpairment = BigDecimal.ZERO;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "location", length = 300)
    private String location;
    /** The standard item code from the item master (TOR 22.3.2), carried from the PO line it was bought on. */
    @Column(name = "item_code", length = 50)
    private String itemCode;
    @Column(name = "supplier_id", updatable = false)
    private Long supplierId;
    @Column(name = "po_no", updatable = false, length = 60)
    private String poNo;
    @Column(name = "iar_no", updatable = false, length = 60)
    private String iarNo;
    @Column(name = "iar_line_id", updatable = false)
    private Long iarLineId;
    @Column(name = "dr_no", updatable = false, length = 60)
    private String drNo;
    @Column(name = "invoice_no", length = 60)
    private String invoiceNo;
    @Column(name = "warranty_until")
    private LocalDate warrantyUntil;
    @Column(name = "insurance_policy_no", length = 100)
    private String insurancePolicyNo;
    @Column(name = "insurance_company", length = 200)
    private String insuranceCompany;
    @Column(name = "insurance_amount", precision = 19, scale = 4)
    private BigDecimal insuranceAmount;
    @Column(name = "insurance_from")
    private LocalDate insuranceFrom;
    @Column(name = "insurance_to")
    private LocalDate insuranceTo;
    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, updatable = false, length = 10)
    private Source source;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 14)
    private Status status;
    @Column(name = "custodian_id")
    private Long custodianId;
    @Column(name = "accountability_id")
    private Long accountabilityId;
    @Column(name = "expensed", nullable = false)
    private boolean expensed;
    @Column(name = "registered_by", nullable = false, updatable = false)
    private long registeredBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    /** Classified as held for sale (PFRS 5): not depreciated, carried in the held-for-sale accounts. */
    @Column(name = "held_for_sale", nullable = false)
    private boolean heldForSale;
    /** What the asset has credited to the revaluation surplus and not yet used (PAS 16 ¶39-40). */
    @Column(name = "revaluation_surplus", nullable = false, precision = 19, scale = 4)
    private BigDecimal revaluationSurplus = BigDecimal.ZERO;

    protected Asset() {
    }

    /** The descriptive fields of an asset, kept by the property officer (TOR 22.4.4). */
    record Details(String description, String model, String serialNo, String location, String invoiceNo, LocalDate warrantyUntil, String insurancePolicyNo,
            String insuranceCompany, BigDecimal insuranceAmount, LocalDate insuranceFrom, LocalDate insuranceTo) {
    }

    record Acquisition(long classId, String unit, BigDecimal cost, LocalDate date, BigDecimal residual, Integer lifeMonths, LocalDate depreciationStart,
            String fundCode, long orgUnitId, Long supplierId, String poNo, String iarNo, Long iarLineId, String drNo, Source source) {
    }

    Asset(Acquisition a, Details d, long registeredBy, Instant now) {
        this.classId = a.classId();
        this.unit = a.unit();
        this.acquisitionCost = a.cost();
        this.acquisitionDate = a.date();
        this.residualValue = a.residual();
        this.usefulLifeMonths = a.lifeMonths();
        this.depreciationStart = a.depreciationStart();
        this.fundCode = a.fundCode();
        this.orgUnitId = a.orgUnitId();
        this.supplierId = a.supplierId();
        this.poNo = a.poNo();
        this.iarNo = a.iarNo();
        this.iarLineId = a.iarLineId();
        this.drNo = a.drNo();
        this.source = a.source();
        this.status = a.source() == Source.IAR ? Status.IN_STORAGE : Status.PENDING; // all but IAR receipts wait for approval
        this.registeredBy = registeredBy;
        this.createdAt = now;
        edit(d);
    }

    void edit(Details d) {
        this.description = d.description();
        this.model = d.model();
        this.serialNo = d.serialNo();
        this.location = d.location();
        this.invoiceNo = d.invoiceNo();
        this.warrantyUntil = d.warrantyUntil();
        this.insurancePolicyNo = d.insurancePolicyNo();
        this.insuranceCompany = d.insuranceCompany();
        this.insuranceAmount = d.insuranceAmount();
        this.insuranceFrom = d.insuranceFrom();
        this.insuranceTo = d.insuranceTo();
    }

    void numbered(String propertyNo, UUID allocation) {
        this.propertyNo = propertyNo;
        this.numberAllocationId = allocation;
    }

    /** An opening registration decided: in storage, or rejected. */
    void registrationDecided(boolean approved, Long by) {
        require(Status.PENDING);
        status = approved ? Status.IN_STORAGE : Status.REJECTED;
        decidedBy = by;
    }

    /** Opening balances carry the depreciation already recorded in the books. */
    void openingDepreciation(BigDecimal accumulated, LocalDate through) {
        accumulatedDepreciation = accumulated;
        depreciatedThrough = through;
    }

    void issued(long custodian, long accountability, long officeId) {
        if (status != Status.IN_STORAGE) {
            throw new Errors.Conflict("ASSET_NOT_IN_STORAGE", propertyNo + " is " + status + "; only property in storage can be issued");
        }
        status = Status.ISSUED;
        custodianId = custodian;
        accountabilityId = accountability;
        orgUnitId = officeId;
    }

    void released() {
        status = Status.IN_STORAGE;
        custodianId = null;
        accountabilityId = null;
    }

    /** A low-valued semi-expendable whose estimated useful life ended in use: accountability ends (C2022-004 §4.9a, 4.10). */
    void lifeEnded() {
        status = Status.LIFE_ENDED;
        custodianId = null;
        accountabilityId = null;
    }

    void moved(long officeId) {
        orgUnitId = officeId;
    }

    void expensed(boolean value) {
        expensed = value;
    }

    void status(Status s) {
        status = s;
    }

    void depreciated(BigDecimal amount, LocalDate through) {
        accumulatedDepreciation = accumulatedDepreciation.add(amount);
        depreciatedThrough = through;
    }

    void disposed() {
        status = Status.DISPOSED;
        custodianId = null;
        accountabilityId = null;
    }

    void impaired(BigDecimal loss) {
        accumulatedImpairment = accumulatedImpairment.add(loss);
    }

    /** Carrying amount: cost less accumulated depreciation and impairment. */
    /** An approved capitalized improvement: added to cost (and life, if it extends it); depreciation then spreads what is left. */
    void improved(BigDecimal amount, int addedLifeMonths) {
        acquisitionCost = acquisitionCost.add(amount);
        improvementCost = improvementCost.add(amount);
        if (usefulLifeMonths != null) {
            usefulLifeMonths = usefulLifeMonths + addedLifeMonths;
        }
    }

    /** An approved reclassification to another PPE class. */
    void reclassified(long newClassId) {
        classId = newClassId;
    }

    BigDecimal getImprovementCost() {
        return improvementCost;
    }

    boolean isEstimateRevised() {
        return estimateRevised;
    }

    /** Whether depreciation spreads what is left over the remaining life (after an impairment or an improvement). */
    boolean remeasured() {
        return accumulatedImpairment.signum() > 0 || improvementCost.signum() > 0 || estimateRevised;
    }

    /** A change in accounting estimate (PFRS/IPSAS): the new total useful life and residual value apply from now on. */
    void estimateRevised(int lifeMonths, BigDecimal residual) {
        usefulLifeMonths = lifeMonths;
        residualValue = residual;
        estimateRevised = true;
    }

    BigDecimal bookValue() {
        return acquisitionCost.subtract(accumulatedDepreciation).subtract(accumulatedImpairment);
    }

    boolean isHeldForSale() {
        return heldForSale;
    }

    void heldForSale(boolean value) {
        heldForSale = value;
    }

    BigDecimal getRevaluationSurplus() {
        return revaluationSurplus;
    }

    /**
     * Carried at a revalued amount (PAS 16 ¶35(b)): the accumulated depreciation and impairment are eliminated against
     * the gross carrying amount, which becomes the revalued amount; depreciation then spreads it, less the residual
     * value, over the remaining life.
     */
    void revalued(BigDecimal amount, BigDecimal surplusChange) {
        acquisitionCost = amount;
        accumulatedDepreciation = BigDecimal.ZERO;
        accumulatedImpairment = BigDecimal.ZERO;
        revaluationSurplus = revaluationSurplus.add(surplusChange);
        estimateRevised = true;
        if (residualValue.compareTo(amount) > 0) {
            residualValue = amount;
        }
    }

    BigDecimal getAccumulatedImpairment() {
        return accumulatedImpairment;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("ASSET_STATUS", (propertyNo == null ? "The asset" : propertyNo) + " is " + status + ", expected " + s);
        }
    }

    String getPropertyNo() {
        return propertyNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getClassId() {
        return classId;
    }

    String getDescription() {
        return description;
    }

    String getModel() {
        return model;
    }

    String getSerialNo() {
        return serialNo;
    }

    String getUnit() {
        return unit;
    }

    BigDecimal getAcquisitionCost() {
        return acquisitionCost;
    }

    LocalDate getAcquisitionDate() {
        return acquisitionDate;
    }

    BigDecimal getResidualValue() {
        return residualValue;
    }

    Integer getUsefulLifeMonths() {
        return usefulLifeMonths;
    }

    LocalDate getDepreciationStart() {
        return depreciationStart;
    }

    BigDecimal getAccumulatedDepreciation() {
        return accumulatedDepreciation;
    }

    LocalDate getDepreciatedThrough() {
        return depreciatedThrough;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getLocation() {
        return location;
    }

    String getItemCode() {
        return itemCode;
    }

    void itemCode(String code) {
        this.itemCode = code;
    }

    Long getSupplierId() {
        return supplierId;
    }

    String getPoNo() {
        return poNo;
    }

    String getIarNo() {
        return iarNo;
    }

    Long getIarLineId() {
        return iarLineId;
    }

    String getDrNo() {
        return drNo;
    }

    String getInvoiceNo() {
        return invoiceNo;
    }

    LocalDate getWarrantyUntil() {
        return warrantyUntil;
    }

    String getInsurancePolicyNo() {
        return insurancePolicyNo;
    }

    String getInsuranceCompany() {
        return insuranceCompany;
    }

    BigDecimal getInsuranceAmount() {
        return insuranceAmount;
    }

    LocalDate getInsuranceFrom() {
        return insuranceFrom;
    }

    LocalDate getInsuranceTo() {
        return insuranceTo;
    }

    Source getSource() {
        return source;
    }

    Status getStatus() {
        return status;
    }

    Long getCustodianId() {
        return custodianId;
    }

    Long getAccountabilityId() {
        return accountabilityId;
    }

    boolean isExpensed() {
        return expensed;
    }

    long getRegisteredBy() {
        return registeredBy;
    }
}

/** A line of an asset's history: its property card. */
@Entity
@Table(name = "asset_event", schema = "fa")
class AssetEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "event_date", nullable = false, updatable = false)
    private LocalDate eventDate;
    @Column(name = "event_type", nullable = false, updatable = false, length = 14)
    private String eventType;
    @Column(name = "doc_type", updatable = false, length = 12)
    private String docType;
    @Column(name = "doc_no", updatable = false, length = 60)
    private String docNo;
    @Column(name = "custodian_id", updatable = false)
    private Long custodianId;
    @Column(name = "org_unit_id", updatable = false)
    private Long orgUnitId;
    @Column(name = "amount", updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "accumulated_after", updatable = false, precision = 19, scale = 4)
    private BigDecimal accumulatedAfter;
    @Column(name = "status_after", updatable = false, length = 14)
    private String statusAfter;
    @Column(name = "remarks", updatable = false, length = 1000)
    private String remarks;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    protected AssetEvent() {
    }

    AssetEvent(Asset a, LocalDate date, String type, String docType, String docNo, BigDecimal amount, String remarks, Long by, Instant now) {
        this.assetId = a.getId();
        this.eventDate = date;
        this.eventType = type;
        this.docType = docType;
        this.docNo = docNo;
        this.custodianId = a.getCustodianId();
        this.orgUnitId = a.getOrgUnitId();
        this.amount = amount;
        this.accumulatedAfter = a.getAccumulatedDepreciation();
        this.statusAfter = a.getStatus().name();
        this.remarks = remarks;
        this.createdAt = now;
        this.createdBy = by;
    }

    LocalDate getEventDate() {
        return eventDate;
    }

    String getEventType() {
        return eventType;
    }

    String getDocType() {
        return docType;
    }

    String getDocNo() {
        return docNo;
    }

    Long getCustodianId() {
        return custodianId;
    }

    Long getOrgUnitId() {
        return orgUnitId;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getAccumulatedAfter() {
        return accumulatedAfter;
    }

    String getStatusAfter() {
        return statusAfter;
    }

    String getRemarks() {
        return remarks;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}

/** A Property Acknowledgement Receipt or Inventory Custodian Slip (TOR 22.5). */
@Entity
@Table(name = "accountability", schema = "fa")
class Accountability extends BaseEntity {

    enum Type { PAR, ICS }

    enum Status { DRAFT, ISSUED, ACKNOWLEDGED, CLOSED, VOIDED, CANCELLED }

    @Enumerated(EnumType.STRING)
    @Column(name = "doc_type", nullable = false, updatable = false, length = 3)
    private Type type;
    @Column(name = "doc_no", length = 60)
    private String docNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "employee_id", nullable = false, updatable = false)
    private long employeeId;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "issue_date", nullable = false)
    private LocalDate issueDate;
    @Column(name = "remarks", length = 1000)
    private String remarks;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private Status status = Status.DRAFT;
    @Column(name = "received_by_name", length = 300)
    private String receivedByName;
    @Column(name = "received_at")
    private LocalDate receivedAt;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "void_journal_id")
    private UUID voidJournalId;
    @Column(name = "void_reason", length = 1000)
    private String voidReason;
    @Column(name = "source_transfer_id", updatable = false)
    private Long sourceTransferId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "issued_at")
    private Instant issuedAt;
    @Column(name = "value_class", length = 4)
    private String valueClass;
    @Column(name = "reissue_justification", length = 1000)
    private String reissueJustification;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "accountability_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<AccountabilityLine> lines = new ArrayList<>();

    protected Accountability() {
    }

    Accountability(Type type, long employeeId, long orgUnitId, String fundCode, LocalDate issueDate, String remarks, List<Long> assetIds, Long sourceTransferId,
            long preparedBy, Instant now) {
        this.type = type;
        this.employeeId = employeeId;
        this.orgUnitId = orgUnitId;
        this.fundCode = fundCode;
        this.issueDate = issueDate;
        this.remarks = remarks;
        assetIds.forEach(a -> lines.add(new AccountabilityLine(a)));
        this.sourceTransferId = sourceTransferId;
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void issued(String no, UUID allocation, UUID journal, Instant now) {
        require(Status.DRAFT);
        docNo = no;
        numberAllocationId = allocation;
        journalId = journal;
        issuedAt = now;
        status = Status.ISSUED;
    }

    void acknowledged(String name, LocalDate on) {
        require(Status.ISSUED);
        receivedByName = name;
        receivedAt = on;
        status = Status.ACKNOWLEDGED;
    }

    void voided(String reason, UUID reversal) {
        if (status != Status.ISSUED && status != Status.ACKNOWLEDGED) {
            throw new Errors.Conflict("ACCOUNTABILITY_STATUS", docNo + " is " + status + "; only an issued PAR/ICS can be voided");
        }
        if (lines.stream().anyMatch(l -> l.getReleasedOn() != null)) {
            throw new Errors.Conflict("ACCOUNTABILITY_MOVED", docNo + " has items already returned or transferred; it cannot be voided");
        }
        voidReason = reason;
        voidJournalId = reversal;
        status = Status.VOIDED;
    }

    void cancelDraft(String reason) {
        require(Status.DRAFT);
        voidReason = reason;
        status = Status.CANCELLED;
    }

    /** An item left this accountability (returned, transferred or disposed); when all have, it is closed. */
    void release(long assetId, LocalDate on, String doc) {
        var line = lines.stream().filter(l -> l.getAssetId() == assetId && l.getReleasedOn() == null).findFirst()
                .orElseThrow(() -> new Errors.Conflict("NOT_ON_ACCOUNTABILITY", "The asset is not held on " + docNo));
        line.released(on, doc);
        if (lines.stream().allMatch(l -> l.getReleasedOn() != null)) {
            status = Status.CLOSED;
        }
    }

    /** An ICS of low- or high-valued items (C2022-004 §4.8, 4.14), and why an item of the same nature is issued again early (§4.10). */
    void classified(String valueClass, String reissueJustification) {
        this.valueClass = valueClass;
        this.reissueJustification = reissueJustification;
    }

    /** The low-valued item's useful life ended: the ICS no longer holds it; when nothing is left, the ICS is cancelled (closed). */
    void lifeEnded(long assetId, LocalDate on) {
        var line = lines.stream().filter(l -> l.getAssetId() == assetId && l.getReleasedOn() == null).findFirst()
                .orElseThrow(() -> new Errors.Conflict("NOT_ON_ACCOUNTABILITY", "The asset is not held on " + docNo));
        line.lifeEnded(on);
        if (lines.stream().allMatch(l -> l.getReleasedOn() != null)) {
            status = Status.CLOSED;
        }
    }

    String getValueClass() {
        return valueClass;
    }

    String getReissueJustification() {
        return reissueJustification;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("ACCOUNTABILITY_STATUS", (docNo == null ? "The draft" : docNo) + " is " + status + ", expected " + s);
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

    long getEmployeeId() {
        return employeeId;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getFundCode() {
        return fundCode;
    }

    LocalDate getIssueDate() {
        return issueDate;
    }

    String getRemarks() {
        return remarks;
    }

    Status getStatus() {
        return status;
    }

    String getReceivedByName() {
        return receivedByName;
    }

    LocalDate getReceivedAt() {
        return receivedAt;
    }

    UUID getJournalId() {
        return journalId;
    }

    String getVoidReason() {
        return voidReason;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    List<AccountabilityLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "accountability_line", schema = "fa")
class AccountabilityLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "released_on")
    private LocalDate releasedOn;
    @Column(name = "released_by_doc", length = 60)
    private String releasedByDoc;
    @Column(name = "expensed_here", nullable = false)
    private boolean expensedHere;
    @Column(name = "life_ended_on")
    private LocalDate lifeEndedOn;

    protected AccountabilityLine() {
    }

    void expensedHere() {
        expensedHere = true;
    }

    boolean isExpensedHere() {
        return expensedHere;
    }

    AccountabilityLine(long assetId) {
        this.assetId = assetId;
    }

    void released(LocalDate on, String doc) {
        releasedOn = on;
        releasedByDoc = doc;
    }

    void lifeEnded(LocalDate on) {
        releasedOn = on;
        releasedByDoc = "END OF USEFUL LIFE";
        lifeEndedOn = on;
    }

    LocalDate getLifeEndedOn() {
        return lifeEndedOn;
    }

    long getAssetId() {
        return assetId;
    }

    LocalDate getReleasedOn() {
        return releasedOn;
    }

    String getReleasedByDoc() {
        return releasedByDoc;
    }
}

/** A transfer of property to another employee or office, or its return to storage (PTR/ITR, RRP/RRSP). */
@Entity
@Table(name = "property_transfer", schema = "fa")
class PropertyTransfer extends BaseEntity {

    enum Type { TRANSFER, RETURN }

    enum Status { DRAFT, PENDING, APPROVED, REJECTED, CANCELLED }

    @Enumerated(EnumType.STRING)
    @Column(name = "transfer_type", nullable = false, updatable = false, length = 8)
    private Type type;
    @Column(name = "doc_no", length = 60)
    private String docNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "from_employee_id", nullable = false, updatable = false)
    private long fromEmployeeId;
    @Column(name = "to_employee_id", updatable = false)
    private Long toEmployeeId;
    @Column(name = "to_org_unit_id", updatable = false)
    private Long toOrgUnitId;
    @Column(name = "transfer_date", nullable = false)
    private LocalDate transferDate;
    @Column(name = "reason", nullable = false, length = 1000)
    private String reason;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.DRAFT;
    @Column(name = "new_accountability_id")
    private Long newAccountabilityId;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "transfer_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<TransferLine> lines = new ArrayList<>();

    protected PropertyTransfer() {
    }

    PropertyTransfer(Type type, long fromEmployeeId, Long toEmployeeId, Long toOrgUnitId, LocalDate date, String reason, List<TransferLine> lines,
            long preparedBy, Instant now) {
        this.type = type;
        this.fromEmployeeId = fromEmployeeId;
        this.toEmployeeId = toEmployeeId;
        this.toOrgUnitId = toOrgUnitId;
        this.transferDate = date;
        this.reason = reason;
        this.lines.addAll(lines);
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void submitted(String no, UUID allocation) {
        require(Status.DRAFT);
        if (docNo == null) {
            docNo = no;
            numberAllocationId = allocation;
        }
        status = Status.PENDING;
    }

    void decided(Status outcome, Long by, Instant now, String reason) {
        require(Status.PENDING);
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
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

    void applied(Long newAccountability, UUID journal) {
        newAccountabilityId = newAccountability;
        journalId = journal;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("TRANSFER_STATUS", (docNo == null ? "The draft" : docNo) + " is " + status + ", expected " + s);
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

    long getFromEmployeeId() {
        return fromEmployeeId;
    }

    Long getToEmployeeId() {
        return toEmployeeId;
    }

    Long getToOrgUnitId() {
        return toOrgUnitId;
    }

    LocalDate getTransferDate() {
        return transferDate;
    }

    String getReason() {
        return reason;
    }

    Status getStatus() {
        return status;
    }

    Long getNewAccountabilityId() {
        return newAccountabilityId;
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

    List<TransferLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "property_transfer_line", schema = "fa")
class TransferLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "condition", length = 200)
    private String condition;

    protected TransferLine() {
    }

    TransferLine(long assetId, String condition) {
        this.assetId = assetId;
        this.condition = condition;
    }

    long getAssetId() {
        return assetId;
    }

    String getCondition() {
        return condition;
    }
}

/** A monthly depreciation run, posted once approved (MP-10.3-02). */
@Entity
@Table(name = "depreciation_run", schema = "fa")
class DepreciationRun extends BaseEntity {

    enum Status { DRAFT, PENDING, POSTED, REJECTED, CANCELLED }

    @Column(name = "period_end", nullable = false, updatable = false)
    private LocalDate periodEnd;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.DRAFT;
    @Column(name = "total_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalAmount = BigDecimal.ZERO;
    @Column(name = "policy_version_id", updatable = false)
    private UUID policyVersionId;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "run_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<DepreciationLine> lines = new ArrayList<>();

    protected DepreciationRun() {
    }

    DepreciationRun(LocalDate periodEnd, UUID policyVersionId, List<DepreciationLine> lines, long preparedBy, Instant now) {
        this.periodEnd = periodEnd;
        this.policyVersionId = policyVersionId;
        this.lines.addAll(lines);
        this.totalAmount = lines.stream().map(DepreciationLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void submitted() {
        require(Status.DRAFT);
        status = Status.PENDING;
    }

    void decided(Status outcome, Long by, Instant now, String reason, UUID journal) {
        require(Status.PENDING);
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
        journalId = journal;
    }

    void returned(String reason) {
        require(Status.PENDING);
        status = Status.DRAFT;
        decisionReason = "Returned: " + reason;
    }

    void cancelled() {
        require(Status.DRAFT);
        status = Status.CANCELLED;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("RUN_STATUS", "The depreciation run for " + periodEnd + " is " + status + ", expected " + s);
        }
    }

    LocalDate getPeriodEnd() {
        return periodEnd;
    }

    Status getStatus() {
        return status;
    }

    BigDecimal getTotalAmount() {
        return totalAmount;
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

    List<DepreciationLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "depreciation_line", schema = "fa")
class DepreciationLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "months", nullable = false, updatable = false)
    private int months;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "accumulated_after", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal accumulatedAfter;

    protected DepreciationLine() {
    }

    DepreciationLine(long assetId, int months, BigDecimal amount, BigDecimal accumulatedAfter) {
        this.assetId = assetId;
        this.months = months;
        this.amount = amount;
        this.accumulatedAfter = accumulatedAfter;
    }

    long getAssetId() {
        return assetId;
    }

    int getMonths() {
        return months;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getAccumulatedAfter() {
        return accumulatedAfter;
    }
}

/** Disposal of property by an approved mode (TOR 22.7.1). */
@Entity
@Table(name = "disposal", schema = "fa")
class Disposal extends BaseEntity {

    enum Status { DRAFT, PENDING, APPROVED, REJECTED, CANCELLED }

    @Column(name = "doc_no", length = 60)
    private String docNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "mode", nullable = false, updatable = false, length = 30)
    private String mode;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "disposal_date", nullable = false)
    private LocalDate disposalDate;
    @Column(name = "reason", nullable = false, length = 1000)
    private String reason;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.DRAFT;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "mode_version_id", updatable = false)
    private UUID modeVersionId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "disposal_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<DisposalLine> lines = new ArrayList<>();

    protected Disposal() {
    }

    Disposal(String mode, UUID modeVersionId, String fundCode, LocalDate date, String reason, List<DisposalLine> lines, long preparedBy, Instant now) {
        this.mode = mode;
        this.modeVersionId = modeVersionId;
        this.fundCode = fundCode;
        this.disposalDate = date;
        this.reason = reason;
        this.lines.addAll(lines);
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void submitted(String no, UUID allocation) {
        require(Status.DRAFT);
        if (docNo == null) {
            docNo = no;
            numberAllocationId = allocation;
        }
        status = Status.PENDING;
    }

    void decided(Status outcome, Long by, Instant now, String reason, UUID journal) {
        require(Status.PENDING);
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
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
            throw new Errors.Conflict("DISPOSAL_STATUS", (docNo == null ? "The draft" : docNo) + " is " + status + ", expected " + s);
        }
    }

    String getDocNo() {
        return docNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    String getMode() {
        return mode;
    }

    String getFundCode() {
        return fundCode;
    }

    LocalDate getDisposalDate() {
        return disposalDate;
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

    long getPreparedBy() {
        return preparedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    List<DisposalLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "disposal_line", schema = "fa")
class DisposalLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "proceeds", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal proceeds;
    @Column(name = "cost", precision = 19, scale = 4)
    private BigDecimal cost;
    @Column(name = "accumulated", precision = 19, scale = 4)
    private BigDecimal accumulated;
    @Column(name = "gain_loss", precision = 19, scale = 4)
    private BigDecimal gainLoss;

    protected DisposalLine() {
    }

    DisposalLine(long assetId, BigDecimal proceeds) {
        this.assetId = assetId;
        this.proceeds = proceeds;
    }

    void valued(BigDecimal cost, BigDecimal accumulated, BigDecimal gainLoss) {
        this.cost = cost;
        this.accumulated = accumulated;
        this.gainLoss = gainLoss;
    }

    long getAssetId() {
        return assetId;
    }

    BigDecimal getProceeds() {
        return proceeds;
    }

    BigDecimal getCost() {
        return cost;
    }

    BigDecimal getAccumulated() {
        return accumulated;
    }

    BigDecimal getGainLoss() {
        return gainLoss;
    }
}

interface AssetClassRepository extends JpaRepository<AssetClass, Long> {
    Optional<AssetClass> findByPublicId(UUID id);

    Optional<AssetClass> findByCode(String code);

    List<AssetClass> findAllByOrderByCodeAsc();
}

interface AssetRepository extends JpaRepository<Asset, Long> {
    Optional<Asset> findByPublicId(UUID id);

    Optional<Asset> findByPropertyNo(String propertyNo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Asset a where a.publicId in :ids")
    List<Asset> lockByPublicIds(@Param("ids") List<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Asset a where a.id in :ids")
    List<Asset> lockByIds(@Param("ids") List<Long> ids);

    @Query("select coalesce(count(a), 0) from Asset a where a.iarLineId = :line and a.status <> ph.gov.pcso.fas.fixedassets.internal.Asset.Status.REJECTED")
    long countByIarLine(@Param("line") long iarLineId);

    @Query("select coalesce(sum(a.acquisitionCost), 0) from Asset a where a.iarLineId = :line and a.status <> ph.gov.pcso.fas.fixedassets.internal.Asset.Status.REJECTED")
    BigDecimal costByIarLine(@Param("line") long iarLineId);

    @Query("""
            select a from Asset a where a.status not in (ph.gov.pcso.fas.fixedassets.internal.Asset.Status.PENDING,
              ph.gov.pcso.fas.fixedassets.internal.Asset.Status.REJECTED) order by a.propertyNo""")
    List<Asset> register();

    List<Asset> findByCustodianIdOrderByPropertyNoAsc(long custodianId);

    List<Asset> findByStatusOrderByPropertyNoAsc(Asset.Status status);
}

interface AssetEventRepository extends JpaRepository<AssetEvent, Long> {
    @Query("select e from AssetEvent e where e.assetId = :asset order by e.eventDate, e.id")
    List<AssetEvent> card(@Param("asset") long assetId);

    @Query("select e from AssetEvent e where e.custodianId = :emp and e.eventDate <= :asOf order by e.eventDate, e.id")
    List<AssetEvent> byCustodian(@Param("emp") long employeeId, @Param("asOf") LocalDate asOf);

    /** Each asset's last movement: any event except the monthly depreciation and detail edits. */
    @Query("select e.assetId, max(e.eventDate) from AssetEvent e where e.eventType not in ('DEPRECIATED', 'UPDATED') group by e.assetId")
    List<Object[]> lastMovements();
}

interface AccountabilityRepository extends JpaRepository<Accountability, Long> {
    Optional<Accountability> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Accountability a where a.publicId = :id")
    Optional<Accountability> lockByPublicId(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Accountability a where a.id = :id")
    Optional<Accountability> lockById(@Param("id") long id);

    @Query("select a from Accountability a where (:type is null or a.type = :type) and (:status is null or a.status = :status) order by a.createdAt desc")
    List<Accountability> search(@Param("type") Accountability.Type type, @Param("status") Accountability.Status status);

    List<Accountability> findByEmployeeIdOrderByIssueDateAsc(long employeeId);

    @Query("""
            select count(a) > 0 from Accountability a join a.lines l where l.assetId = :asset
              and a.status = ph.gov.pcso.fas.fixedassets.internal.Accountability.Status.DRAFT and a.id <> :self""")
    boolean inDraft(@Param("asset") long assetId, @Param("self") long self);
}

interface PropertyTransferRepository extends JpaRepository<PropertyTransfer, Long> {
    Optional<PropertyTransfer> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from PropertyTransfer t where t.publicId = :id")
    Optional<PropertyTransfer> lockByPublicId(@Param("id") UUID id);

    @Query("select t from PropertyTransfer t where (:status is null or t.status = :status) order by t.createdAt desc")
    List<PropertyTransfer> search(@Param("status") PropertyTransfer.Status status);

    @Query("""
            select count(t) > 0 from PropertyTransfer t join t.lines l where l.assetId = :asset
              and t.status in (ph.gov.pcso.fas.fixedassets.internal.PropertyTransfer.Status.DRAFT,
                               ph.gov.pcso.fas.fixedassets.internal.PropertyTransfer.Status.PENDING) and t.id <> :self""")
    boolean inProgress(@Param("asset") long assetId, @Param("self") long self);
}

interface DepreciationRunRepository extends JpaRepository<DepreciationRun, Long> {
    Optional<DepreciationRun> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from DepreciationRun r where r.publicId = :id")
    Optional<DepreciationRun> lockByPublicId(@Param("id") UUID id);

    List<DepreciationRun> findAllByOrderByPeriodEndDesc();

    @Query("""
            select count(r) > 0 from DepreciationRun r where r.status in (ph.gov.pcso.fas.fixedassets.internal.DepreciationRun.Status.DRAFT,
              ph.gov.pcso.fas.fixedassets.internal.DepreciationRun.Status.PENDING)""")
    boolean anyOpen();

    boolean existsByPeriodEndAndStatus(LocalDate periodEnd, DepreciationRun.Status status);
}

interface DisposalRepository extends JpaRepository<Disposal, Long> {
    Optional<Disposal> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Disposal d where d.publicId = :id")
    Optional<Disposal> lockByPublicId(@Param("id") UUID id);

    @Query("select d from Disposal d where (:status is null or d.status = :status) order by d.createdAt desc")
    List<Disposal> search(@Param("status") Disposal.Status status);

    @Query("""
            select count(d) > 0 from Disposal d join d.lines l where l.assetId = :asset
              and d.status in (ph.gov.pcso.fas.fixedassets.internal.Disposal.Status.DRAFT,
                               ph.gov.pcso.fas.fixedassets.internal.Disposal.Status.PENDING) and d.id <> :self""")
    boolean inProgress(@Param("asset") long assetId, @Param("self") long self);
}
