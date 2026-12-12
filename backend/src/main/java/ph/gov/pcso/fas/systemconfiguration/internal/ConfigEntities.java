package ph.gov.pcso.fas.systemconfiguration.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.time.EffectivePeriod;

/** Definitions of configurable settings. A key must be defined before any value can be proposed for it. */
@Entity
@Table(name = "config_key", schema = "cfg")
class ConfigKey {

    enum ValueType { STRING, INTEGER, DECIMAL, BOOLEAN, DATE, JSON }

    enum ScopeType { GLOBAL, ORG_UNIT, FUND }

    @Id
    @Column(name = "config_key", length = 150)
    private String key;

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "value_type", nullable = false, length = 10)
    private ValueType valueType;

    @Enumerated(EnumType.STRING)
    @Column(name = "scope_type", nullable = false, length = 10)
    private ScopeType scopeType;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    /** The parts of the value that are account codes (TOR 1.10), e.g. {@code =ACCOUNTS}; null when none. See V8_9. */
    @Column(name = "account_fields", length = 400)
    private String accountFields;

    protected ConfigKey() {
    }

    ConfigKey(String key, String description, ValueType valueType, ScopeType scopeType, Instant createdAt,
            Long createdBy) {
        this.key = key;
        this.description = description;
        this.valueType = valueType;
        this.scopeType = scopeType;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }

    String getKey() {
        return key;
    }

    String getDescription() {
        return description;
    }

    ValueType getValueType() {
        return valueType;
    }

    ScopeType getScopeType() {
        return scopeType;
    }

    String getAccountFields() {
        return accountFields;
    }
}

/**
 * One value of a key for a scope over an effective period, under maker-checker (SOD-06). Approved versions of
 * the same key and scope form a gap-free, non-overlapping timeline: approving a later version ends the previous one.
 */
@Entity
@Table(name = "config_version", schema = "cfg")
class ConfigVersion extends BaseEntity {

    enum Status { PENDING_APPROVAL, APPROVED, REJECTED, WITHDRAWN }

    @Column(name = "config_key", nullable = false, updatable = false, length = 150)
    private String key;

    @Column(name = "scope_ref", nullable = false, updatable = false, length = 60)
    private String scopeRef;

    @Column(name = "value_text", nullable = false, updatable = false)
    private String value;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "proposed_by", nullable = false, updatable = false)
    private long proposedBy;

    @Column(name = "proposed_at", nullable = false, updatable = false)
    private Instant proposedAt;

    @Column(name = "proposal_reason", nullable = false, updatable = false, length = 1000)
    private String proposalReason;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    protected ConfigVersion() {
    }

    ConfigVersion(String key, String scopeRef, String value, LocalDate effectiveFrom, long proposedBy,
            Instant proposedAt, String reason) {
        this.key = key;
        this.scopeRef = scopeRef;
        this.value = value;
        this.effectiveFrom = effectiveFrom;
        this.proposedBy = proposedBy;
        this.proposedAt = proposedAt;
        this.proposalReason = reason;
    }

    void approve(long approverId, Instant now, String reason) {
        requirePending();
        status = Status.APPROVED;
        decidedBy = approverId;
        decidedAt = now;
        decisionReason = reason;
    }

    void reject(long approverId, Instant now, String reason) {
        requirePending();
        status = Status.REJECTED;
        decidedBy = approverId;
        decidedAt = now;
        decisionReason = reason;
    }

    /** The proposer withdrew the proposal before a decision. */
    void withdraw(Instant now, String reason) {
        requirePending();
        status = Status.WITHDRAWN;
        decidedAt = now;
        decisionReason = reason;
    }

    void supersedeFrom(LocalDate nextStart) {
        if (status != Status.APPROVED || effectiveTo != null) {
            throw new IllegalStateException("Only the open-ended approved version can be superseded");
        }
        effectiveTo = nextStart.minusDays(1);
    }

    private void requirePending() {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("CONFIG_STATUS", "Version is " + status + ", expected PENDING_APPROVAL");
        }
    }

    EffectivePeriod period() {
        return new EffectivePeriod(effectiveFrom, effectiveTo);
    }

    String getKey() {
        return key;
    }

    String getScopeRef() {
        return scopeRef;
    }

    String getValue() {
        return value;
    }

    LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    LocalDate getEffectiveTo() {
        return effectiveTo;
    }

    Status getStatus() {
        return status;
    }

    long getProposedBy() {
        return proposedBy;
    }

    Instant getProposedAt() {
        return proposedAt;
    }

    String getProposalReason() {
        return proposalReason;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }
}
