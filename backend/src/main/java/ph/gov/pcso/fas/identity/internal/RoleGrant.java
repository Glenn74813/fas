package ph.gov.pcso.fas.identity.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.EffectivePeriod;

/**
 * Assignment of a role to a user, scoped to an org unit (optionally including descendants) and/or fund, for an
 * effective period. Becomes usable only after approval by someone other than the requester and the grantee;
 * the database enforces the same rule with CHECK constraints.
 */
@Entity
@Table(name = "role_grant", schema = "iam")
class RoleGrant extends ph.gov.pcso.fas.shared.persistence.BaseEntity {

    enum Status { PENDING_APPROVAL, ACTIVE, REJECTED, REVOKED }

    @Column(name = "user_id", nullable = false, updatable = false)
    private long userId;

    @Column(name = "role_id", nullable = false, updatable = false)
    private long roleId;

    /** Null = all org units. */
    @Column(name = "org_unit_id", updatable = false)
    private Long orgUnitId;

    @Column(name = "include_descendants", nullable = false, updatable = false)
    private boolean includeDescendants;

    /** Null = all funds. */
    @Column(name = "fund_code", length = 30, updatable = false)
    private String fundCode;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to")
    private LocalDate validTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "requested_by", updatable = false)
    private Long requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "request_reason", nullable = false, length = 1000, updatable = false)
    private String requestReason;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    protected RoleGrant() {
    }

    RoleGrant(long userId, long roleId, Long orgUnitId, boolean includeDescendants, String fundCode,
            EffectivePeriod period, Long requestedBy, Instant requestedAt, String reason) {
        this.userId = userId;
        this.roleId = roleId;
        this.orgUnitId = orgUnitId;
        this.includeDescendants = orgUnitId != null && includeDescendants;
        this.fundCode = fundCode;
        this.validFrom = period.from();
        this.validTo = period.to();
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
        this.requestReason = reason;
    }

    /** Bootstrap grant for the first Security Administrator: active immediately, no human approver (audited). */
    static RoleGrant bootstrap(long userId, long roleId, LocalDate from, Instant now) {
        var g = new RoleGrant(userId, roleId, null, false, null, EffectivePeriod.openFrom(from), null, now,
                "Bootstrap of the first Security Administrator (fas.security.bootstrap-admin-oid)");
        g.status = Status.ACTIVE;
        g.decidedAt = now;
        g.decisionReason = "BOOTSTRAP";
        return g;
    }

    void approve(long approverId, Instant now, String reason) {
        requireStatus(Status.PENDING_APPROVAL);
        status = Status.ACTIVE;
        decidedBy = approverId;
        decidedAt = now;
        decisionReason = reason;
    }

    void reject(long approverId, Instant now, String reason) {
        requireStatus(Status.PENDING_APPROVAL);
        status = Status.REJECTED;
        decidedBy = approverId;
        decidedAt = now;
        decisionReason = reason;
    }

    /** The requester withdrew the request before a decision; no decider is recorded. */
    void withdraw(Instant now, String reason) {
        requireStatus(Status.PENDING_APPROVAL);
        status = Status.REJECTED;
        decidedAt = now;
        decisionReason = "Withdrawn: " + reason;
    }

    /** Ends an active grant. It stays valid through {@code lastDay} (normally yesterday, i.e. revoked from today). */
    void revoke(LocalDate lastDay, String reason) {
        requireStatus(Status.ACTIVE);
        status = Status.REVOKED;
        if (lastDay.isBefore(validFrom)) {
            lastDay = validFrom; // a grant revoked before it started never becomes effective: status REVOKED decides
        }
        if (validTo == null || lastDay.isBefore(validTo)) {
            validTo = lastDay;
        }
        decisionReason = (decisionReason == null ? "" : decisionReason + " | ") + "Revoked: " + reason;
    }

    private void requireStatus(Status expected) {
        if (status != expected) {
            throw new Errors.Conflict("GRANT_STATUS", "Grant is " + status + ", expected " + expected);
        }
    }

    EffectivePeriod period() {
        return new EffectivePeriod(validFrom, validTo);
    }

    long getUserId() {
        return userId;
    }

    long getRoleId() {
        return roleId;
    }

    Long getOrgUnitId() {
        return orgUnitId;
    }

    boolean isIncludeDescendants() {
        return includeDescendants;
    }

    String getFundCode() {
        return fundCode;
    }

    Status getStatus() {
        return status;
    }

    Long getRequestedBy() {
        return requestedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    String getRequestReason() {
        return requestReason;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }
}
