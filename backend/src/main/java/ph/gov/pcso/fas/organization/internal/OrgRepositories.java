package ph.gov.pcso.fas.organization.internal;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface OrgUnitRepository extends JpaRepository<OrgUnit, Long> {

    Optional<OrgUnit> findByPublicId(UUID publicId);

    boolean existsByCode(String code);

    Optional<OrgUnit> findByCode(String code);

    /** Serializes structural changes to one unit. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from OrgUnit u where u.publicId = :publicId")
    Optional<OrgUnit> lockByPublicId(@Param("publicId") UUID publicId);
}

interface OrgUnitVersionRepository extends JpaRepository<OrgUnitVersion, Long> {

    List<OrgUnitVersion> findByOrgUnitIdOrderByValidFromAsc(long orgUnitId);

    @Query("""
            select v from OrgUnitVersion v
            where v.validFrom <= :date and (v.validTo is null or v.validTo >= :date)
            """)
    List<OrgUnitVersion> findEffective(@Param("date") LocalDate date);

    @Query("""
            select v from OrgUnitVersion v
            where v.orgUnitId = :unitId and v.validFrom <= :date and (v.validTo is null or v.validTo >= :date)
            """)
    Optional<OrgUnitVersion> findEffective(@Param("unitId") long unitId, @Param("date") LocalDate date);

    @Query("""
            select count(v) > 0 from OrgUnitVersion v
            where v.parentUnitId = :unitId and (v.validTo is null or v.validTo >= :date)
            """)
    boolean hasChildrenOnOrAfter(@Param("unitId") long unitId, @Param("date") LocalDate date);
}

interface UnitTypeRepository extends JpaRepository<UnitType, String> {
    List<UnitType> findAllByOrderBySortOrderAsc();
}

interface FundRepository extends JpaRepository<Fund, String> {
    List<Fund> findAllByOrderByCodeAsc();
}
