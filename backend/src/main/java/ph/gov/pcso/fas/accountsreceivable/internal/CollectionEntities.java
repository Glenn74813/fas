package ph.gov.pcso.fas.accountsreceivable.internal;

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

/** A fee charged to an agent by request, posted after approval (TOR 25.1.11). */
@Entity
@Table(name = "fee_charge", schema = "ar")
class FeeCharge extends BaseEntity {
    @Column(name = "agent_id", nullable = false, updatable = false)
    private long agentId;
    @Column(name = "rule_code", nullable = false, updatable = false, length = 30)
    private String ruleCode;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "category", nullable = false, updatable = false, length = 30)
    private String category;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "charge_date", nullable = false, updatable = false)
    private LocalDate chargeDate;
    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;
    @Column(name = "rule_version", nullable = false, updatable = false)
    private UUID ruleVersion;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "PENDING";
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

    protected FeeCharge() {
    }

    FeeCharge(long agentId, String ruleCode, String fundCode, String category, BigDecimal amount, LocalDate chargeDate, String reason,
            UUID ruleVersion, long requestedBy, Instant now) {
        this.agentId = agentId;
        this.ruleCode = ruleCode;
        this.fundCode = fundCode;
        this.category = category;
        this.amount = amount;
        this.chargeDate = chargeDate;
        this.reason = reason;
        this.ruleVersion = ruleVersion;
        this.requestedBy = requestedBy;
        this.requestedAt = now;
    }

    void decide(String newStatus, Long by, Instant now, UUID journal) {
        if (!"PENDING".equals(status)) {
            throw new Errors.Conflict("FEE_DECIDED", "This fee is already " + status);
        }
        status = newStatus;
        decidedBy = by;
        decidedAt = now;
        journalId = journal;
    }

    long getAgentId() {
        return agentId;
    }

    String getRuleCode() {
        return ruleCode;
    }

    String getFundCode() {
        return fundCode;
    }

    String getCategory() {
        return category;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getChargeDate() {
        return chargeDate;
    }

    String getReason() {
        return reason;
    }

    String getStatus() {
        return status;
    }

    UUID getJournalId() {
        return journalId;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }
}

interface FeeChargeRepository extends JpaRepository<FeeCharge, Long> {
    Optional<FeeCharge> findByPublicId(UUID id);

    List<FeeCharge> findAllByOrderByRequestedAtDesc();
}

