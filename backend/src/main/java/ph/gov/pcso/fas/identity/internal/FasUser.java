package ph.gov.pcso.fas.identity.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/**
 * A person known to FAS. Identity comes from Entra ID ({@code entraOid} is the immutable key, MP §3.4); FAS
 * stores no credentials. Profile fields are refreshed from token claims at each login.
 */
@Entity
@Table(name = "fas_user", schema = "iam")
class FasUser extends BaseEntity {

    enum Status { ACTIVE, DISABLED }

    /** A person signs in through Entra ID; a service account (a system client) only calls the API with its keys (TOR 27.3.3). */
    enum AccountType { USER, SERVICE }

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, updatable = false, length = 10)
    private AccountType accountType = AccountType.USER;

    @Column(name = "entra_oid", nullable = false, updatable = false, unique = true)
    private UUID entraOid;

    @Column(name = "upn", length = 256)
    private String upn;

    @Column(name = "display_name", length = 200)
    private String displayName;

    @Column(name = "email", length = 256)
    private String email;

    /** Optional, for SMS notifications (TOR 8.1). Personal data: masked in every view. */
    @Column(name = "mobile_number", length = 20)
    private String mobileNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private Status status = Status.ACTIVE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    protected FasUser() {
    }

    FasUser(UUID entraOid, String upn, String displayName, String email, Instant now) {
        this.entraOid = entraOid;
        this.upn = upn;
        this.displayName = displayName;
        this.email = email;
        this.createdAt = now;
    }

    /** {@code entraOid}: the client's Entra service principal, if it has one; otherwise a random key that no sign-in can present. */
    static FasUser service(UUID entraOid, String name, Instant now) {
        var u = new FasUser(entraOid, null, name, null, now);
        u.accountType = AccountType.SERVICE;
        return u;
    }

    AccountType getAccountType() {
        return accountType;
    }

    boolean isService() {
        return accountType == AccountType.SERVICE;
    }

    void refreshProfile(String upn, String displayName, String email, Instant loginAt) {
        if (upn != null) this.upn = upn;
        if (displayName != null) this.displayName = displayName;
        if (email != null) this.email = email;
        this.lastLoginAt = loginAt;
    }

    void disable() {
        this.status = Status.DISABLED;
    }

    void enable() {
        this.status = Status.ACTIVE;
    }

    boolean isActive() {
        return status == Status.ACTIVE;
    }

    UUID getEntraOid() {
        return entraOid;
    }

    String getUpn() {
        return upn;
    }

    String getDisplayName() {
        return displayName;
    }

    String getEmail() {
        return email;
    }

    String getMobileNumber() {
        return mobileNumber;
    }

    void setMobileNumber(String mobileNumber) {
        this.mobileNumber = mobileNumber;
    }

    Status getStatus() {
        return status;
    }

    Instant getLastLoginAt() {
        return lastLoginAt;
    }
}
