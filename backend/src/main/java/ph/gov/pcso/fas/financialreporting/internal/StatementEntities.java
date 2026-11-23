package ph.gov.pcso.fas.financialreporting.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

final class StatementEntities {
    private StatementEntities() {
    }
}

@Entity
@Table(name = "statement", schema = "rpt")
class Statement extends BaseEntity {

    enum Basis { BALANCE, ACTIVITY, CASH_FLOW }

    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "basis", nullable = false, updatable = false, length = 10)
    private Basis basis;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Statement() {
    }

    Statement(String code, String name, Basis basis, Instant now) {
        this.code = code;
        this.name = name;
        this.basis = basis;
        this.createdAt = now;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    Basis getBasis() {
        return basis;
    }
}

@Entity
@Table(name = "statement_version", schema = "rpt")
class StatementVersion extends BaseEntity {

    enum Status { PENDING_APPROVAL, APPROVED, REJECTED, WITHDRAWN }

    @Column(name = "statement_id", nullable = false, updatable = false)
    private long statementId;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "lines_json", nullable = false, updatable = false)
    private String linesJson;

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

    protected StatementVersion() {
    }

    StatementVersion(long statementId, LocalDate effectiveFrom, String linesJson, String reason, long by, Instant now) {
        this.statementId = statementId;
        this.effectiveFrom = effectiveFrom;
        this.linesJson = linesJson;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    void decide(Status outcome, Long by, Instant now) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("LAYOUT_STATUS", "Layout is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
    }

    long getStatementId() {
        return statementId;
    }

    LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    Status getStatus() {
        return status;
    }

    String getLinesJson() {
        return linesJson;
    }

    String getReason() {
        return reason;
    }
}

interface StatementRepository extends JpaRepository<Statement, Long> {
    Optional<Statement> findByCode(String code);

    List<Statement> findAllByOrderByCodeAsc();
}

interface StatementVersionRepository extends JpaRepository<StatementVersion, Long> {
    Optional<StatementVersion> findByPublicId(UUID id);

    @Query("""
            select v from StatementVersion v
            where v.statementId = :s and v.status = 'APPROVED' and v.effectiveFrom <= :d order by v.effectiveFrom desc
            """)
    List<StatementVersion> approvedOn(@Param("s") long statementId, @Param("d") LocalDate date);

    List<StatementVersion> findByStatementIdOrderByEffectiveFromDesc(long statementId);

    boolean existsByStatementIdAndStatus(long statementId, StatementVersion.Status status);
}
