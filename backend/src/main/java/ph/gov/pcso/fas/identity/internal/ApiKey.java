package ph.gov.pcso.fas.identity.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** An API key of a service account (TOR 27.3.3). Only the SHA-256 hash of the key is kept; the key is shown once. */
@Entity
@Table(name = "api_key", schema = "iam")
class ApiKey extends BaseEntity {

    enum Status { ACTIVE, REVOKED }

    @Column(name = "user_id", nullable = false, updatable = false)
    private long userId;
    @Column(name = "name", nullable = false, length = 100)
    private String name;
    @Column(name = "key_prefix", nullable = false, updatable = false, length = 20)
    private String keyPrefix;
    @Column(name = "key_hash", nullable = false, updatable = false, length = 32)
    private byte[] keyHash;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.ACTIVE;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;
    @Column(name = "last_used_at")
    private Instant lastUsedAt;
    @Column(name = "revoked_by")
    private Long revokedBy;
    @Column(name = "revoked_at")
    private Instant revokedAt;
    @Column(name = "revoke_reason", length = 500)
    private String revokeReason;

    protected ApiKey() {
    }

    ApiKey(long userId, String name, String keyPrefix, byte[] keyHash, long createdBy, Instant createdAt, Instant expiresAt) {
        this.userId = userId;
        this.name = name;
        this.keyPrefix = keyPrefix;
        this.keyHash = keyHash.clone();
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    boolean usableAt(Instant now) {
        return status == Status.ACTIVE && now.isBefore(expiresAt);
    }

    void used(Instant now) {
        this.lastUsedAt = now;
    }

    void revoke(long by, Instant now, String reason) {
        this.status = Status.REVOKED;
        this.revokedBy = by;
        this.revokedAt = now;
        this.revokeReason = reason;
    }

    long getUserId() {
        return userId;
    }

    String getName() {
        return name;
    }

    String getKeyPrefix() {
        return keyPrefix;
    }

    byte[] getKeyHash() {
        return keyHash.clone();
    }

    Status getStatus() {
        return status;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getExpiresAt() {
        return expiresAt;
    }

    Instant getLastUsedAt() {
        return lastUsedAt;
    }

    Instant getRevokedAt() {
        return revokedAt;
    }

    String getRevokeReason() {
        return revokeReason;
    }

    long getCreatedBy() {
        return createdBy;
    }
}