/** An officer or employee who owes PCSO (TOR 25.4). */
@Entity
@Table(name = "employee", schema = "ar")
class Employee extends BaseEntity {
    @Column(name = "employee_no", nullable = false, updatable = false, length = 30)
    private String employeeNo;
    @Column(name = "name", nullable = false, length = 300)
    private String name;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "position", length = 200)
    private String position;
    @Column(name = "email", length = 200)
    private String email;
    @Column(name = "payee_supplier_id")
    private Long payeeSupplierId;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "ACTIVE";
    @Column(name = "employment_type", nullable = false, length = 20)
    private String employmentType = "PLANTILLA";
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Employee() {
    }

    Employee(String employeeNo, Instant now) {
        this.employeeNo = employeeNo;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @jakarta.persistence.Column(name = "fas_user_id")
    private Long fasUserId;

    void linkUser(Long userId) {
        this.fasUserId = userId;
    }

    Long getFasUserId() {
        return fasUserId;
    }

    void update(String name, long orgUnitId, String position, String email, Long payeeSupplierId, boolean active, String employmentType, Instant now) {
        this.name = name;
        this.employmentType = employmentType;
        this.orgUnitId = orgUnitId;
        this.position = position;
        this.email = email;
        this.payeeSupplierId = payeeSupplierId;
        this.status = active ? "ACTIVE" : "INACTIVE";
        this.updatedAt = now;
    }

    boolean active() {
        return "ACTIVE".equals(status);
    }

    String getEmployeeNo() {
        return employeeNo;
    }

    /** PLANTILLA, CONTRACT_OF_SERVICE or JOB_ORDER. */
    String getEmploymentType() {
        return employmentType;
    }

    String getName() {
        return name;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getPosition() {
        return position;
    }

    String getEmail() {
        return email;
    }

    Long getPayeeSupplierId() {
        return payeeSupplierId;
    }
}

interface EmployeeRepository extends JpaRepository<Employee, Long> {
    Optional<Employee> findByPublicId(UUID id);

    Optional<Employee> findByEmployeeNo(String no);

    Optional<Employee> findByFasUserId(Long userId);

    List<Employee> findAllByOrderByEmployeeNoAsc();
}

/** A cash advance to an officer or employee (TOR 25.4.1), paid through a disbursement voucher. */
@Entity
@Table(name = "cash_advance", schema = "ar")
class CashAdvance extends BaseEntity {
    @Column(name = "ca_no", nullable = false, updatable = false, length = 60)
    private String caNo;
    @Column(name = "number_allocation_id", nullable = false, updatable = false)
    private UUID numberAllocationId;
    @Column(name = "employee_id", nullable = false, updatable = false)
    private long employeeId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "purpose", nullable = false, updatable = false, length = 1000)
    private String purpose;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "ca_date", nullable = false, updatable = false)
    private LocalDate caDate;
    @Column(name = "liquidation_due", nullable = false, updatable = false)
    private LocalDate liquidationDue;
    @Column(name = "advance_account", nullable = false, updatable = false, length = 50)
    private String advanceAccount;
    @Column(name = "dv_id", nullable = false, updatable = false)
    private UUID dvId;
    @Column(name = "status", nullable = false, length = 12)
    private String status = "UNPAID";
    @Column(name = "liquidated_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal liquidatedAmount = BigDecimal.ZERO;
    @Column(name = "refunded_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal refundedAmount = BigDecimal.ZERO;
    @Column(name = "granted_on")
    private LocalDate grantedOn;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CashAdvance() {
    }

    CashAdvance(String caNo, UUID numberAllocationId, long employeeId, String fundCode, long orgUnitId, String purpose, BigDecimal amount,
            LocalDate caDate, LocalDate liquidationDue, String advanceAccount, UUID dvId, long createdBy, Instant now) {
        this.caNo = caNo;
        this.numberAllocationId = numberAllocationId;
        this.employeeId = employeeId;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.purpose = purpose;
        this.amount = amount;
        this.caDate = caDate;
        this.liquidationDue = liquidationDue;
        this.advanceAccount = advanceAccount;
        this.dvId = dvId;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    void granted(LocalDate on) {
        if ("UNPAID".equals(status)) {
            status = "OUTSTANDING";
            grantedOn = on;
        }
    }

    void voucherWithdrawn() {
        if ("UNPAID".equals(status)) {
            status = "CANCELLED";
        }
    }

    /** What the employee has still to account for. */
    BigDecimal unliquidated() {
        return amount.subtract(liquidatedAmount).subtract(refundedAmount);
    }

    void settled(BigDecimal expenses, BigDecimal refund) {
        if (!"OUTSTANDING".equals(status)) {
            throw new Errors.RuleViolation("ADVANCE_NOT_OUTSTANDING", "Cash advance " + caNo + " is " + status);
        }
        if (expenses.add(refund).compareTo(unliquidated()) > 0) {
            throw new Errors.RuleViolation("LIQUIDATION_EXCEEDS_ADVANCE", "Expenses and refund exceed the unliquidated "
                    + unliquidated().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + " of " + caNo);
        }
        liquidatedAmount = liquidatedAmount.add(expenses);
        refundedAmount = refundedAmount.add(refund);
        if (unliquidated().signum() == 0) {
            status = "LIQUIDATED";
        }
    }

    String getCaNo() {
        return caNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getEmployeeId() {
        return employeeId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getPurpose() {
        return purpose;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getCaDate() {
        return caDate;
    }

    LocalDate getLiquidationDue() {
        return liquidationDue;
    }

    String getAdvanceAccount() {
        return advanceAccount;
    }

    UUID getDvId() {
        return dvId;
    }

    String getStatus() {
        return status;
    }

    BigDecimal getLiquidatedAmount() {
        return liquidatedAmount;
    }

    BigDecimal getRefundedAmount() {
        return refundedAmount;
    }

    LocalDate getGrantedOn() {
        return grantedOn;
    }
}

interface CashAdvanceRepository extends JpaRepository<CashAdvance, Long> {
    Optional<CashAdvance> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CashAdvance c where c.id = :id")
    Optional<CashAdvance> lockById(@Param("id") long id);

    List<CashAdvance> findByDvId(UUID dvId);

    List<CashAdvance> findByEmployeeIdOrderByCaDateAsc(long employeeId);

    @Query("select c from CashAdvance c where c.status = 'OUTSTANDING' order by c.liquidationDue, c.id")
    List<CashAdvance> outstanding();

    List<CashAdvance> findAllByOrderByCreatedAtDesc();
}

/** A liquidation of a cash advance, posted after approval (TOR 25.4.1). */
@Entity
@Table(name = "liquidation", schema = "ar")
class Liquidation extends BaseEntity {
    @Column(name = "cash_advance_id", nullable = false, updatable = false)
    private long cashAdvanceId;
    @Column(name = "liquidation_date", nullable = false, updatable = false)
    private LocalDate liquidationDate;
    @Column(name = "refund_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal refundAmount;
    @Column(name = "refund_reference", updatable = false, length = 60)
    private String refundReference;
    @Column(name = "budget_acknowledgement", updatable = false, length = 1000)
    private String budgetAcknowledgement;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "PENDING";
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "submitted_by", nullable = false, updatable = false)
    private long submittedBy;
    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "liquidation_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<LiquidationLine> lines = new ArrayList<>();

    protected Liquidation() {
    }

    Liquidation(long cashAdvanceId, LocalDate liquidationDate, BigDecimal refundAmount, String refundReference, String budgetAcknowledgement,
            List<LiquidationLine> lines, long submittedBy, Instant now) {
        this.cashAdvanceId = cashAdvanceId;
        this.liquidationDate = liquidationDate;
        this.refundAmount = refundAmount;
        this.refundReference = refundReference;
        this.budgetAcknowledgement = budgetAcknowledgement;
        this.lines.addAll(lines);
        this.submittedBy = submittedBy;
        this.submittedAt = now;
    }

    BigDecimal expenses() {
        return lines.stream().map(LiquidationLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void decide(String newStatus, Long by, Instant now, UUID journal) {
        if (!"PENDING".equals(status)) {
            throw new Errors.Conflict("LIQUIDATION_DECIDED", "This liquidation is already " + status);
        }
        status = newStatus;
        decidedBy = by;
        decidedAt = now;
        journalId = journal;
    }

    long getCashAdvanceId() {
        return cashAdvanceId;
    }

    LocalDate getLiquidationDate() {
        return liquidationDate;
    }

    BigDecimal getRefundAmount() {
        return refundAmount;
    }

    String getRefundReference() {
        return refundReference;
    }

    String getBudgetAcknowledgement() {
        return budgetAcknowledgement;
    }

    String getStatus() {
        return status;
    }

    UUID getJournalId() {
        return journalId;
    }

    long getSubmittedBy() {
        return submittedBy;
    }

    Instant getSubmittedAt() {
        return submittedAt;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    List<LiquidationLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "liquidation_line", schema = "ar")
class LiquidationLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;
    @Column(name = "description", updatable = false, length = 500)
    private String description;
    @Column(name = "document_ref", updatable = false, length = 100)
    private String documentRef;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "budget_line_id")
    private UUID budgetLineId;

    protected LiquidationLine() {
    }

    LiquidationLine(int lineNo, String accountCode, String description, String documentRef, BigDecimal amount) {
        this.lineNo = lineNo;
        this.accountCode = accountCode;
        this.description = description;
        this.documentRef = documentRef;
        this.amount = amount;
    }

    void charged(UUID budgetLine) {
        this.budgetLineId = budgetLine;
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

    String getDocumentRef() {
        return documentRef;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

interface LiquidationRepository extends JpaRepository<Liquidation, Long> {
    Optional<Liquidation> findByPublicId(UUID id);

    List<Liquidation> findByCashAdvanceIdOrderBySubmittedAtAsc(long cashAdvanceId);

    boolean existsByCashAdvanceIdAndStatus(long cashAdvanceId, String status);
}

/** A batch of dunning or demand letters, released together after approval (TOR 25.1.18). */
@Entity
@Table(name = "letter_batch", schema = "ar")
class LetterBatch extends BaseEntity {
    @Column(name = "kind", nullable = false, updatable = false, length = 8)
    private String kind;
    @Column(name = "debtor_type", nullable = false, updatable = false, length = 8)
    private String debtorType;
    @Column(name = "as_of", nullable = false, updatable = false)
    private LocalDate asOf;
    @Column(name = "criteria", updatable = false, length = 2000)
    private String criteria;
    @Column(name = "template_version", nullable = false, updatable = false)
    private UUID templateVersion;
    @Column(name = "status", nullable = false, length = 16)
    private String status = "DRAFT";
    /** Empty for a batch the weekly dunning job drafted ({@link #generatedBy} SCHEDULE). */
    @Column(name = "created_by", updatable = false)
    private Long createdBy;
    @Column(name = "generated_by", updatable = false, length = 30)
    private String generatedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;

    protected LetterBatch() {
    }

    LetterBatch(String kind, String debtorType, LocalDate asOf, String criteria, UUID templateVersion, Long createdBy, Instant now) {
        this.kind = kind;
        this.debtorType = debtorType;
        this.asOf = asOf;
        this.criteria = criteria;
        this.templateVersion = templateVersion;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    void requireDraft() {
        if (!"DRAFT".equals(status)) {
            throw new Errors.Conflict("BATCH_NOT_DRAFT", "This batch is " + status);
        }
    }

    void submitted() {
        requireDraft();
        status = "PENDING_RELEASE";
    }

    void decided(String newStatus, Long by, Instant now) {
        status = newStatus;
        decidedBy = by;
        decidedAt = now;
    }

    String getKind() {
        return kind;
    }

    String getDebtorType() {
        return debtorType;
    }

    LocalDate getAsOf() {
        return asOf;
    }

    String getCriteria() {
        return criteria;
    }

    String getStatus() {
        return status;
    }

    Long getCreatedBy() {
        return createdBy;
    }

    /** SCHEDULE for a batch the weekly dunning job drafted. */
    LetterBatch scheduled() {
        this.generatedBy = "SCHEDULE";
        return this;
    }

    String getGeneratedBy() {
        return generatedBy;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}

interface LetterBatchRepository extends JpaRepository<LetterBatch, Long> {
    Optional<LetterBatch> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from LetterBatch b where b.publicId = :id")
    Optional<LetterBatch> lockByPublicId(@Param("id") UUID id);

    List<LetterBatch> findAllByOrderByCreatedAtDesc();
}

@Entity
@Table(name = "letter", schema = "ar")
class Letter extends BaseEntity {
    @Column(name = "batch_id", nullable = false, updatable = false)
    private long batchId;
    @Column(name = "letter_no", length = 60)
    private String letterNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "debtor_type", nullable = false, updatable = false, length = 8)
    private String debtorType;
    @Column(name = "debtor_id", nullable = false, updatable = false)
    private long debtorId;
    @Column(name = "debtor_code", nullable = false, updatable = false, length = 30)
    private String debtorCode;
    @Column(name = "debtor_name", nullable = false, updatable = false, length = 300)
    private String debtorName;
    @Column(name = "template_code", nullable = false, updatable = false, length = 30)
    private String templateCode;
    @Column(name = "amount_due", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amountDue;
    @Column(name = "oldest_date", nullable = false, updatable = false)
    private LocalDate oldestDate;
    @Column(name = "days_overdue", nullable = false, updatable = false)
    private int daysOverdue;
    @Column(name = "subject", nullable = false, length = 300)
    private String subject;
    @Column(name = "body", nullable = false, columnDefinition = "NVARCHAR(MAX)")
    private String body;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "DRAFT";
    @Column(name = "released_at")
    private Instant releasedAt;

    protected Letter() {
    }

    Letter(long batchId, String debtorType, long debtorId, String debtorCode, String debtorName, String templateCode, BigDecimal amountDue,
            LocalDate oldestDate, int daysOverdue, String subject, String body) {
        this.batchId = batchId;
        this.debtorType = debtorType;
        this.debtorId = debtorId;
        this.debtorCode = debtorCode;
        this.debtorName = debtorName;
        this.templateCode = templateCode;
        this.amountDue = amountDue;
        this.oldestDate = oldestDate;
        this.daysOverdue = daysOverdue;
        this.subject = subject;
        this.body = body;
    }

    void discard() {
        if (!"DRAFT".equals(status)) {
            throw new Errors.Conflict("LETTER_NOT_DRAFT", "Only a draft letter can be discarded");
        }
        status = "DISCARDED";
    }

    void released(String no, UUID allocation, String subject, String body, Instant now) {
        this.letterNo = no;
        this.numberAllocationId = allocation;
        this.subject = subject;
        this.body = body;
        this.status = "RELEASED";
        this.releasedAt = now;
    }

    long getBatchId() {
        return batchId;
    }

    String getLetterNo() {
        return letterNo;
    }

    String getDebtorType() {
        return debtorType;
    }

    long getDebtorId() {
        return debtorId;
    }

    String getDebtorCode() {
        return debtorCode;
    }

    String getDebtorName() {
        return debtorName;
    }

    String getTemplateCode() {
        return templateCode;
    }

    BigDecimal getAmountDue() {
        return amountDue;
    }

    LocalDate getOldestDate() {
        return oldestDate;
    }

    int getDaysOverdue() {
        return daysOverdue;
    }

    String getSubject() {
        return subject;
    }

    String getBody() {
        return body;
    }

    String getStatus() {
        return status;
    }

    Instant getReleasedAt() {
        return releasedAt;
    }
}

interface LetterRepository extends JpaRepository<Letter, Long> {
    Optional<Letter> findByPublicId(UUID id);

    List<Letter> findByBatchIdOrderByDebtorCodeAsc(long batchId);

    @Query("""
            select count(l) > 0 from Letter l where l.debtorType = :type and l.debtorId = :debtor and l.templateCode = :template
              and l.oldestDate = :oldest and l.status <> 'DISCARDED'""")
    boolean alreadySent(@Param("type") String debtorType, @Param("debtor") long debtorId, @Param("template") String templateCode,
            @Param("oldest") LocalDate oldestDate);

    List<Letter> findByDebtorTypeAndDebtorIdOrderByIdDesc(String debtorType, long debtorId);
}

/** Collection efforts on one debtor (TOR 25.3.1). */
@Entity
@Table(name = "collection_case", schema = "ar")
class CollectionCase extends BaseEntity {
    @Column(name = "debtor_type", nullable = false, updatable = false, length = 8)
    private String debtorType;
    @Column(name = "debtor_id", nullable = false, updatable = false)
    private long debtorId;
    @Column(name = "status", nullable = false, length = 8)
    private String status = "OPEN";
    @Column(name = "opened_by", nullable = false, updatable = false)
    private long openedBy;
    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;
    @Column(name = "closed_at")
    private Instant closedAt;
    @Column(name = "close_reason", length = 1000)
    private String closeReason;

    protected CollectionCase() {
    }

    CollectionCase(String debtorType, long debtorId, long openedBy, Instant now) {
        this.debtorType = debtorType;
        this.debtorId = debtorId;
        this.openedBy = openedBy;
        this.openedAt = now;
    }

    void requireOpen() {
        if ("CLOSED".equals(status)) {
            throw new Errors.Conflict("CASE_CLOSED", "This collection case is closed");
        }
    }

    void endorsedForLegal() {
        requireOpen();
        status = "LEGAL";
    }

    void close(String reason, Instant now) {
        requireOpen();
        status = "CLOSED";
        closeReason = reason;
        closedAt = now;
    }

    String getDebtorType() {
        return debtorType;
    }

    long getDebtorId() {
        return debtorId;
    }

    String getStatus() {
        return status;
    }

    Instant getOpenedAt() {
        return openedAt;
    }

    Instant getClosedAt() {
        return closedAt;
    }

    String getCloseReason() {
        return closeReason;
    }
}

interface CollectionCaseRepository extends JpaRepository<CollectionCase, Long> {
    Optional<CollectionCase> findByPublicId(UUID id);

    @Query("select c from CollectionCase c where c.debtorType = :type and c.debtorId = :debtor and c.status <> 'CLOSED'")
    Optional<CollectionCase> openFor(@Param("type") String debtorType, @Param("debtor") long debtorId);

    List<CollectionCase> findAllByOrderByOpenedAtDesc();
}

@Entity
@Table(name = "collection_action", schema = "ar")
class CollectionAction extends BaseEntity {
    @Column(name = "case_id", nullable = false, updatable = false)
    private long caseId;
    @Column(name = "action_type", nullable = false, updatable = false, length = 20)
    private String actionType;
    @Column(name = "action_date", nullable = false, updatable = false)
    private LocalDate actionDate;
    @Column(name = "notes", nullable = false, updatable = false, length = 2000)
    private String notes;
    @Column(name = "amount", updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "reference", updatable = false, length = 100)
    private String reference;
    @Column(name = "attachment_id")
    private UUID attachmentId;
    @Column(name = "recorded_by", nullable = false, updatable = false)
    private long recordedBy;
    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    protected CollectionAction() {
    }

    CollectionAction(long caseId, String actionType, LocalDate actionDate, String notes, BigDecimal amount, String reference, long recordedBy,
            Instant now) {
        this.caseId = caseId;
        this.actionType = actionType;
        this.actionDate = actionDate;
        this.notes = notes;
        this.amount = amount;
        this.reference = reference;
        this.recordedBy = recordedBy;
        this.recordedAt = now;
    }

    void attached(UUID attachment) {
        if (attachmentId != null) {
            throw new Errors.Conflict("ALREADY_ATTACHED", "This activity already has its supporting document");
        }
        attachmentId = attachment;
    }

    long getCaseId() {
        return caseId;
    }

    String getActionType() {
        return actionType;
    }

    LocalDate getActionDate() {
        return actionDate;
    }

    String getNotes() {
        return notes;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getReference() {
        return reference;
    }

    UUID getAttachmentId() {
        return attachmentId;
    }

    long getRecordedBy() {
        return recordedBy;
    }
}

interface CollectionActionRepository extends JpaRepository<CollectionAction, Long> {
    Optional<CollectionAction> findByPublicId(UUID id);

    List<CollectionAction> findByCaseIdOrderByActionDateAscIdAsc(long caseId);
}
