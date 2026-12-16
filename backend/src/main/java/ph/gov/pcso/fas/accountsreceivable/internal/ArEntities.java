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
import jakarta.persistence.Table;
import java.math.BigDecimal;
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

/** An agent in the master file (TOR 25.2.1). */
@Entity
@Table(name = "agent", schema = "ar")
class Agent extends BaseEntity {

    /** The fields PCSO keeps per agent; the agency code itself never changes. */
    record Details(String agencyName, long branchUnitId, String agentType, String bondType, BigDecimal bondAmount, LocalDate bondExpiry,
            BigDecimal insuranceClaimsAmount, LocalDate agreementExpiry, String address, String email, String contactNo, boolean active) {
    }

    @Column(name = "agency_code", nullable = false, updatable = false, length = 30)
    private String agencyCode;
    @Column(name = "agency_name", nullable = false, length = 300)
    private String agencyName;
    @Column(name = "branch_unit_id", nullable = false)
    private long branchUnitId;
    @Column(name = "agent_type", nullable = false, length = 30)
    private String agentType;
    @Column(name = "bond_type", length = 10)
    private String bondType;
    @Column(name = "bond_amount", precision = 19, scale = 4)
    private BigDecimal bondAmount;
    @Column(name = "bond_expiry")
    private LocalDate bondExpiry;
    @Column(name = "insurance_claims_amount", precision = 19, scale = 4)
    private BigDecimal insuranceClaimsAmount;
    @Column(name = "agreement_expiry")
    private LocalDate agreementExpiry;
    @Column(name = "address", length = 500)
    private String address;
    @Column(name = "email", length = 200)
    private String email;
    @Column(name = "contact_no", length = 50)
    private String contactNo;
    @Column(name = "status", nullable = false, length = 10)
    private String status;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    /** The last agent master upload that created or updated the agent (read back by the upload's reconciliation). */
    @Column(name = "last_import_job", length = 40)
    private String lastImportJob;

    protected Agent() {
    }

    void imported(String jobId) {
        this.lastImportJob = jobId;
    }

    Agent(String agencyCode, Details d, Instant now) {
        this.agencyCode = agencyCode;
        this.createdAt = now;
        update(d, now);
    }

    void update(Details d, Instant now) {
        agencyName = d.agencyName();
        branchUnitId = d.branchUnitId();
        agentType = d.agentType();
        bondType = d.bondType();
        bondAmount = d.bondAmount();
        bondExpiry = d.bondExpiry();
        insuranceClaimsAmount = d.insuranceClaimsAmount();
        agreementExpiry = d.agreementExpiry();
        address = d.address();
        email = d.email();
        contactNo = d.contactNo();
        status = d.active() ? "ACTIVE" : "INACTIVE";
        updatedAt = now;
    }

    Details details() {
        return new Details(agencyName, branchUnitId, agentType, bondType, bondAmount, bondExpiry, insuranceClaimsAmount, agreementExpiry,
                address, email, contactNo, active());
    }

    boolean active() {
        return "ACTIVE".equals(status);
    }

    String getAgencyCode() {
        return agencyCode;
    }

    String getAgencyName() {
        return agencyName;
    }

    long getBranchUnitId() {
        return branchUnitId;
    }

    LocalDate getBondExpiry() {
        return bondExpiry;
    }

    LocalDate getAgreementExpiry() {
        return agreementExpiry;
    }

    Instant getUpdatedAt() {
        return updatedAt;
    }
}

interface AgentRepository extends JpaRepository<Agent, Long> {
    Optional<Agent> findByPublicId(UUID id);

    Optional<Agent> findByAgencyCode(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Agent a where a.agencyCode = :c")
    Optional<Agent> lockByAgencyCode(@Param("c") String code);

    List<Agent> findAllByOrderByAgencyCodeAsc();
}

/** What an agent owes for one sales line in one fund/category (TOR 19.12). */
@Entity
@Table(name = "receivable", schema = "ar")
class Receivable extends BaseEntity {

    @Column(name = "agent_id", nullable = false, updatable = false)
    private long agentId;
    @Column(name = "source_type", nullable = false, updatable = false, length = 30)
    private String sourceType;
    @Column(name = "source_ref", nullable = false, updatable = false, length = 60)
    private String sourceRef;
    @Column(name = "business_date", nullable = false, updatable = false)
    private LocalDate businessDate;
    @Column(name = "game_code", nullable = false, updatable = false, length = 30)
    private String gameCode;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "category", nullable = false, updatable = false, length = 30)
    private String category;
    /** Changed only by an approved revenue reallocation, while nothing is collected ({@link #resized}). */
    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "open_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal openAmount;
    @Column(name = "status", nullable = false, length = 12)
    private String status = "OPEN";
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Receivable() {
    }

