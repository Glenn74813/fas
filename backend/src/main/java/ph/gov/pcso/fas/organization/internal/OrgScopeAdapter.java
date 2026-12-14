package ph.gov.pcso.fas.organization.internal;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.organization.OrgDirectory;

/**
 * Answers identity's scope questions and other modules' directory lookups from the effective-dated structure. Deliberately depends only on
 * repositories: authorization itself calls this, so it must not require authorization.
 */
@Component
class OrgScopeAdapter implements OrgScopeResolver, OrgDirectory, ph.gov.pcso.fas.shared.reference.ReferenceData {

    private final OrgUnitRepository units;
    private final OrgUnitVersionRepository versions;

    private final FundRepository funds;
    private final JdbcClient jdbc;

    OrgScopeAdapter(OrgUnitRepository units, OrgUnitVersionRepository versions, FundRepository funds, JdbcClient jdbc) {
        this.units = units;
        this.versions = versions;
        this.funds = funds;
        this.jdbc = jdbc;
    }

    /**
     * Where a unit sits in the area / region / branch structure on a date, placements across the structure included
     * (TOR 1.2, 19.3): a branch placed in a region by office order is reported in that region.
     */
    @Override
    @Transactional(readOnly = true)
    public AreaRegionBranch areaRegionBranch(long unitId, LocalDate date) {
        var found = new HashMap<String, Placement>();
        jdbc.sql("""
                SELECT d.dimension, s.id, s.code, s.name, s.unit_type FROM org.fn_unit_dimension(:d) d JOIN org.fn_unit_on(:d) s ON s.id = d.value_unit_id
                WHERE d.unit_id = :u AND d.dimension IN ('AREA', 'REGION', 'BRANCH')""").param("d", date).param("u", unitId)
                .query((rs, n) -> Map.entry(rs.getString(1), new Placement(rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5))))
                .list().forEach(e -> found.put(e.getKey(), e.getValue()));
        return new AreaRegionBranch(found.get("AREA"), found.get("REGION"), found.get("BRANCH"));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Successor> successorOf(long unitId) {
        return jdbc.sql("""
                SELECT s.public_id, s.to_unit_id, t.public_id, t.code, s.effective_date, s.transfer_journal_id
                FROM org.unit_succession s JOIN org.org_unit t ON t.id = s.to_unit_id
                WHERE s.from_unit_id = :u AND s.withdrawn_at IS NULL""").param("u", unitId)
                .query((rs, n) -> new Successor(rs.getObject(1, UUID.class), rs.getLong(2), rs.getObject(3, UUID.class), rs.getString(4),
                        rs.getObject(5, LocalDate.class), rs.getObject(6, UUID.class))).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean covers(long scopeOrgUnitId, boolean includeDescendants, long targetOrgUnitId, LocalDate asOf) {
        if (scopeOrgUnitId == targetOrgUnitId) {
            return true;
        }
        if (!includeDescendants) {
            return false;
        }
        var parents = new HashMap<Long, Long>();
        versions.findEffective(asOf).forEach(v -> parents.put(v.getOrgUnitId(), v.getParentUnitId()));
        return new OrgHierarchy(parents).isSelfOrDescendant(targetOrgUnitId, scopeOrgUnitId);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Set<Long> reach(long scopeOrgUnitId, boolean includeDescendants, LocalDate asOf) {
        if (!includeDescendants) {
            return java.util.Set.of(scopeOrgUnitId);
        }
        var parents = new HashMap<Long, Long>();
        versions.findEffective(asOf).forEach(v -> parents.put(v.getOrgUnitId(), v.getParentUnitId()));
        return new OrgHierarchy(parents).selfAndDescendants(scopeOrgUnitId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> idOf(UUID publicId) {
        return units.findByPublicId(publicId).map(OrgUnit::getId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UnitSummary> summaryOf(long orgUnitId) {
        return unit(orgUnitId).map(u -> new UnitSummary(u.publicId(), u.code(), u.name()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean unitExistsOn(UUID orgUnitId, LocalDate date) {
        return units.findByPublicId(orgUnitId).flatMap(u -> versions.findEffective(u.getId(), date)).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean fundIsActive(String fundCode) {
        return fundCode != null && funds.findById(fundCode).map(Fund::isActive).orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UnitRef> unitOn(UUID orgUnitId, LocalDate date) {
        return units.findByPublicId(orgUnitId).flatMap(u -> versions.findEffective(u.getId(), date)
                .map(v -> new UnitRef(u.getId(), u.getPublicId(), u.getCode(), v.getName())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UnitRef> unitByCodeOn(String code, LocalDate date) {
        return units.findByCode(code).flatMap(u -> versions.findEffective(u.getId(), date)
                .map(v -> new UnitRef(u.getId(), u.getPublicId(), u.getCode(), v.getName())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UnitRef> unit(long id) {
        return units.findById(id).map(u -> {
            var history = versions.findByOrgUnitIdOrderByValidFromAsc(id);
            var name = history.isEmpty() ? u.getCode() : history.get(history.size() - 1).getName();
            return new UnitRef(u.getId(), u.getPublicId(), u.getCode(), name);
        });
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<Long> selfAndAncestorsOn(long unitId, LocalDate date) {
        var parents = new HashMap<Long, Long>();
        versions.findEffective(date).forEach(v -> parents.put(v.getOrgUnitId(), v.getParentUnitId()));
        var out = new java.util.ArrayList<Long>();
        Long cur = unitId;
        while (cur != null && !out.contains(cur) && out.size() < 1_000) {
            out.add(cur);
            cur = parents.get(cur);
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<Placement> lineageOn(long unitId, LocalDate date) {
        var effective = new HashMap<Long, OrgUnitVersion>();
        versions.findEffective(date).forEach(v -> effective.put(v.getOrgUnitId(), v));
        var out = new java.util.ArrayList<Placement>();
        var seen = new java.util.HashSet<Long>();
        Long cur = unitId;
        while (cur != null && seen.add(cur) && effective.containsKey(cur)) {
            var v = effective.get(cur);
            var code = units.findById(cur).map(OrgUnit::getCode).orElse(String.valueOf(cur));
            out.add(new Placement(cur, code, v.getName(), v.getUnitType()));
            cur = v.getParentUnitId();
        }
        return out;
    }
}
