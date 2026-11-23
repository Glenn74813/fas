package ph.gov.pcso.fas.systemconfiguration.internal;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ConfigKeyRepository extends JpaRepository<ConfigKey, String> {

    /** Serializes approvals for one key so two approvals cannot both extend the same timeline. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select k from ConfigKey k where k.key = :key")
    Optional<ConfigKey> lockByKey(@Param("key") String key);

    List<ConfigKey> findAllByOrderByKeyAsc();
}

interface ConfigVersionRepository extends JpaRepository<ConfigVersion, Long> {

    Optional<ConfigVersion> findByPublicId(UUID publicId);

    List<ConfigVersion> findByKeyAndScopeRefAndStatusOrderByEffectiveFromAsc(String key, String scopeRef,
            ConfigVersion.Status status);

    List<ConfigVersion> findByKeyOrderByEffectiveFromDescProposedAtDesc(String key);

    List<ConfigVersion> findByStatusOrderByProposedAtAsc(ConfigVersion.Status status);

    @Query("""
            select v from ConfigVersion v
            where v.key = :key and v.scopeRef = :scope and v.status = 'APPROVED'
              and v.effectiveFrom <= :date and (v.effectiveTo is null or v.effectiveTo >= :date)
            """)
    List<ConfigVersion> findEffective(@Param("key") String key, @Param("scope") String scope,
            @Param("date") LocalDate date);
}
