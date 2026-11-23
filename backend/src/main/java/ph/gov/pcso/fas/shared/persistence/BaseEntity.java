package ph.gov.pcso.fas.shared.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import java.util.UUID;

/**
 * Common keys for every table (D §1): an internal {@code BIGINT IDENTITY} key that never leaves the server, a
 * random {@code public_id} used in APIs (no enumerable IDs, F §8), and an optimistic-locking version.
 */
@MappedSuperclass
public abstract class BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, unique = true)
    private UUID publicId = UUID.randomUUID();

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    public Long getId() {
        return id;
    }

    public UUID getPublicId() {
        return publicId;
    }

    public long getRowVersion() {
        return rowVersion;
    }
}
