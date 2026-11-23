package ph.gov.pcso.fas.identity;

import java.time.LocalDate;

/**
 * Port through which identity asks whether an org unit falls inside a grant's scope. Implemented by the
 * organization module (which depends on identity), so identity never reads organization tables directly.
 */
public interface OrgScopeResolver {

    /** True if {@code target} is {@code scope} itself, or (when {@code includeDescendants}) below it on {@code asOf}. */
    boolean covers(long scopeOrgUnitId, boolean includeDescendants, long targetOrgUnitId, LocalDate asOf);

    /** Resolves an org unit's public ID to its internal ID if it exists. */
    java.util.Optional<Long> idOf(java.util.UUID publicId);
}
