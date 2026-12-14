package ph.gov.pcso.fas.shared.security;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The offices and funds whose records a user may see or act on with one permission today (TOR 27.2.10 least privilege,
 * F-security-model §1 rule 3). Head-office staff hold the permission without an office limit ({@link #all()}); a branch
 * user holds it for their branch (and, with descendants, its satellite offices); a region head for the region's units.
 *
 * <p>Each {@link Reach} is one grant: a set of offices (null = every office) and a fund (null = every fund). Reaches
 * are kept apart rather than merged, so a grant for branch A in the Prize Fund and one for branch B in the Charity Fund
 * never let the user see branch A's Charity Fund records.
 */
public record DataScope(boolean everything, List<Reach> reaches) {

    private static final DataScope ALL = new DataScope(true, List.of());
    private static final DataScope NONE = new DataScope(false, List.of());

    public DataScope {
        reaches = List.copyOf(reaches);
    }

    /** One grant's reach: {@code orgUnitIds} null means every office, {@code fundCode} null means every fund. */
    public record Reach(Set<Long> orgUnitIds, String fundCode) {
        public Reach {
            orgUnitIds = orgUnitIds == null ? null : Set.copyOf(orgUnitIds);
        }

        public boolean allows(Long orgUnitId, String fund) {
            boolean unitOk = orgUnitIds == null || (orgUnitId != null && orgUnitIds.contains(orgUnitId));
            boolean fundOk = fundCode == null || fundCode.equals(fund);
            return unitOk && fundOk;
        }
    }

    public static DataScope all() {
        return ALL;
    }

    public static DataScope none() {
        return NONE;
    }

    public static DataScope of(List<Reach> reaches) {
        if (reaches.isEmpty()) {
            return NONE;
        }
        if (reaches.stream().anyMatch(r -> r.orgUnitIds() == null && r.fundCode() == null)) {
            return ALL;
        }
        return new DataScope(false, reaches);
    }

    /** True when the user holds the permission for no office at all. */
    public boolean isEmpty() {
        return !everything && reaches.isEmpty();
    }

    /** Whether a record of {@code orgUnitId} in {@code fundCode} is inside the scope (either may be null when the record has none). */
    public boolean allows(Long orgUnitId, String fundCode) {
        return everything || reaches.stream().anyMatch(r -> r.allows(orgUnitId, fundCode));
    }

    /** Whether a record of {@code orgUnitId} is inside the scope for at least one fund. */
    public boolean allowsUnit(Long orgUnitId) {
        return everything || reaches.stream().anyMatch(r -> r.orgUnitIds() == null || (orgUnitId != null && r.orgUnitIds().contains(orgUnitId)));
    }

    /** A report's offices (null = all) and fund (null = all) after narrowing to the scope. */
    public record Narrowed(Set<Long> orgUnitIds, String fundCode) {
    }

    /**
     * Narrows a report's chosen offices ({@code units}, null = all) and fund ({@code fund}, null = all) to the scope,
     * for reports that read balances by a set of offices (trial balances, statements, budget reports). Exact: with a fund
     * chosen, only the grants that cover that fund count. A user whose grants differ by fund must choose a fund
     * (RuleViolation CHOOSE_FUND), unless all of them name the same fund, which is then used. An empty set means no
     * office: the report shows nothing.
     */
    public Narrowed narrow(Set<Long> units, String fund) {
        if (everything) {
            return new Narrowed(units, fund);
        }
        if (fund == null && reaches.stream().anyMatch(r -> r.fundCode() != null)) {
            var funds = reaches.stream().map(Reach::fundCode).distinct().toList();
            if (funds.size() == 1) {
                fund = funds.get(0);
            } else {
                throw new ph.gov.pcso.fas.shared.error.Errors.RuleViolation("CHOOSE_FUND",
                        "Choose a fund: your access to offices differs from fund to fund");
            }
        }
        final var chosen = fund;
        var applicable = reaches.stream().filter(r -> r.fundCode() == null || r.fundCode().equals(chosen)).toList();
        Set<Long> allowed = new HashSet<>();
        for (var r : applicable) {
            if (r.orgUnitIds() == null) {
                allowed = null;
                break;
            }
            allowed.addAll(r.orgUnitIds());
        }
        Set<Long> out;
        if (allowed == null) {
            out = units;
        } else if (units == null) {
            out = Set.copyOf(allowed);
        } else {
            var both = new HashSet<>(units);
            both.retainAll(allowed);
            out = Set.copyOf(both);
        }
        return new Narrowed(out, chosen);
    }

    /**
     * Every office the scope reaches, for office pickers and default report filters; null when some grant reaches every
     * office (head office, or a grant limited only by fund).
     */
    public Set<Long> orgUnitIds() {
        if (everything) {
            return null;
        }
        var out = new HashSet<Long>();
        for (var r : reaches) {
            if (r.orgUnitIds() == null) {
                return null;
            }
            out.addAll(r.orgUnitIds());
        }
        return Set.copyOf(out);
    }
}
