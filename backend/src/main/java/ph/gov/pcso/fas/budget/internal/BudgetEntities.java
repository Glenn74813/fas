package ph.gov.pcso.fas.budget.internal;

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
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Budget ledger entities (bud schema, V2_1). */
final class BudgetEntities {
    private BudgetEntities() {
    }
}

@Entity
@Table(name = "budget_line", schema = "bud")
class BudgetLine extends BaseEntity {

    @Column(name = "year_no", nullable = false, updatable = false)
    private int yearNo;

    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private long accountId;

    @Column(name = "original_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal originalAmount;

    @Column(name = "amendments", nullable = false, precision = 19, scale = 4)
    private BigDecimal amendments = BigDecimal.ZERO;

    @Column(name = "pre_commitment", nullable = false, precision = 19, scale = 4)
    private BigDecimal preCommitment = BigDecimal.ZERO;

    @Column(name = "commitment", nullable = false, precision = 19, scale = 4)
    private BigDecimal commitment = BigDecimal.ZERO;

    @Column(name = "actual", nullable = false, precision = 19, scale = 4)
    private BigDecimal actual = BigDecimal.ZERO;

    @Column(name = "disbursed", nullable = false, precision = 19, scale = 4)
    private BigDecimal disbursed = BigDecimal.ZERO;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    protected BudgetLine() {
    }

    BudgetLine(int yearNo, String fundCode, long orgUnitId, long accountId, BigDecimal original, Instant now, Long by) {
        this.yearNo = yearNo;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.accountId = accountId;
        this.originalAmount = original;
        this.createdAt = now;
        this.createdBy = by;
    }

    BigDecimal budget() {
        return originalAmount.add(amendments);
    }

    BigDecimal consumed() {
        return preCommitment.add(commitment).add(actual).add(disbursed);
    }

    BigDecimal available() {
        return budget().subtract(consumed());
    }

    void amend(BigDecimal delta) {
        if (originalAmount.add(amendments).add(delta).signum() < 0) {
            throw new Errors.RuleViolation("BUDGET_NEGATIVE", "The budget would become negative");
        }
        amendments = amendments.add(delta);
    }

    BigDecimal stage(BudgetApi.Stage s) {
        return switch (s) {
            case PRE_COMMITMENT -> preCommitment;
            case COMMITMENT -> commitment;
            case ACTUAL -> actual;
            case DISBURSED -> disbursed;
        };
    }

    /** Moves {@code amount} out of {@code from} (if any) and into {@code to} (if any). */
    void move(BudgetApi.Stage from, BudgetApi.Stage to, BigDecimal amount) {
        if (from != null) {
            if (stage(from).compareTo(amount) < 0) {
                throw new Errors.RuleViolation("RELEASE_EXCEEDS_STAGE", "Cannot release " + amount.toPlainString() + " from "
                        + from + "; only " + stage(from).toPlainString() + " is recorded there");
            }
            set(from, stage(from).subtract(amount));
        }
        if (to != null) {
            set(to, stage(to).add(amount));
        }
    }

    private void set(BudgetApi.Stage s, BigDecimal v) {
        switch (s) {
            case PRE_COMMITMENT -> preCommitment = v;
            case COMMITMENT -> commitment = v;
            case ACTUAL -> actual = v;
            case DISBURSED -> disbursed = v;
        }
    }

    int getYearNo() {
        return yearNo;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    long getAccountId() {
        return accountId;
    }

    BigDecimal getOriginalAmount() {
        return originalAmount;
    }

    BigDecimal getAmendments() {
        return amendments;
    }
}

@Entity
@Table(name = "budget_amendment", schema = "bud")
class BudgetAmendment extends BaseEntity {

    enum Kind { SUPPLEMENTAL, REDUCTION, REALIGNMENT }

    enum Status { PENDING_APPROVAL, APPLIED, REJECTED, WITHDRAWN }

    @Column(name = "year_no", nullable = false, updatable = false)
    private int yearNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 15)
    private Kind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "reference", length = 100, updatable = false)
    private String reference;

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

    @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
    @JoinColumn(name = "amendment_id", nullable = false, updatable = false)
    private List<AmendmentLine> lines = new ArrayList<>();

    protected BudgetAmendment() {
    }