    Receivable(long agentId, String sourceType, String sourceRef, LocalDate businessDate, String gameCode, String fundCode, String category,
            BigDecimal amount, Instant now) {
        this.agentId = agentId;
        this.sourceType = sourceType;
        this.sourceRef = sourceRef;
        this.businessDate = businessDate;
        this.gameCode = gameCode;
        this.fundCode = fundCode;
        this.category = category;
        this.amount = amount;
        this.openAmount = amount;
        this.createdAt = now;
    }

    void pay(BigDecimal a) {
        if (a.signum() <= 0 || a.compareTo(openAmount) > 0) {
            throw new IllegalStateException("Payment " + a + " does not fit open amount " + openAmount);
        }
        openAmount = openAmount.subtract(a);
        if (openAmount.signum() == 0) {
            status = "PAID";
        }
    }

    void writtenOff() {
        openAmount = BigDecimal.ZERO;
        status = "WRITTEN_OFF";
    }

    /** A new amount for a receivable nothing was collected on yet (revenue reallocation). */
    void resized(BigDecimal a) {
        if (!"OPEN".equals(status) || openAmount.compareTo(amount) != 0 || a.signum() <= 0) {
            throw new IllegalStateException("Only a wholly unpaid receivable can be resized");
        }
        amount = a;
        openAmount = a;
    }

    long getAgentId() {
        return agentId;
    }

    String getSourceType() {
        return sourceType;
    }

    String getSourceRef() {
        return sourceRef;
    }

    LocalDate getBusinessDate() {
        return businessDate;
    }

    String getGameCode() {
        return gameCode;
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

    BigDecimal getOpenAmount() {
        return openAmount;
    }

    String getStatus() {
        return status;
    }
}

interface ReceivableRepository extends JpaRepository<Receivable, Long> {
    boolean existsBySourceTypeAndSourceRef(String type, String ref);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Receivable r where r.sourceType = :type and r.sourceRef = :ref order by r.id")
    List<Receivable> lockBySource(@Param("type") String type, @Param("ref") String ref);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from Receivable r where r.agentId = :agent and r.status = 'OPEN' and r.businessDate <= :to
            order by r.businessDate, r.id""")
    List<Receivable> lockOpen(@Param("agent") long agentId, @Param("to") LocalDate to);

    @Query("select r from Receivable r where r.agentId = :agent and r.status = 'OPEN' order by r.businessDate, r.id")
    List<Receivable> open(@Param("agent") long agentId);

    /** The agent's open receivables after {@code after} (later sales, advance sales), for an excess remittance (Increment 182). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from Receivable r where r.agentId = :agent and r.status = 'OPEN' and r.businessDate > :after
            order by r.businessDate, r.id""")
    List<Receivable> lockOpenAfter(@Param("agent") long agentId, @Param("after") LocalDate after);

    @Query("select r from Receivable r where r.status = 'OPEN' and r.businessDate <= :d")
    List<Receivable> openAsOf(@Param("d") LocalDate asOf);

    @Query("select r from Receivable r where r.agentId = :agent and r.businessDate between :from and :to order by r.businessDate, r.id")
    List<Receivable> forAgent(@Param("agent") long agentId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    List<Receivable> findByIdIn(Collection<Long> ids);
}

/** One remittance line from a bank's e-payment / ONCOLL report (TOR 25.1.3). */
@Entity
@Table(name = "remittance", schema = "ar")
class Remittance extends BaseEntity {

