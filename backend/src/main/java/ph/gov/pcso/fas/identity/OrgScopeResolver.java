package ph.gov.pcso.fas.identity;

import java.time.LocalDate;

/**
 * Port through which identity asks whether an org unit falls inside a grant's scope. Implemented by the
 * organization module (which depends on identity), so identity never reads organization tables directly.
 */
public interface OrgScopeResolver {

    /** True if {@code target} is {@code scope} itself, or (when {@code includeDescendants}) below it on {@code asOf}. */
    boolean covers(long scopeOrgUnitId, boolean includeDescendants, long targetOrgUnitId, LocalDate asOf);

    /**
     * {@code scope} and, when {@code includeDescendants}, every unit below it in the structure on {@code asOf}: the
     * offices a grant at {@code scope} reaches (a branch with its satellite offices, a region with its branches).
     */
    java.util.Set<Long> reach(long scopeOrgUnitId, boolean includeDescendants, LocalDate asOf);

    /** Resolves an org unit's public ID to its internal ID if it exists. */
    java.util.Optional<Long> idOf(java.util.UUID publicId);

    /** An org unit's public ID, code and current name, for showing a user where they work (Inc 167). */
    record UnitSummary(java.util.UUID publicId, String code, String name) {
    }

    /** The unit with internal ID {@code orgUnitId}, if it exists. */
    default java.util.Optional<UnitSummary> summaryOf(long orgUnitId) {
        return java.util.Optional.empty();
    }
}
