package ph.gov.pcso.fas.accounting.internal;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface AccountRepository extends JpaRepository<Account, Long> {
    Optional<Account> findByCode(String code);

    Optional<Account> findByPublicId(UUID publicId);

    List<Account> findByCodeIn(Collection<String> codes);
}

interface AccountVersionRepository extends JpaRepository<AccountVersion, Long> {
    List<AccountVersion> findByAccountIdOrderByValidFromAsc(long accountId);

    @Query("""
            select v from AccountVersion v
            where v.validFrom <= :date and (v.validTo is null or v.validTo >= :date)
            """)
    List<AccountVersion> findEffective(@Param("date") LocalDate date);

    @Query("""
            select v from AccountVersion v
            where v.accountId = :id and v.validFrom <= :date and (v.validTo is null or v.validTo >= :date)
            """)
    Optional<AccountVersion> findEffective(@Param("id") long accountId, @Param("date") LocalDate date);

    @Query("""
            select count(v) > 0 from AccountVersion v
            where v.parentAccountId = :id and (v.validTo is null or v.validTo >= :date)
            """)
    boolean hasChildrenOnOrAfter(@Param("id") long accountId, @Param("date") LocalDate date);
}

interface AccountChangeRepository extends JpaRepository<AccountChange, Long> {
    Optional<AccountChange> findByPublicId(UUID publicId);

    List<AccountChange> findByStatusOrderByRequestedAtAsc(AccountChange.Status status);

    boolean existsByAccountCodeAndStatus(String code, AccountChange.Status status);
}

interface FiscalYearRepository extends JpaRepository<FiscalYear, Long> {
    Optional<FiscalYear> findByYearNo(int yearNo);

    List<FiscalYear> findAllByOrderByYearNoDesc();

    @Query("select y from FiscalYear y where y.startDate <= :d and y.endDate >= :d")
    Optional<FiscalYear> findContaining(@Param("d") LocalDate date);
}

interface AccountingPeriodRepository extends JpaRepository<AccountingPeriod, Long> {
    Optional<AccountingPeriod> findByPublicId(UUID publicId);

    List<AccountingPeriod> findByFiscalYearIdOrderByPeriodNoAsc(long fiscalYearId);

    /** Locks the period row for the rest of the posting transaction so a concurrent close waits (G §3 step 2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from AccountingPeriod p where p.id = :id")
    Optional<AccountingPeriod> lockById(@Param("id") long id);

    @Query("""
            select p from AccountingPeriod p
            where p.kind = :kind and p.startDate <= :d and p.endDate >= :d order by p.periodNo
            """)
    List<AccountingPeriod> findContaining(@Param("kind") AccountingPeriod.Kind kind, @Param("d") LocalDate date);
}

interface PeriodReopenRepository extends JpaRepository<PeriodReopenRequest, Long> {
    Optional<PeriodReopenRequest> findByPublicId(UUID publicId);

    boolean existsByPeriodIdAndStatus(long periodId, PeriodReopenRequest.Status status);
}

interface JournalRepository extends JpaRepository<Journal, Long> {
    Optional<Journal> findByPublicId(UUID publicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from Journal j where j.publicId = :id")
    Optional<Journal> lockByPublicId(@Param("id") UUID id);

    Optional<Journal> findByIdempotencyKey(String key);

    @Query("""
            select j from Journal j
            where j.reversalOfId = :id and j.status in ('DRAFT', 'PENDING_APPROVAL', 'POSTED')
            """)
    Optional<Journal> findLiveReversal(@Param("id") long originalId);

    @Query("""
            select j from Journal j
            where j.status = 'POSTED' and j.autoReverseOn is not null and j.autoReverseOn <= :d and j.reversedById is null
            """)
    List<Journal> findDueForAutoReversal(@Param("d") LocalDate date);

    boolean existsBySourceModuleAndSourceRefAndStatusIn(String sourceModule, String sourceRef, Collection<Journal.Status> statuses);
}

interface YearEndRequestRepository extends JpaRepository<YearEndRequest, Long> {
    Optional<YearEndRequest> findByPublicId(UUID publicId);

    boolean existsByYearNoAndStatus(int yearNo, YearEndRequest.Status status);
}

interface RecurringJournalRepository extends JpaRepository<RecurringJournal, Long> {
    Optional<RecurringJournal> findByPublicId(UUID publicId);

    List<RecurringJournal> findByActiveTrueAndNextRunDateLessThanEqualOrderByIdAsc(LocalDate date);

    List<RecurringJournal> findAllByOrderByNameAsc();
}

interface PostingRuleRepository extends JpaRepository<PostingRule, Long> {
    Optional<PostingRule> findByPublicId(UUID publicId);

    @Query("""
            select r from PostingRule r
            where r.status = 'APPROVED' and r.eventType = :event and r.accountRole = :role
              and r.effectiveFrom <= :d and (r.effectiveTo is null or r.effectiveTo >= :d)
            """)
    List<PostingRule> effective(@Param("event") String event, @Param("role") String role, @Param("d") LocalDate date);

    @Query("select r from PostingRule r where r.status = 'APPROVED' and r.eventType = :event and r.accountRole = :role")
    List<PostingRule> approved(@Param("event") String event, @Param("role") String role);

    List<PostingRule> findAllByOrderByEventTypeAscAccountRoleAscEffectiveFromDesc();
}
