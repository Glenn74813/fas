package ph.gov.pcso.fas.organization.internal;

import java.util.HashSet;
import java.util.Map;

/**
 * Parent links of the org structure on one date ({@code unitId -> parentId}, null parent = root). Pure, so
 * cycle and descendant rules are unit-tested without a database.
 */
final class OrgHierarchy {

    private final Map<Long, Long> parentOf;

    OrgHierarchy(Map<Long, Long> parentOf) {
        this.parentOf = parentOf;
    }

    /** True if {@code ancestor} is {@code unit} or lies on the path from {@code unit} to the root. */
    boolean isSelfOrDescendant(long unit, long ancestor) {
        var seen = new HashSet<Long>();
        Long current = unit;
        while (current != null) {
            if (current == ancestor) {
                return true;
            }
            if (!seen.add(current)) {
                throw new IllegalStateException("Cycle in org structure at unit " + current);
            }
            current = parentOf.get(current);
        }
        return false;
    }

    /** Would making {@code newParent} the parent of {@code unit} create a cycle? */
    boolean wouldCycle(long unit, Long newParent) {
        return newParent != null && isSelfOrDescendant(newParent, unit);
    }
}
