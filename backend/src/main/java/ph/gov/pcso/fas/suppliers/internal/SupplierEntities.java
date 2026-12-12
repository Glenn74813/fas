package ph.gov.pcso.fas.suppliers.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Supplier master entities (sup schema, V2_2). */
final class SupplierEntities {
    private SupplierEntities() {
    }
}

@Entity
@Table(name = "supplier", schema = "sup")
class Supplier extends BaseEntity {

    enum Status { ACTIVE, ON_HOLD, BLOCKED, INACTIVE }

    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 300)
    private String name;

    @Column(name = "trade_name", length = 300)
    private String tradeName;

    @Column(name = "supplier_type", nullable = false, length = 20)
    private String supplierType;

    @Column(name = "tin", length = 20)
    private String tin;

    @Column(name = "vat_status", nullable = false, length = 10)
    private String vatStatus;

    @Column(name = "address", length = 500)
    private String address;

    @Column(name = "email", length = 254)
    private String email;

    @Column(name = "phone", length = 40)
    private String phone;

    @Column(name = "contact_person", length = 200)
    private String contactPerson;

    @Column(name = "fax", length = 40)
    private String fax;

    @Column(name = "payment_terms_days")
    private Integer paymentTermsDays;

    @Column(name = "account_group", nullable = false, length = 10)
    private String accountGroup;

    @Column(name = "tax_category", length = 30)
    private String taxCategory;

    @Column(name = "reconciliation_account", length = 50)
    private String reconciliationAccount;

    @Column(name = "philgeps_no", length = 40)
    private String philgepsNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.ACTIVE;

    @Column(name = "status_reason", length = 1000)
    private String statusReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    @Column(name = "updated_at")
    private Instant updatedAt;

    protected Supplier() {
    }

    Supplier(String code, Instant now, Long by) {
        this.code = code;
        this.createdAt = now;
        this.createdBy = by;
    }

    void details(SupplierService.Details d, Instant now) {
        this.name = d.name();
        this.tradeName = d.tradeName();
        this.supplierType = d.supplierType();
        this.tin = d.tin();
        this.vatStatus = d.vatStatus();
        this.address = d.address();
        this.email = d.email();
        this.phone = d.phone();
        this.philgepsNo = d.philgepsNo();
        this.contactPerson = d.contactPerson();
        this.fax = d.fax();
        this.paymentTermsDays = d.paymentTermsDays();
        this.accountGroup = d.accountGroup();
        this.taxCategory = d.taxCategory();
        this.reconciliationAccount = d.reconciliationAccount();
        this.updatedAt = now;
    }

    void status(Status next, String reason, Instant now) {
        if (next == status) {
            throw new Errors.Conflict("SUPPLIER_STATUS", "Supplier is already " + status);
        }
        status = next;
        statusReason = reason;
        updatedAt = now;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getTradeName() {
        return tradeName;
    }

    String getSupplierType() {
        return supplierType;
    }

    String getTin() {
        return tin;
    }

    String getVatStatus() {
        return vatStatus;
    }

    String getAddress() {
        return address;
    }

    String getEmail() {
        return email;
    }

    String getPhone() {
        return phone;
    }

    String getPhilgepsNo() {
        return philgepsNo;
    }

    String getContactPerson() {
        return contactPerson;
    }

    String getFax() {
        return fax;
    }

    Integer getPaymentTermsDays() {
        return paymentTermsDays;
    }

    String getAccountGroup() {
        return accountGroup;
    }

    String getTaxCategory() {
        return taxCategory;
    }

    String getReconciliationAccount() {
        return reconciliationAccount;
    }

    Status getStatus() {
        return status;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    /** Applies a status that came into force (a future-dated change on its date); false if it already has it. */
    boolean statusIfChanged(Status next, String reason, Instant now) {
        if (next == status) {
            return false;
        }
        status(next, reason, now);
        return true;
    }

    String getStatusReason() {
        return statusReason;
    }
}

@Entity
@Table(name = "supplier_bank_account", schema = "sup")
class SupplierBankAccount extends BaseEntity {

    @Column(name = "supplier_id", nullable = false, updatable = false)
    private long supplierId;

    @Column(name = "bank_name", nullable = false, updatable = false, length = 200)
    private String bankName;

    @Column(name = "branch", updatable = false, length = 200)
    private String branch;

    @Column(name = "account_name", nullable = false, updatable = false, length = 300)
    private String accountName;

    @Column(name = "account_number", nullable = false, updatable = false, length = 40)
    private String accountNumber;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SupplierBankAccount() {
    }

    SupplierBankAccount(long supplierId, String bankName, String branch, String accountName, String accountNumber, Instant now) {
        this.supplierId = supplierId;
        this.bankName = bankName;
        this.branch = branch;
        this.accountName = accountName;
        this.accountNumber = accountNumber;
        this.createdAt = now;
    }

    void deactivate() {
        active = false;
    }

    long getSupplierId() {
        return supplierId;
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

    boolean isActive() {
        return active;
    }
}

@Entity
@Table(name = "supplier_change", schema = "sup")
class SupplierChange extends BaseEntity {

    enum Kind { CREATE, DETAILS, BANK_ACCOUNT, STATUS }

    enum Status { PENDING_APPROVAL, APPLIED, REJECTED, WITHDRAWN }

    @Column(name = "supplier_code", nullable = false, updatable = false, length = 30)
    private String supplierCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_type", nullable = false, updatable = false, length = 15)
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

    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @Column(name = "effective_from", updatable = false)
    private java.time.LocalDate effectiveFrom;

    @Column(name = "correction", nullable = false, updatable = false)
    private boolean correction;

    @Column(name = "before_json", updatable = false)
    private String beforeJson;

    @Column(name = "number_allocation_id", updatable = false)
    private UUID numberAllocationId;

    protected SupplierChange() {
    }

    SupplierChange(String supplierCode, Kind kind, String payloadJson, String reason, long by, Instant now) {
        this.supplierCode = supplierCode;
        this.kind = kind;
        this.payloadJson = payloadJson;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    /** When the change takes effect, whether it is a correction, the values it replaces and the number its code took. */
    SupplierChange dated(java.time.LocalDate effectiveFrom, boolean correction, String beforeJson, UUID numberAllocationId) {
        this.effectiveFrom = effectiveFrom;
        this.correction = correction;
        this.beforeJson = beforeJson;
        this.numberAllocationId = numberAllocationId;
        return this;
    }

    java.time.LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    boolean isCorrection() {
        return correction;
    }

    String getBeforeJson() {
        return beforeJson;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    void decide(Status outcome, Long by, Instant now, String reason) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("CHANGE_STATUS", "Change is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
    }

    String getSupplierCode() {
        return supplierCode;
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

    long getRequestedBy() {
        return requestedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }
}

interface SupplierRepository extends JpaRepository<Supplier, Long> {
    Optional<Supplier> findByPublicId(UUID id);

    Optional<Supplier> findByCode(String code);

    Optional<Supplier> findByTin(String tin);

    List<Supplier> findByTinStartingWith(String prefix);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Supplier s where s.code = :code")
    Optional<Supplier> lockByCode(@Param("code") String code);

    @Query("""
            select s from Supplier s
            where (:status is null or s.status = :status)
              and (:text is null or lower(s.name) like :text or lower(s.code) like :text or s.tin like :text
                   or lower(s.tradeName) like :text)
            order by s.name
            """)
    List<Supplier> search(@Param("status") Supplier.Status status, @Param("text") String text,
            org.springframework.data.domain.Pageable page);
}

interface SupplierBankAccountRepository extends JpaRepository<SupplierBankAccount, Long> {
    List<SupplierBankAccount> findBySupplierIdOrderByIdAsc(long supplierId);

    Optional<SupplierBankAccount> findByPublicId(UUID id);
}

interface SupplierChangeRepository extends JpaRepository<SupplierChange, Long> {
    Optional<SupplierChange> findByPublicId(UUID id);

    boolean existsBySupplierCodeAndStatus(String code, SupplierChange.Status status);

    List<SupplierChange> findByStatusOrderByRequestedAtAsc(SupplierChange.Status status);

    List<SupplierChange> findBySupplierCodeOrderByRequestedAtDesc(String code);
}
