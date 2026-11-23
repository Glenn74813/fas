package ph.gov.pcso.fas.organization.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.time.EffectivePeriod;

/**
 * Org structure (TOR 1.2–1.4, D §3 org schema). An {@link OrgUnit} is the stable identity (code); its name, type
 * and parent live in effective-dated {@link OrgUnitVersion}s, so a reorganization never rewrites history and
 * reports can be produced on the structure as of any date.
 */
final class OrgEntities {
    private OrgEntities() {
    }
}

@Entity
@Table(name = "org_unit", schema = "org")
class OrgUnit extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 30)
    private String code;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    protected OrgUnit() {
    }

    OrgUnit(String code, Instant createdAt, Long createdBy) {
        this.code = code;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }

    String getCode() {
        return code;
    }
}

@Entity
@Table(name = "org_unit_version", schema = "org")
class OrgUnitVersion extends BaseEntity {

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;

    @Column(name = "name", nullable = false, updatable = false, length = 200)
    private String name;

    @Column(name = "unit_type", nullable = false, updatable = false, length = 30)
    private String unitType;

    @Column(name = "parent_unit_id", updatable = false)
    private Long parentUnitId;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;

    /** The only mutable column: set once when a later version (or closure) supersedes this one. */
    @Column(name = "valid_to")
    private LocalDate validTo;

    @Column(name = "change_reason", nullable = false, updatable = false, length = 500)
    private String changeReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    protected OrgUnitVersion() {
    }

    OrgUnitVersion(long orgUnitId, String name, String unitType, Long parentUnitId, LocalDate validFrom,
            String changeReason, Instant createdAt, Long createdBy) {
        this.orgUnitId = orgUnitId;
        this.name = name;
        this.unitType = unitType;
        this.parentUnitId = parentUnitId;
        this.validFrom = validFrom;
        this.changeReason = changeReason;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }

    void endOn(LocalDate lastDay) {
        if (validTo != null) {
            throw new IllegalStateException("Version already ended on " + validTo);
        }
        if (lastDay.isBefore(validFrom)) {
            throw new IllegalArgumentException("Cannot end a version before it starts");
        }
        this.validTo = lastDay;
    }

    EffectivePeriod period() {
        return new EffectivePeriod(validFrom, validTo);
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getName() {
        return name;
    }

    String getUnitType() {
        return unitType;
    }

    Long getParentUnitId() {
        return parentUnitId;
    }

    LocalDate getValidFrom() {
        return validFrom;
    }

    LocalDate getValidTo() {
        return validTo;
    }

    String getChangeReason() {
        return changeReason;
    }
}

@Entity
@Table(name = "unit_type", schema = "org")
class UnitType {

    @Id
    @Column(name = "code", length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected UnitType() {
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    int getSortOrder() {
        return sortOrder;
    }
}

@Entity
@Table(name = "fund", schema = "org")
class Fund {

    @Id
    @Column(name = "code", length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "active", nullable = false)
    private boolean active;

    protected Fund() {
    }

    Fund(String code, String name) {
        this.code = code;
        this.name = name;
        this.active = true;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    boolean isActive() {
        return active;
    }
}
