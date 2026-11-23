package ph.gov.pcso.fas.identity.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import ph.gov.pcso.fas.shared.time.EffectivePeriod;

/**
 * Separation-of-duties rules for approving a role grant (F §4). Pure function: callers load the facts, this
 * decides. Each breach is reported with its rule code so the UI and audit show exactly which rule applied.
 */
final class GrantPolicy {

    private GrantPolicy() {
    }

    record Breach(String rule, String message) {
    }

    /** A grant the grantee already holds (active or pending), reduced to what the rules need. */
    record HeldGrant(long roleId, String roleCode, EffectivePeriod period) {
    }

    /** A toxic pair of roles that one person must not hold over overlapping periods (SOD-10). */
    record Conflict(String rule, long roleA, long roleB, String description) {
        boolean involves(long role, long other) {
            return (roleA == role && roleB == other) || (roleA == other && roleB == role);
        }
    }

    static List<Breach> checkApproval(long approverId, long requesterId, long granteeId, long roleId,
            EffectivePeriod period, Collection<HeldGrant> granteeGrants, Collection<Conflict> conflicts) {
        var breaches = new ArrayList<Breach>();
        if (approverId == requesterId) {
            breaches.add(new Breach("SOD-01", "The person who requested a grant cannot approve it"));
        }
        if (approverId == granteeId) {
            breaches.add(new Breach("SOD-08", "Nobody can approve a role grant for themselves"));
        }
        for (var held : granteeGrants) {
            if (!held.period().overlaps(period)) {
                continue;
            }
            for (var c : conflicts) {
                if (c.involves(roleId, held.roleId())) {
                    breaches.add(new Breach(c.rule(), "Grantee already holds " + held.roleCode()
                            + " for an overlapping period: " + c.description()));
                }
            }
        }
        return breaches;
    }
}