    BudgetAmendment(int yearNo, Kind kind, String reference, String reason, long by, Instant now, List<AmendmentLine> lines) {
        this.yearNo = yearNo;
        this.kind = kind;
        this.reference = reference;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
        this.lines.addAll(lines);
    }

    void decide(Status outcome, Long by, Instant now) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("AMENDMENT_STATUS", "Amendment is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
    }

    int getYearNo() {
        return yearNo;
    }

    Kind getKind() {
        return kind;
    }

    Status getStatus() {
        return status;
    }

    String getReference() {
        return reference;
    }

    String getReason() {
        return reason;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    List<AmendmentLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "budget_amendment_line", schema = "bud")
class AmendmentLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private long accountId;

    @Column(name = "delta", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal delta;

    protected AmendmentLine() {
    }

    AmendmentLine(String fundCode, long orgUnitId, long accountId, BigDecimal delta) {
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.accountId = accountId;
        this.delta = delta;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    long getAccountId() {
        return accountId;
    }

    BigDecimal getDelta() {
        return delta;
    }
}

@Entity
@Table(name = "budget_override", schema = "bud")
class BudgetOverride extends BaseEntity {

    enum Status { PENDING_APPROVAL, APPROVED, REJECTED, WITHDRAWN, USED }

    @Column(name = "budget_line_id", nullable = false, updatable = false)
    private long budgetLineId;

    @Column(name = "source_type", nullable = false, updatable = false, length = 60)
    private String sourceType;

    @Column(name = "source_ref", nullable = false, updatable = false, length = 100)
    private String sourceRef;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "available_at_request", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal availableAtRequest;

    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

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

    protected BudgetOverride() {
    }

    BudgetOverride(long budgetLineId, String sourceType, String sourceRef, BigDecimal amount, BigDecimal available,
            String reason, long by, Instant now) {
        this.budgetLineId = budgetLineId;
        this.sourceType = sourceType;
        this.sourceRef = sourceRef;
        this.amount = amount;
        this.availableAtRequest = available;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    void decide(Status outcome, Long by, Instant now, String reason) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("OVERRIDE_STATUS", "Override is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
    }

    void use() {
        if (status != Status.APPROVED) {
            throw new IllegalStateException("Override " + getPublicId() + " is " + status);
        }
        status = Status.USED;
    }

    long getBudgetLineId() {
        return budgetLineId;
    }

    String getSourceType() {
        return sourceType;
    }

    String getSourceRef() {
        return sourceRef;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getAvailableAtRequest() {
        return availableAtRequest;
    }

    String getReason() {
        return reason;
    }

    Status getStatus() {
        return status;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    long getRequestedBy() {
        return requestedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }
}

interface BudgetLineRepository extends JpaRepository<BudgetLine, Long> {

    Optional<BudgetLine> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from BudgetLine l where l.id = :id")
    Optional<BudgetLine> lockById(@Param("id") long id);

    Optional<BudgetLine> findByYearNoAndFundCodeAndOrgUnitIdAndAccountId(int yearNo, String fundCode, long orgUnitId, long accountId);

    @Query("""
            select l from BudgetLine l
            where l.yearNo = :year and l.fundCode = :fund and l.orgUnitId in :units and l.accountId in :accounts
            """)
    List<BudgetLine> findCandidates(@Param("year") int year, @Param("fund") String fund, @Param("units") Collection<Long> units,
            @Param("accounts") Collection<Long> accounts);

    List<BudgetLine> findByYearNoOrderByFundCodeAscOrgUnitIdAscAccountIdAsc(int yearNo);
}

interface BudgetAmendmentRepository extends JpaRepository<BudgetAmendment, Long> {
    Optional<BudgetAmendment> findByPublicId(UUID id);

    List<BudgetAmendment> findByYearNoOrderByRequestedAtDesc(int yearNo);
}

interface BudgetOverrideRepository extends JpaRepository<BudgetOverride, Long> {
    Optional<BudgetOverride> findByPublicId(UUID id);

    List<BudgetOverride> findByBudgetLineIdAndSourceTypeAndSourceRefAndStatus(long lineId, String sourceType, String sourceRef,
            BudgetOverride.Status status);

    List<BudgetOverride> findAllByOrderByRequestedAtDesc();
}
