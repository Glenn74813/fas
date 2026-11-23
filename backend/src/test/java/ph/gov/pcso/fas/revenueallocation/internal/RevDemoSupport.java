package ph.gov.pcso.fas.revenueallocation.internal;

import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Revenue allocation actions for the local demo portal ({@code localportal.ReceivablesDemo}), as the given user. */
public final class RevDemoSupport {

    private final GameService games;

    public RevDemoSupport(ApplicationContext ctx) {
        this.games = ctx.getBean(GameService.class);
    }

    /** Creates the game with its display name and product line. */
    public void game(long actor, String code, String name, String productLine) {
        Actors.as(actor, () -> games.create(code, name, productLine));
    }
}
