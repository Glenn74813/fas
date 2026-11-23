package ph.gov.pcso.fas.identity.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** System clients and their API keys for the demo portal; the keys themselves are discarded (synthetic). */
public final class IdentityDemoSupport {

    private final ApplicationContext ctx;

    public IdentityDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Registers a system client as the security administrator; its ID. */
    public UUID client(long admin, String name) {
        return Actors.as(admin, () -> ctx.getBean(ApiKeyService.class).register(name, null)).id();
    }

    /** Issues a key for the client (the secret is not kept); the key's ID. */
    public UUID key(long admin, UUID client, String name, LocalDate expiresOn) {
        return Actors.as(admin, () -> ctx.getBean(ApiKeyService.class).issue(client, name, expiresOn)).view().id();
    }

    public void revoke(long admin, UUID key, String reason) {
        Actors.as(admin, () -> ctx.getBean(ApiKeyService.class).revoke(key, reason));
    }
}
