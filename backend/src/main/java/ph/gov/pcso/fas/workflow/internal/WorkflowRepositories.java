package ph.gov.pcso.fas.workflow.internal;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface WorkflowDefinitionRepository extends JpaRepository<WorkflowDefinition, Long> {
    Optional<WorkflowDefinition> findByDocumentType(String documentType);

    List<WorkflowDefinition> findAllByOrderByDocumentTypeAsc();
}

interface WorkflowVersionRepository extends JpaRepository<WorkflowVersion, Long> {
    Optional<WorkflowVersion> findByPublicId(UUID publicId);

    List<WorkflowVersion> findByDefinitionIdOrderByVersionNoDesc(long definitionId);

    /** The approved version in force on {@code date}: the latest approved effective date not after it. */
    @Query("""
            select v from WorkflowVersion v
            where v.definitionId = :definitionId and v.status = 'APPROVED' and v.effectiveFrom <= :date
            order by v.effectiveFrom desc, v.versionNo desc
            """)
    List<WorkflowVersion> findInForce(@Param("definitionId") long definitionId, @Param("date") LocalDate date);

    @Query("select coalesce(max(v.versionNo), 0) from WorkflowVersion v where v.definitionId = :definitionId")
    int maxVersionNo(@Param("definitionId") long definitionId);
}

interface WorkflowStepRepository extends JpaRepository<WorkflowStep, Long> {
    List<WorkflowStep> findByVersionIdOrderByStepNoAsc(long versionId);
}

interface WorkflowInstanceRepository extends JpaRepository<WorkflowInstance, Long> {
    Optional<WorkflowInstance> findByPublicId(UUID publicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkflowInstance i where i.id = :id")
    Optional<WorkflowInstance> lockById(@Param("id") long id);

    List<WorkflowInstance> findByDocumentTypeAndDocumentRefOrderByStartedAtDesc(String documentType, String documentRef);

    List<WorkflowInstance> findByInitiatorUserIdOrderByStartedAtDesc(long initiatorUserId);
}

interface ApprovalTaskRepository extends JpaRepository<ApprovalTask, Long> {
    Optional<ApprovalTask> findByPublicId(UUID publicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ApprovalTask t where t.publicId = :publicId")
    Optional<ApprovalTask> lockByPublicId(@Param("publicId") UUID publicId);

    List<ApprovalTask> findByStatusOrderByOpenedAtAsc(ApprovalTask.Status status);

    List<ApprovalTask> findByInstanceIdOrderByStepNoAsc(long instanceId);

    List<ApprovalTask> findByInstanceIdAndStatus(long instanceId, ApprovalTask.Status status);

    @Query("select t from ApprovalTask t where t.status = 'OPEN' and t.dueAt < :now and t.escalatedAt is null")
    List<ApprovalTask> findOverdue(@Param("now") Instant now);

    @Query("select t from ApprovalTask t where t.status = 'OPEN' and t.reminderAt < :now and t.remindedAt is null")
    List<ApprovalTask> findReminderDue(@Param("now") Instant now);

    /** Claims a task's reminder; 0 if another node already sent it. */
    @Modifying
    @Query("update ApprovalTask t set t.remindedAt = :now where t.id = :id and t.remindedAt is null and t.status = 'OPEN'")
    int claimReminder(@Param("id") long id, @Param("now") Instant now);

    @Query("select t from ApprovalTask t where t.openedAt >= :from and t.openedAt < :to order by t.openedAt")
    List<ApprovalTask> findOpenedBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Claims an overdue task for escalation; returns 0 if another node already did (safe across instances). */
    @Modifying
    @Query("update ApprovalTask t set t.escalatedAt = :now where t.id = :id and t.escalatedAt is null and t.status = 'OPEN'")
    int claimEscalation(@Param("id") long id, @Param("now") Instant now);
}

interface WorkflowEscalationTierRepository extends JpaRepository<WorkflowEscalationTier, Long> {
    List<WorkflowEscalationTier> findByStepIdOrderByTierNoAsc(long stepId);
}

interface DelegationRepository extends JpaRepository<Delegation, Long> {
    Optional<Delegation> findByPublicId(UUID publicId);

    @Query("""
            select d from Delegation d
            where d.delegateUserId = :delegate and d.status = 'ACTIVE' and d.validFrom <= :date and d.validTo >= :date
              and (d.documentType is null or d.documentType = :documentType)
            """)
    List<Delegation> findActiveFor(@Param("delegate") long delegate, @Param("documentType") String documentType,
            @Param("date") LocalDate date);

    @Query("""
            select d from Delegation d
            where d.delegatorUserId = :delegator and d.status = 'ACTIVE' and d.validFrom <= :date and d.validTo >= :date
              and (d.documentType is null or d.documentType = :documentType)
            """)
    List<Delegation> findActiveFrom(@Param("delegator") long delegator, @Param("documentType") String documentType,
            @Param("date") LocalDate date);

    @Query("""
            select d from Delegation d
            where (d.delegatorUserId = :user or d.delegateUserId = :user) order by d.validFrom desc
            """)
    List<Delegation> findInvolving(@Param("user") long user);
}
