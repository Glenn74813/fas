package ph.gov.pcso.fas.shared.context;

import java.util.UUID;

/**
 * Who is acting and from where, for the current thread. Populated by {@link RequestContextFilter} (network data)
 * and by the identity module once the user is resolved (actor). Read by the audit module so it does not depend
 * on identity.
 *
 * <p>Outside a request (scheduled jobs) the context is {@link #system(String)} so audit records never have a
 * blank actor.
 */
public final class RequestContext {

    private static final ThreadLocal<RequestContext> CURRENT = new ThreadLocal<>();
    private static final RequestContext NONE = new RequestContext(null, null, null, null, null, null, null);

    private final String correlationId;
    private final String clientIp;
    private final String userAgent;
    private final String sessionRef;
    private final Long actorUserId;
    private final UUID actorOid;
    private final String actorName;

    private RequestContext(String correlationId, String clientIp, String userAgent, String sessionRef,
            Long actorUserId, UUID actorOid, String actorName) {
        this.correlationId = correlationId;
        this.clientIp = clientIp;
        this.userAgent = userAgent;
        this.sessionRef = sessionRef;
        this.actorUserId = actorUserId;
        this.actorOid = actorOid;
        this.actorName = actorName;
    }

    public static RequestContext current() {
        var ctx = CURRENT.get();
        return ctx == null ? NONE : ctx;
    }

    public static RequestContext forRequest(String correlationId, String clientIp, String userAgent, String sessionRef) {
        return new RequestContext(correlationId, clientIp, userAgent, sessionRef, null, null, null);
    }

    /** Context for background work; {@code jobName} becomes the actor name in audit records. */
    public static RequestContext system(String jobName) {
        return new RequestContext(UUID.randomUUID().toString(), null, null, null, null, null, "system:" + jobName);
    }

    public RequestContext withActor(long userId, UUID oid, String name) {
        return new RequestContext(correlationId, clientIp, userAgent, sessionRef, userId, oid, name);
    }

    public static void set(RequestContext ctx) {
        CURRENT.set(ctx);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public String correlationId() {
        return correlationId;
    }

    public String clientIp() {
        return clientIp;
    }

    public String userAgent() {
        return userAgent;
    }

    public String sessionRef() {
        return sessionRef;
    }

    public Long actorUserId() {
        return actorUserId;
    }

    public UUID actorOid() {
        return actorOid;
    }

    public String actorName() {
        return actorName;
    }
}
