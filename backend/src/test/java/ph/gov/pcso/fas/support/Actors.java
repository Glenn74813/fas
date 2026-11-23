package ph.gov.pcso.fas.support;

import java.util.UUID;
import java.util.function.Supplier;
import ph.gov.pcso.fas.shared.context.RequestContext;

/** Runs test code as a given FAS user, the way {@code IdentityContextFilter} does for real requests. */
public final class Actors {

    private Actors() {
    }

    public static <T> T as(long userId, Supplier<T> work) {
        var previous = RequestContext.current();
        RequestContext.set(RequestContext.forRequest(UUID.randomUUID().toString(), "127.0.0.1", "integration-test", null)
                .withActor(userId, null, "user-" + userId));
        try {
            return work.get();
        } finally {
            RequestContext.set(previous);
        }
    }

    public static void as(long userId, Runnable work) {
        as(userId, () -> {
            work.run();
            return null;
        });
    }
}
