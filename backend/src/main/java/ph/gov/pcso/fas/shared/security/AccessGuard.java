package ph.gov.pcso.fas.shared.security;

/**
 * Server-side authorization check used by every module's application services. Implemented by the identity
 * module; defined here so modules below identity in the dependency graph (audit) can enforce permissions
 * without a cycle.
 *
 * <p>Permission codes follow {@code <module>:<resource>:<action>} (docs/phase0/F-security-model.md §2).
 */
public interface AccessGuard {

    /** Throws {@code Errors.Forbidden} unless the current user holds {@code permission} for {@code scope}. */
    void require(String permission, Scope scope);

    boolean can(String permission, Scope scope);

    /**
     * Whether a specific user (not necessarily the caller) holds {@code permission} for {@code scope} today. Used by
     * the workflow engine to check the authority of a delegator on whose behalf the caller acts.
     */
    boolean userCan(long userId, String permission, Scope scope);

    default void require(String permission) {
        require(permission, Scope.ANY);
    }

    /** Data scope of the action: an org unit and/or fund, or {@link #ANY} for system-wide permissions. */
    record Scope(Long orgUnitId, String fundCode) {
        public static final Scope ANY = new Scope(null, null);

        public static Scope orgUnit(long orgUnitId) {
            return new Scope(orgUnitId, null);
        }
    }
}
