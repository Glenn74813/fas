package ph.gov.pcso.fas.organization.internal;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Maintains the effective-dated org structure (TOR 1.3: changes "at any time"; 1.4: reports before and after a
 * change). Changes are appended as new versions from an effective date; earlier versions are closed, never edited.
 */
@Service
class OrgService {

    static final String READ = "org:unit:read";
    static final String MANAGE = "org:unit:manage";
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_-]{0,29}");

    private final OrgUnitRepository units;
    private final OrgUnitVersionRepository versions;
    private final UnitTypeRepository unitTypes;
    private final FundRepository funds;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final UnitSuccessionService successions;

    OrgService(OrgUnitRepository units, OrgUnitVersionRepository versions, UnitTypeRepository unitTypes,
            FundRepository funds, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            UnitSuccessionService successions) {
        this.successions = successions;
        this.units = units;
        this.versions = versions;
        this.unitTypes = unitTypes;
        this.funds = funds;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record UnitNode(UUID id, String code, String name, String unitType, UUID parentId, LocalDate validFrom,
            LocalDate validTo) {
    }

    record VersionView(String name, String unitType, UUID parentId, LocalDate validFrom, LocalDate validTo,
            String changeReason) {
    }

    record NewUnit(String code, String name, String unitType, UUID parentId, LocalDate effectiveFrom, String reason) {
    }

    /** Internal ID and public ID of a unit by code, if it exists. */
    @Transactional(readOnly = true)
    Optional<UUID> publicIdByCode(String code) {
        return units.findByCode(code).map(OrgUnit::getPublicId);
    }

    @Transactional(readOnly = true)
    boolean existsOn(String code, LocalDate date) {
        return units.findByCode(code).flatMap(u -> versions.findEffective(u.getId(), date)).isPresent();
    }

    @Transactional(readOnly = true)
    boolean unitTypeExists(String code) {
        return unitTypes.existsById(code);
    }

    record UnitChange(String name, String unitType, UUID parentId, boolean moveToRoot, LocalDate effectiveFrom,
            String reason) {
    }

    @Transactional
    public UnitNode create(NewUnit req) {
        access.require(MANAGE);
        return createUnchecked(req, "ORG_UNIT_CREATED");
    }

    /**
     * Creation without the caller's permission check, for an approved import: the uploader held
     * {@value #MANAGE} and a different person approved the upload. Audited under {@code auditAction}.
     */
    @Transactional
    UnitNode createUnchecked(NewUnit req, String auditAction) {
        requireReason(req.reason());
        var code = req.code() == null ? "" : req.code().trim().toUpperCase();
        if (!CODE.matcher(code).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", "Code must be 1-30 characters: A-Z, 0-9, '_' or '-'");
        }
        if (units.existsByCode(code)) {
            throw new Errors.Conflict("CODE_EXISTS", "Org unit code " + code + " already exists");
        }
        requireType(req.unitType());
        var from = req.effectiveFrom() == null ? clock.today() : req.effectiveFrom();
        Long parentId = req.parentId() == null ? null : effectiveUnitId(req.parentId(), from, "Parent");
        var actor = currentUser.requireId();
        var unit = units.save(new OrgUnit(code, clock.now(), actor));
        var version = versions.save(new OrgUnitVersion(unit.getId(), requireName(req.name()), req.unitType(), parentId,
                from, req.reason().trim(), clock.now(), actor));
        var node = node(unit, version);
        audit.record(AuditEntry.of("organization", "structure", auditAction).object("OrgUnit", unit.getPublicId())
                .reason(req.reason()).after(node).build());
        return node;
    }

    @Transactional
    public UnitNode change(UUID unitId, UnitChange req) {
        access.require(MANAGE);
        requireReason(req.reason());
        var unit = units.lockByPublicId(unitId).orElseThrow(() -> new Errors.NotFound("Org unit"));
        var history = versions.findByOrgUnitIdOrderByValidFromAsc(unit.getId());
        var latest = history.get(history.size() - 1);
        var from = req.effectiveFrom() == null ? clock.today() : req.effectiveFrom();
        if (latest.getValidTo() != null) {
            throw new Errors.Conflict("UNIT_CLOSED", "Org unit was closed on " + latest.getValidTo());
        }
        if (!from.isAfter(latest.getValidFrom())) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_TOO_EARLY", "A change must take effect after "
                    + latest.getValidFrom() + ", the start of the current version. History is not rewritten.");
        }
        Long parentId = req.moveToRoot() ? null
                : req.parentId() == null ? latest.getParentUnitId() : effectiveUnitId(req.parentId(), from, "Parent");
        if (hierarchyOn(from).wouldCycle(unit.getId(), parentId)) {
            throw new Errors.RuleViolation("ORG_CYCLE", "A unit cannot be placed under itself or one of its descendants");
        }
        var type = req.unitType() == null ? latest.getUnitType() : req.unitType();
        requireType(type);
        var name = req.name() == null ? latest.getName() : requireName(req.name());
        var before = node(unit, latest);
        latest.endOn(from.minusDays(1));
        var next = versions.save(new OrgUnitVersion(unit.getId(), name, type, parentId, from, req.reason().trim(),
                clock.now(), currentUser.requireId()));
        var after = node(unit, next);
        audit.record(AuditEntry.of("organization", "structure", "ORG_UNIT_CHANGED").object("OrgUnit", unitId)
                .severity(AuditEntry.Severity.MEDIUM).reason(req.reason()).before(before).after(after).build());
        return after;
    }

    @Transactional
    public UnitNode close(UUID unitId, LocalDate lastDay, String reason) {
        access.require(MANAGE);
        requireReason(reason);
        var unit = units.lockByPublicId(unitId).orElseThrow(() -> new Errors.NotFound("Org unit"));
        var history = versions.findByOrgUnitIdOrderByValidFromAsc(unit.getId());
        var latest = history.get(history.size() - 1);
        var end = lastDay == null ? clock.today() : lastDay;
        if (latest.getValidTo() != null) {
            throw new Errors.Conflict("UNIT_CLOSED", "Org unit was already closed on " + latest.getValidTo());
        }
        if (versions.hasChildrenOnOrAfter(unit.getId(), end.plusDays(1))) {
            throw new Errors.RuleViolation("UNIT_HAS_CHILDREN", "Move or close the units under it first");
        }
        // TOR 1.3, 1.6: not while it holds GL balances, open documents, property, agents, warehouses, bank accounts or funds
        successions.requireClosable(unit.getId(), unit.getCode(), end);
        var before = node(unit, latest);
        try {
            latest.endOn(end);
        } catch (IllegalArgumentException ex) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_TOO_EARLY", ex.getMessage());
        }
        var after = node(unit, latest);
        audit.record(AuditEntry.of("organization", "structure", "ORG_UNIT_CLOSED").object("OrgUnit", unitId)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).before(before).after(after).build());
        return after;
    }

    /** The whole structure as it stood on {@code asOf}. */
    @Transactional(readOnly = true)
    public List<UnitNode> structure(LocalDate asOf) {
        access.require(READ);
        var date = asOf == null ? clock.today() : asOf;
        var effective = versions.findEffective(date);
        var publicIds = new HashMap<Long, UUID>();
        var codes = new HashMap<Long, String>();
        units.findAllById(effective.stream().map(OrgUnitVersion::getOrgUnitId).toList()).forEach(u -> {
            publicIds.put(u.getId(), u.getPublicId());
            codes.put(u.getId(), u.getCode());
        });
        return effective.stream()
                .map(v -> new UnitNode(publicIds.get(v.getOrgUnitId()), codes.get(v.getOrgUnitId()), v.getName(),
                        v.getUnitType(), v.getParentUnitId() == null ? null : publicIds.get(v.getParentUnitId()),
                        v.getValidFrom(), v.getValidTo()))
                .sorted(java.util.Comparator.comparing(UnitNode::code))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<VersionView> history(UUID unitId) {
        access.require(READ);
        var unit = units.findByPublicId(unitId).orElseThrow(() -> new Errors.NotFound("Org unit"));
        return versions.findByOrgUnitIdOrderByValidFromAsc(unit.getId()).stream()
                .map(v -> new VersionView(v.getName(), v.getUnitType(), publicIdOf(v.getParentUnitId()),
                        v.getValidFrom(), v.getValidTo(), v.getChangeReason()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<UnitType> unitTypes() {
        access.require(READ);
        return unitTypes.findAllByOrderBySortOrderAsc();
    }

    @Transactional(readOnly = true)
    public List<Fund> funds() {
        access.require(READ);
        return funds.findAllByOrderByCodeAsc();
    }

    private OrgHierarchy hierarchyOn(LocalDate date) {
        var parents = new HashMap<Long, Long>();
        versions.findEffective(date).forEach(v -> parents.put(v.getOrgUnitId(), v.getParentUnitId()));
        return new OrgHierarchy(parents);
    }

    private long effectiveUnitId(UUID publicId, LocalDate date, String what) {
        var unit = units.findByPublicId(publicId).orElseThrow(() -> new Errors.NotFound(what + " org unit"));
        versions.findEffective(unit.getId(), date).orElseThrow(() -> new Errors.RuleViolation("PARENT_NOT_EFFECTIVE",
                what + " org unit " + unit.getCode() + " does not exist on " + date));
        return unit.getId();
    }

    private UUID publicIdOf(Long unitId) {
        return unitId == null ? null : units.findById(unitId).map(OrgUnit::getPublicId).orElse(null);
    }

    private UnitNode node(OrgUnit unit, OrgUnitVersion v) {
        return new UnitNode(unit.getPublicId(), unit.getCode(), v.getName(), v.getUnitType(),
                publicIdOf(v.getParentUnitId()), v.getValidFrom(), v.getValidTo());
    }

    private void requireType(String type) {
        if (type == null || !unitTypes.existsById(type)) {
            throw new Errors.RuleViolation("UNKNOWN_UNIT_TYPE", "Unknown org unit type " + type);
        }
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank() || name.length() > 200) {
            throw new Errors.RuleViolation("INVALID_NAME", "Name is required (max 200 characters)");
        }
        return name.trim();
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required for every structural change");
        }
    }
}
