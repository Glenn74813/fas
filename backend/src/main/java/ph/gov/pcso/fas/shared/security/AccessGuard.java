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

    /**
     * The offices and funds for which the current user holds {@code permission} today: {@link DataScope#all()} for
     * unlimited (head-office) grants, the grants' offices (expanded to their descendants where the grant says so) for
     * branch and region users, {@link DataScope#none()} when the user does not hold it. Use it to filter lists and
     * reports with {@link OfficeFilter}.
     */
    DataScope scopeOf(String permission);

    /**
     * Entry check of an office-data screen, list or report: the user must hold {@code permission} for at least one office
     * (403 otherwise, audited). Returns the scope to filter the rows by.
     */
    DataScope requireAny(String permission);

    /**
     * Check on loading or acting on one record of {@code orgUnitId} / {@code fundCode}: outside the user's scope answers
     * 404 "{@code what} not found" (audited), so the ids of another branch's records cannot be probed; a user without
     * the permission anywhere gets 403.
     */
    void requireRecord(String permission, Long orgUnitId, String fundCode, String what);

    /**
     * For a record whose office is worked out by the module (a journal through its lines): audits the refusal and returns
     * the 404 to throw, so the record's existence is not revealed.
     */
    ph.gov.pcso.fas.shared.error.Errors.NotFound outOfScope(String permission, String what);

    /** Data scope of the action: an org unit and/or fund, or {@link #ANY} for system-wide permissions. */
    record Scope(Long orgUnitId, String fundCode) {
        public static final Scope ANY = new Scope(null, null);

        public static Scope orgUnit(long orgUnitId) {
            return new Scope(orgUnitId, null);
        }

        public static Scope of(Long orgUnitId, String fundCode) {
            return new Scope(orgUnitId, fundCode);
        }
    }
}
