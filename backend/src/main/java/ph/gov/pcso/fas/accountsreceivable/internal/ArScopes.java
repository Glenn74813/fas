package ph.gov.pcso.fas.accountsreceivable.internal;

import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;

/**
 * Branch-scoped access for receivables (Inc 165). Agents belong to their branch (ar.agent.branch_unit_id) and employees
 * to their office (ar.employee.org_unit_id), with no fund: a grant at the office in any fund reaches them. Their
 * receivables, advances and charges are placed by that office and the row's own fund.
 */
final class ArScopes {

    private ArScopes() {
    }

    /** 404 unless the user holds {@code permission} at {@code unitId} for at least one fund (403 without the permission anywhere). */
    static void requireUnit(AccessGuard access, String permission, Long unitId, String what) {
        if (!access.requireAny(permission).allowsUnit(unitId)) {
            throw access.outOfScope(permission, what);
        }
    }

    /** A record of one office whose lines carry funds (a write-off request): in scope when every line's fund is reached there. */
    static boolean allowsAll(DataScope scope, Long unitId, java.util.Collection<String> funds) {
        return scope.everything() || (funds.isEmpty() ? scope.allowsUnit(unitId) : funds.stream().allMatch(f -> scope.allows(unitId, f)));
    }

    /**
     * Creating or moving an office-only record to {@code unitId}: passes with a grant there in any fund, otherwise the
     * standard 403 of {@link AccessGuard#require(String, AccessGuard.Scope)}.
     */
    static void requireAtUnit(AccessGuard access, String permission, long unitId) {
        if (!access.requireAny(permission).allowsUnit(unitId)) {
            access.require(permission, AccessGuard.Scope.orgUnit(unitId));
        }
    }
}
