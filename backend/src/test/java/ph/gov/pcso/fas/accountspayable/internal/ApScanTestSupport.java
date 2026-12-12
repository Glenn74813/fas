package ph.gov.pcso.fas.accountspayable.internal;

import java.util.List;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** The scan field's look-up (TOR 11.10), for tests outside this package: the screens each match opens, as {@code user}. */
public final class ApScanTestSupport {

    private ApScanTestSupport() {
    }

    public static List<String> links(ApplicationContext ctx, long user, String code) {
        return Actors.as(user, () -> ctx.getBean(ApScanService.class).scan(code)).stream().map(ApScanService.Match::link).toList();
    }
}
