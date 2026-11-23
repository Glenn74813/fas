package ph.gov.pcso.fas.shared.time;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.Function;

/**
 * An inclusive date range {@code [from, to]}; {@code to == null} means open-ended. Used for every effective-dated
 * record (org structure, role grants, configuration, allocation rules) so the "which version applies on date D"
 * rule is written once.
 */
public record EffectivePeriod(LocalDate from, LocalDate to) {

    public EffectivePeriod {
        if (from == null) {
            throw new IllegalArgumentException("Effective-from date is required");
        }
        if (to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("Effective-to " + to + " is before effective-from " + from);
        }
    }

    public static EffectivePeriod openFrom(LocalDate from) {
        return new EffectivePeriod(from, null);
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(from) && (to == null || !date.isAfter(to));
    }

    public boolean overlaps(EffectivePeriod other) {
        var thisEndsBeforeOther = to != null && to.isBefore(other.from);
        var otherEndsBeforeThis = other.to != null && other.to.isBefore(from);
        return !thisEndsBeforeOther && !otherEndsBeforeThis;
    }

    /**
     * The single element whose period contains {@code date}. Fails loudly if periods overlap on that date, because
     * overlapping versions mean the data is corrupt, not that either answer is acceptable.
     */
    public static <T> Optional<T> resolve(Collection<T> versions, Function<T, EffectivePeriod> period, LocalDate date) {
        var matches = versions.stream().filter(v -> period.apply(v).contains(date))
                .sorted(Comparator.comparing(v -> period.apply(v).from())).toList();
        if (matches.size() > 1) {
            throw new IllegalStateException(matches.size() + " versions are effective on " + date);
        }
        return matches.stream().findFirst();
    }
}