    @Column(name = "import_job", nullable = false, updatable = false, length = 40)
    private String importJob;
    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private long bankAccountId;
    @Column(name = "bank_ref", nullable = false, updatable = false, length = 100)
    private String bankRef;
    @Column(name = "remittance_date", nullable = false, updatable = false)
    private LocalDate remittanceDate;
    @Column(name = "reported_agency_code", nullable = false, updatable = false, length = 30)
    private String reportedAgencyCode;
    @Column(name = "reported_agency_name", updatable = false, length = 300)
    private String reportedAgencyName;
    @Column(name = "reported_branch_code", updatable = false, length = 30)
    private String reportedBranchCode;
    @Column(name = "payment_mode", nullable = false, updatable = false, length = 30)
    private String paymentMode;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "sales_date_to", updatable = false)
    private LocalDate salesDateTo;
    @Column(name = "agent_id")
    private Long agentId;
    @Column(name = "status", nullable = false, length = 12)
    private String status;
    @Column(name = "outcome", length = 8)
    private String outcome;
    @Column(name = "amount_due", precision = 19, scale = 4)
    private BigDecimal amountDue;
    @Column(name = "applied_amount", precision = 19, scale = 4)
    private BigDecimal appliedAmount;
    @Column(name = "excess_amount", precision = 19, scale = 4)
    private BigDecimal excessAmount;
    @Column(name = "excess_fund", length = 30)
    private String excessFund;
    /** Increment 182: what the excess left over became, CREDIT (the agent's credit) or REFUND (refundable liability). */
    @Column(name = "excess_kind", length = 10)
    private String excessKind;
    @Column(name = "rule_version")
    private UUID ruleVersion;
    @Column(name = "exception_note", length = 1000)
    private String exceptionNote;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "applied_by")
    private Long appliedBy;
    @Column(name = "applied_at")
    private Instant appliedAt;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "remittance_id", nullable = false, updatable = false)
    private List<RemittanceApplication> applications = new ArrayList<>();

    protected Remittance() {
    }

    Remittance(String importJob, long bankAccountId, String bankRef, LocalDate remittanceDate, String agencyCode, String agencyName,
            String branchCode, String paymentMode, BigDecimal amount, LocalDate salesDateTo, Instant now) {
        this.importJob = importJob;
        this.bankAccountId = bankAccountId;
        this.bankRef = bankRef;
        this.remittanceDate = remittanceDate;
        this.reportedAgencyCode = agencyCode;
        this.reportedAgencyName = agencyName;
        this.reportedBranchCode = branchCode;
        this.paymentMode = paymentMode;
        this.amount = amount;
        this.salesDateTo = salesDateTo;
        this.status = "UNMATCHED";
        this.createdAt = now;
    }

    void requireOpen() {
        if ("APPLIED".equals(status)) {
            throw new Errors.Conflict("REMITTANCE_APPLIED", "This remittance is already applied");
        }
    }

    void matchedTo(long agent) {
        requireOpen();
        agentId = agent;
    }

    void waiting(String newStatus, String note) {
        requireOpen();
        status = newStatus;
        exceptionNote = note;
    }

    void applied(String outcome, BigDecimal due, List<RemittanceApplication> apps, BigDecimal excess, String excessFund, String excessKind,
            UUID ruleVersion, UUID journalId, Long by, Instant now, String note) {
        requireOpen();
        this.status = "APPLIED";
        this.outcome = outcome;
        this.amountDue = due;
        this.applications.addAll(apps);
        this.appliedAmount = apps.stream().map(RemittanceApplication::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.excessAmount = excess;
        this.excessFund = excess.signum() > 0 ? excessFund : null;
        this.excessKind = excess.signum() > 0 ? excessKind : null;
        this.ruleVersion = ruleVersion;
        this.journalId = journalId;
        this.appliedBy = by;
        this.appliedAt = now;
        this.exceptionNote = note;
    }

    String getImportJob() {
        return importJob;
    }

    long getBankAccountId() {
        return bankAccountId;
    }

    String getBankRef() {
        return bankRef;
    }

    LocalDate getRemittanceDate() {
        return remittanceDate;
    }

    String getReportedAgencyCode() {
        return reportedAgencyCode;
    }

    String getReportedAgencyName() {
        return reportedAgencyName;
    }

    String getReportedBranchCode() {
        return reportedBranchCode;
    }

    String getPaymentMode() {
        return paymentMode;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getSalesDateTo() {
        return salesDateTo;
    }

    Long getAgentId() {
        return agentId;
    }

    String getStatus() {
        return status;
    }

    String getOutcome() {
        return outcome;
    }

    BigDecimal getAmountDue() {
        return amountDue;
    }

    BigDecimal getAppliedAmount() {
        return appliedAmount;
    }

    BigDecimal getExcessAmount() {
        return excessAmount;
    }

    String getExcessFund() {
        return excessFund;
    }

    String getExcessKind() {
        return excessKind;
    }

    UUID getRuleVersion() {
        return ruleVersion;
    }

    String getExceptionNote() {
        return exceptionNote;
    }

    UUID getJournalId() {
        return journalId;
    }

    List<RemittanceApplication> getApplications() {
        return applications;
    }
}

@Entity
@Table(name = "remittance_application", schema = "ar")
class RemittanceApplication {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "receivable_id", nullable = false, updatable = false)
    private long receivableId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    protected RemittanceApplication() {
    }

    RemittanceApplication(long receivableId, String fundCode, BigDecimal amount) {
        this.receivableId = receivableId;
        this.fundCode = fundCode;
        this.amount = amount;
    }

    long getReceivableId() {
        return receivableId;
    }

    String getFundCode() {
        return fundCode;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

interface RemittanceRepository extends JpaRepository<Remittance, Long> {
    Optional<Remittance> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Remittance r where r.publicId = :id")
    Optional<Remittance> lockByPublicId(@Param("id") UUID id);

    boolean existsByBankAccountIdAndBankRef(long bankAccountId, String bankRef);

    @Query("select r from Remittance r where r.remittanceDate between :from and :to order by r.remittanceDate, r.id")
    List<Remittance> between(@Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("select r from Remittance r where r.status <> 'APPLIED' order by r.remittanceDate, r.id")
    List<Remittance> exceptions();

    @Query("select r from Remittance r where r.agentId = :agent and r.status = 'APPLIED' and r.remittanceDate between :from and :to")
    List<Remittance> appliedForAgent(@Param("agent") long agentId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("select r from Remittance r where r.bankAccountId = :bank and r.status = 'APPLIED'")
    List<Remittance> appliedToAccount(@Param("bank") long bankAccountId);
}

/** Transfer of allocated collections from a collecting account to a fund's account (TOR 25.1.7). */
@Entity
@Table(name = "remittance_transfer", schema = "ar")
class RemittanceTransfer extends BaseEntity {

    @Column(name = "collecting_account_id", nullable = false, updatable = false)
    private long collectingAccountId;
    @Column(name = "fund_account_id", nullable = false, updatable = false)
    private long fundAccountId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "transfer_date", nullable = false, updatable = false)
    private LocalDate transferDate;
    @Column(name = "reference", updatable = false, length = 100)
    private String reference;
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

    protected RemittanceTransfer() {
    }

    RemittanceTransfer(long collectingAccountId, long fundAccountId, String fundCode, BigDecimal amount, LocalDate transferDate,
            String reference, long requestedBy, Instant now) {
        this.collectingAccountId = collectingAccountId;
        this.fundAccountId = fundAccountId;
        this.fundCode = fundCode;
        this.amount = amount;
        this.transferDate = transferDate;
        this.reference = reference;
        this.requestedBy = requestedBy;
        this.requestedAt = now;
    }

    void decide(String newStatus, Long by, Instant now, UUID journal) {
        if (!"PENDING".equals(status)) {
            throw new Errors.Conflict("TRANSFER_DECIDED", "This transfer is already " + status);
        }
        status = newStatus;
        decidedBy = by;
        decidedAt = now;
        journalId = journal;
    }

    long getCollectingAccountId() {
        return collectingAccountId;
    }

    long getFundAccountId() {
        return fundAccountId;
    }

    String getFundCode() {
        return fundCode;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getTransferDate() {
        return transferDate;
    }

    String getReference() {
        return reference;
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

interface RemittanceTransferRepository extends JpaRepository<RemittanceTransfer, Long> {
    Optional<RemittanceTransfer> findByPublicId(UUID id);

    @Query("select t from RemittanceTransfer t where t.collectingAccountId = :bank and t.status in ('PENDING', 'POSTED')")
    List<RemittanceTransfer> liveFrom(@Param("bank") long collectingAccountId);

    List<RemittanceTransfer> findAllByOrderByRequestedAtDesc();
}

/** Write-off of an agent's small residual balance after approval (TOR 25.1.20, 25.1.21). */
@Entity
@Table(name = "write_off", schema = "ar")
class WriteOff extends BaseEntity {

    @Column(name = "agent_id", nullable = false, updatable = false)
    private long agentId;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "threshold", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal threshold;
    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;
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

    protected WriteOff() {
    }

    WriteOff(long agentId, BigDecimal amount, BigDecimal threshold, String reason, long requestedBy, Instant now) {
        this.agentId = agentId;
        this.amount = amount;
        this.threshold = threshold;
        this.reason = reason;
        this.requestedBy = requestedBy;
        this.requestedAt = now;
    }

    void decide(String newStatus, Long by, Instant now, UUID journal) {
        if (!"PENDING".equals(status)) {
            throw new Errors.Conflict("WRITE_OFF_DECIDED", "This write-off is already " + status);
        }
        status = newStatus;
        decidedBy = by;
        decidedAt = now;
        journalId = journal;
    }

    long getAgentId() {
        return agentId;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getThreshold() {
        return threshold;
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

    Instant getDecidedAt() {
        return decidedAt;
    }
}

interface WriteOffRepository extends JpaRepository<WriteOff, Long> {
    Optional<WriteOff> findByPublicId(UUID id);

    boolean existsByAgentIdAndStatus(long agentId, String status);

    List<WriteOff> findAllByOrderByRequestedAtDesc();
}
