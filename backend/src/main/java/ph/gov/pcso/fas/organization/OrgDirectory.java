package ph.gov.pcso.fas.organization;

import java.time.LocalDate;
import java.util.UUID;

/** Published lookups on the org structure and fund list for other modules. */
public interface OrgDirectory {

    /** True if the org unit exists and has a version effective on {@code date}. */
    boolean unitExistsOn(UUID orgUnitId, LocalDate date);

    /** True if {@code fundCode} is a defined, active fund (Operating, Charity, Prize, ...). */
    boolean fundIsActive(String fundCode);

    record UnitRef(long id, UUID publicId, String code, String name) {
    }

    /** The unit as it stood on {@code date}, if it existed then. */
    java.util.Optional<UnitRef> unitOn(UUID orgUnitId, LocalDate date);

    java.util.Optional<UnitRef> unitByCodeOn(String code, LocalDate date);

    /** Current name of a unit by internal ID (for reports). */
    java.util.Optional<UnitRef> unit(long id);

    /** The unit and its parents up to the top, nearest first, as the structure stood on {@code date}. */
    java.util.List<Long> selfAndAncestorsOn(long unitId, LocalDate date);

    /** A unit with its type (AREA, REGION, BRANCH …) as the structure stood on a date. */
    record Placement(long id, String code, String name, String unitType) {
    }

    /** The unit and its parents up to the top, nearest first, with each one's type (for area/region/branch roll-ups, TOR 19.3). */
    java.util.List<Placement> lineageOn(long unitId, LocalDate date);

    /**
     * The unit named to take over a closing unit's records and balances (TOR 1.3), from {@code effectiveDate}; the
     * balance-transfer journal prepared for it, if any.
     */
    record Successor(UUID successionId, long unitId, UUID unitPublicId, String code, LocalDate effectiveDate, UUID transferJournalId) {
    }

    /** The standing successor of a unit, if one was named. */
    java.util.Optional<Successor> successorOf(long unitId);

    /** Where a unit sits in the area / region / branch structure (TOR 19.3); a level is null if the unit has none above it. */
    record AreaRegionBranch(Placement area, Placement region, Placement branch) {
    }

    default AreaRegionBranch areaRegionBranch(long unitId, LocalDate date) {
        Placement area = null, region = null, branch = null;
        for (var p : lineageOn(unitId, date)) {
            switch (p.unitType()) {
                case "AREA" -> area = area == null ? p : area;
                case "REGION" -> region = region == null ? p : region;
                case "BRANCH" -> branch = branch == null ? p : branch;
                default -> {
                    // other levels are not part of the sales structure
                }
            }
        }
        return new AreaRegionBranch(area, region, branch);
    }
}
