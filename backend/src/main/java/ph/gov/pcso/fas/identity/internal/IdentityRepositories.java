package ph.gov.pcso.fas.identity.internal;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

interface FasUserRepository extends JpaRepository<FasUser, Long> {

    Optional<FasUser> findByEntraOid(UUID oid);

    Optional<FasUser> findByPublicId(UUID publicId);

    List<FasUser> findByUpnIgnoreCase(String upn);

    List<FasUser> findAllByOrderByDisplayNameAsc();

    List<FasUser> findByAccountTypeOrderByDisplayNameAsc(FasUser.AccountType type);
}

interface RoleRepository extends JpaRepository<Role, Long> {

    Optional<Role> findByCode(String code);

    List<Role> findAllByOrderByCodeAsc();
}

interface RoleGrantRepository extends JpaRepository<RoleGrant, Long> {

    Optional<RoleGrant> findByPublicId(UUID publicId);

    /** Locks the grant row for a decision so two approvers cannot act on it concurrently. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from RoleGrant g where g.publicId = :publicId")
    Optional<RoleGrant> lockByPublicId(@Param("publicId") UUID publicId);

    @Query("""
            select g from RoleGrant g
            where g.userId = :userId and g.status = 'ACTIVE'
              and g.validFrom <= :date and (g.validTo is null or g.validTo >= :date)
            """)
    List<RoleGrant> findEffective(@Param("userId") long userId, @Param("date") LocalDate date);

    List<RoleGrant> findByUserIdAndStatusIn(long userId, Collection<RoleGrant.Status> statuses);

    @Query("""
            select g from RoleGrant g
            where g.roleId in :roleIds and g.status = 'ACTIVE'
              and g.validFrom <= :date and (g.validTo is null or g.validTo >= :date)
            """)
    List<RoleGrant> findEffectiveForRoles(@Param("roleIds") Collection<Long> roleIds, @Param("date") LocalDate date);

    List<RoleGrant> findByStatusOrderByRequestedAtAsc(RoleGrant.Status status);

    List<RoleGrant> findByUserIdOrderByRequestedAtDesc(long userId);

    @Query("""
            select count(g) > 0 from RoleGrant g
            where g.roleId = :roleId and g.status = 'ACTIVE' and g.orgUnitId is null and g.fundCode is null
              and g.validFrom <= :date and (g.validTo is null or g.validTo >= :date)
            """)
    boolean existsUnscopedActive(@Param("roleId") long roleId, @Param("date") LocalDate date);
}

interface SodConflictRepository extends JpaRepository<SodConflict, Long> {
}

interface PermissionRepository extends JpaRepository<PermissionEntry, String> {
}

interface ApiKeyRepository extends JpaRepository<ApiKey, Long> {

    Optional<ApiKey> findByKeyPrefix(String prefix);

    Optional<ApiKey> findByPublicId(UUID publicId);

    List<ApiKey> findByUserIdOrderByCreatedAtDesc(long userId);
}
