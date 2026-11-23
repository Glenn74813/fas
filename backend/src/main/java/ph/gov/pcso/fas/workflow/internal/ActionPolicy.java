package ph.gov.pcso.fas.workflow.internal;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * Who may act on an approval task, and on whose authority (F §4-§5). Pure: callers supply the facts.
 *
 * <p>The caller may act in their own right, or as delegate of a delegator whose authority covers the task. Either
 * way, both people are checked against the separation-of-duties rules:
 * <ul>
 *   <li>SOD-01: neither may be the initiator;
 *   <li>excluded people (e.g. the grantee of a role grant, SOD-08) may not act;
 *   <li>SOD-02: neither may have acted, in any capacity, on an earlier step of the same instance;
 *   <li>a task assigned to a person can be taken only by that person or their delegate.
 * </ul>
 */
final class ActionPolicy {

    private ActionPolicy() {
    }

    record Facts(long actor, long initiator, Set<Long> excluded, Collection<Long> earlierActors, Long assignedUser) {
    }

    /** Ways the actor could act: on their own authority, or for each delegator with an active delegation. */
    interface Authority {
        boolean holds(long userId);
    }

    sealed interface Decision permits Allowed, Refused {
    }

    /** {@code onBehalfOf} is the delegator, or null when acting in one's own right. */
    record Allowed(Long onBehalfOf) implements Decision {
    }

    record Refused(String rule, String message) implements Decision {
    }

    static Decision decide(Facts f, Authority authority, Collection<Long> delegators) {
        var own = check(f, f.actor(), null, authority);
        if (own instanceof Allowed) {
            return own;
        }
        for (long delegator : delegators) {
            var viaDelegation = check(f, delegator, delegator, authority);
            if (viaDelegation instanceof Allowed) {
                return viaDelegation;
            }
        }
        return own; // report why the actor cannot act in their own right
    }

    private static Decision check(Facts f, long principal, Long onBehalfOf, Authority authority) {
        for (long person : onBehalfOf == null ? Set.of(f.actor()) : Set.of(f.actor(), principal)) {
            if (person == f.initiator()) {
                return new Refused("SOD-01", "The initiator of a document cannot approve it, directly or as a delegate");
            }
            if (f.excluded().contains(person)) {
                return new Refused("SOD-08", "This person is excluded from acting on this document");
            }
            if (f.earlierActors().contains(person)) {
                return new Refused("SOD-02", "One person cannot act on two approval levels of the same document");
            }
        }
        if (f.assignedUser() != null && f.assignedUser() != principal) {
            return new Refused("ASSIGNED_ELSEWHERE", "The task is assigned to someone else");
        }
        if (!authority.holds(principal)) {
            return new Refused("NO_AUTHORITY", onBehalfOf == null
                    ? "You do not hold the approval authority this step requires"
                    : "The delegator does not hold the approval authority this step requires");
        }
        return new Allowed(onBehalfOf);
    }

    static Optional<Refused> refusal(Decision d) {
        return d instanceof Refused r ? Optional.of(r) : Optional.empty();
    }
}
