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

/** A request to write off one debtor's receivables under the approved write-off policy (Increment 160). */
@Entity
@Table(name = "writeoff_request", schema = "ar")
class WriteOffRequest extends BaseEntity {

    @Column(name = "request_no", nullable = false, updatable = false, length = 30)
    private String requestNo;
    @Column(name = "debtor_type", nullable = false, updatable = false, length = 10)
    private String debtorType;
    @Column(name = "agent_id", updatable = false)
    private Long agentId;
    @Column(name = "party_ref", nullable = false, updatable = false, length = 100)
    private String partyRef;
    @Column(name = "party_name", nullable = false, updatable = false, length = 300)
    private String partyName;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "ground", nullable = false, length = 20)
    private String ground;
    @Column(name = "reason", nullable = false, length = 2000)
    private String reason;
    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "method", length = 10)
    private String method;
    @Column(name = "policy_version_id")
    private UUID policyVersionId;
    @Column(name = "band_no")
    private Integer bandNo;
    @Column(name = "band_authority", length = 300)
    private String bandAuthority;
    @Column(name = "band_external")
    private Boolean bandExternal;
    @Column(name = "status", nullable = false, length = 20)
    private String status = "DRAFT";
    @Column(name = "last_check", length = 4000)
    private String lastCheck;
    @Column(name = "refused_at")
    private Instant refusedAt;
    @Column(name = "external_ref", length = 100)
    private String externalRef;
    @Column(name = "external_date")
    private LocalDate externalDate;
    @Column(name = "external_by")
    private Long externalBy;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "posted_on")
    private LocalDate postedOn;
    @Column(name = "recovered_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal recoveredAmount = BigDecimal.ZERO;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;
    @Column(name = "submitted_at")
    private Instant submittedAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_note", length = 1000)
    private String decisionNote;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "request_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<WriteOffRequestLine> lines = new ArrayList<>();

    protected WriteOffRequest() {
    }

    WriteOffRequest(String requestNo, String debtorType, Long agentId, String partyRef, String partyName, long orgUnitId, String ground, String reason,
            long requestedBy, Instant now) {
        this.requestNo = requestNo;
        this.debtorType = debtorType;
        this.agentId = agentId;
        this.partyRef = partyRef;
        this.partyName = partyName;
        this.orgUnitId = orgUnitId;
        this.ground = ground;
        this.reason = reason;
        this.requestedBy = requestedBy;
        this.requestedAt = now;
        this.amount = BigDecimal.ZERO;
    }

    void requireDraft() {
        if (!"DRAFT".equals(status)) {
            throw new Errors.Conflict("WRITE_OFF_REQUEST_NOT_DRAFT", "Request " + requestNo + " is already " + status.toLowerCase().replace('_', ' '));
        }
    }

    void edit(String ground, String reason) {
        requireDraft();
        this.ground = ground;
        this.reason = reason;
    }

    void replaceLines(List<WriteOffRequestLine> newLines) {
        requireDraft();
        lines.clear();
        lines.addAll(newLines);
        amount = newLines.stream().map(WriteOffRequestLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void refused(String missing, Instant now) {
        lastCheck = missing.length() > 4000 ? missing.substring(0, 3997) + "..." : missing;
        refusedAt = now;
    }

    void submitted(String method, UUID policyVersionId, int bandNo, String authority, boolean external, Instant now) {
        requireDraft();
        this.method = method;
        this.policyVersionId = policyVersionId;
        this.bandNo = bandNo;
        this.bandAuthority = authority;
        this.bandExternal = external;
        this.status = "PENDING";
        this.submittedAt = now;
        this.lastCheck = null;
    }

    void decided(String newStatus, Long by, Instant now, String note) {
        status = newStatus;
        decidedBy = by;
        decidedAt = now;
        decisionNote = note;
    }

    void externalDecision(String ref, LocalDate date, long by) {
        externalRef = ref;
        externalDate = date;
        externalBy = by;
    }

    void posted(UUID journal, LocalDate on) {
        status = "POSTED";
        journalId = journal;
        postedOn = on;
    }

    void recovered(BigDecimal a) {
        recoveredAmount = recoveredAmount.add(a);
    }

    String getRequestNo() {
        return requestNo;
    }

    String getDebtorType() {
        return debtorType;
    }

    Long getAgentId() {
        return agentId;
    }

    String getPartyRef() {
        return partyRef;
    }

    String getPartyName() {
        return partyName;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getGround() {
        return ground;
    }

    String getReason() {
        return reason;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getMethod() {
        return method;
    }

    UUID getPolicyVersionId() {
        return policyVersionId;
    }

    Integer getBandNo() {
        return bandNo;
    }

    String getBandAuthority() {
        return bandAuthority;
    }

    Boolean getBandExternal() {
        return bandExternal;
    }

    String getStatus() {
        return status;
    }

    String getLastCheck() {
        return lastCheck;
    }

    Instant getRefusedAt() {
        return refusedAt;
    }

    String getExternalRef() {
        return externalRef;
    }

    LocalDate getExternalDate() {
        return externalDate;
    }

    UUID getJournalId() {
        return journalId;
    }

    LocalDate getPostedOn() {
        return postedOn;
    }

    BigDecimal getRecoveredAmount() {
        return recoveredAmount;
    }

    long getRequestedBy() {
        return requestedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    Instant getSubmittedAt() {
        return submittedAt;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    String getDecisionNote() {
        return decisionNote;
    }

    List<WriteOffRequestLine> getLines() {
        return lines;
    }
}

/** One receivable written off by a request. */
@Entity
@Table(name = "writeoff_request_line", schema = "ar")
class WriteOffRequestLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "receivable_id", updatable = false)
    private Long receivableId;
    @Column(name = "reference", nullable = false, updatable = false, length = 100)
    private String reference;
    @Column(name = "description", updatable = false, length = 300)
    private String description;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "category", updatable = false, length = 30)
    private String category;
    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;
    @Column(name = "incurred_on", nullable = false, updatable = false)
    private LocalDate incurredOn;
    @Column(name = "last_movement_on", updatable = false)
    private LocalDate lastMovementOn;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    protected WriteOffRequestLine() {
    }

    WriteOffRequestLine(int lineNo, Long receivableId, String reference, String description, String fundCode, String category, String accountCode,
            LocalDate incurredOn, LocalDate lastMovementOn, BigDecimal amount) {
        this.lineNo = lineNo;
        this.receivableId = receivableId;
        this.reference = reference;
        this.description = description;
        this.fundCode = fundCode;
        this.category = category;
        this.accountCode = accountCode;
        this.incurredOn = incurredOn;
        this.lastMovementOn = lastMovementOn;
        this.amount = amount;
    }

    int getLineNo() {
        return lineNo;
    }

    Long getReceivableId() {
        return receivableId;
    }

    String getReference() {
        return reference;
    }

    String getDescription() {
        return description;
    }

    String getFundCode() {
        return fundCode;
    }

    String getCategory() {
        return category;
    }

    String getAccountCode() {
        return accountCode;
    }

    LocalDate getIncurredOn() {
        return incurredOn;
    }

    LocalDate getLastMovementOn() {
        return lastMovementOn;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

interface WriteOffRequestRepository extends JpaRepository<WriteOffRequest, Long> {
    Optional<WriteOffRequest> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from WriteOffRequest r where r.publicId = :id")
    Optional<WriteOffRequest> lockByPublicId(@Param("id") UUID id);

    List<WriteOffRequest> findAllByOrderByRequestedAtDesc();

    List<WriteOffRequest> findByAgentIdAndStatus(Long agentId, String status);

    @Query("select r from WriteOffRequest r where r.status = 'POSTED' and r.postedOn between :from and :to order by r.postedOn, r.requestNo")
    List<WriteOffRequest> postedBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Requests still alive (draft, waiting or posted) that hold one of these agent receivables. */
    @Query("""
            select count(r) from WriteOffRequest r join r.lines l
            where l.receivableId in :ids and r.status in ('DRAFT', 'PENDING', 'AWAITING_COA') and r.id <> :self""")
    long liveHolding(@Param("ids") Collection<Long> receivableIds, @Param("self") long selfId);

    @Query("select max(r.requestNo) from WriteOffRequest r where r.requestNo like :prefix")
    String lastNo(@Param("prefix") String prefix);
}

/** A recovery of a written-off account: reinstated and collected after approval (COA Circular No. 2022-001). */
@Entity
@Table(name = "writeoff_recovery", schema = "ar")
class WriteOffRecovery extends BaseEntity {

    @Column(name = "request_id", nullable = false, updatable = false)
    private long requestId;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "recovered_on", nullable = false, updatable = false)
    private LocalDate recoveredOn;
    @Column(name = "receipt_ref", nullable = false, updatable = false, length = 60)
    private String receiptRef;
    @Column(name = "note", updatable = false, length = 1000)
    private String note;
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

    protected WriteOffRecovery() {
    }

    WriteOffRecovery(long requestId, BigDecimal amount, LocalDate recoveredOn, String receiptRef, String note, long requestedBy, Instant now) {
        this.requestId = requestId;
        this.amount = amount;
        this.recoveredOn = recoveredOn;
        this.receiptRef = receiptRef;
        this.note = note;
        this.requestedBy = requestedBy;
        this.requestedAt = now;
    }

    void decide(String newStatus, Long by, Instant now, UUID journal) {
        if (!"PENDING".equals(status)) {
            throw new Errors.Conflict("RECOVERY_DECIDED", "This recovery is already " + status.toLowerCase());
        }
        status = newStatus;
        decidedBy = by;
        decidedAt = now;
        journalId = journal;
    }

    long getRequestId() {
        return requestId;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getRecoveredOn() {
        return recoveredOn;
    }

    String getReceiptRef() {
        return receiptRef;
    }

    String getNote() {
        return note;
    }

    String getStatus() {
        return status;
    }

    UUID getJournalId() {
        return journalId;
    }

    long getRequestedBy() {
        return requestedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }
}

interface WriteOffRecoveryRepository extends JpaRepository<WriteOffRecovery, Long> {
    Optional<WriteOffRecovery> findByPublicId(UUID id);

    List<WriteOffRecovery> findByRequestIdOrderByRequestedAtAsc(long requestId);

    @Query("select coalesce(sum(r.amount), 0) from WriteOffRecovery r where r.requestId = :req and r.status in ('PENDING', 'POSTED')")
    BigDecimal claimed(@Param("req") long requestId);

    @Query("select r from WriteOffRecovery r where r.status = 'POSTED' and r.recoveredOn between :from and :to order by r.recoveredOn")
    List<WriteOffRecovery> postedBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
