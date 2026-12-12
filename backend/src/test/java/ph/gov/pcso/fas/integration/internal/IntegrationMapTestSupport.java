package ph.gov.pcso.fas.integration.internal;

import java.util.List;
import org.springframework.context.ApplicationContext;

/** Test access to the integration map (TOR 9.1) for integration tests and demo data in other packages. */
public final class IntegrationMapTestSupport {

    /** A flow as the map shows it. */
    public record Flow(String code, String status, java.time.Instant lastRun, long runs, long errors, String consistency, String lastError) {
    }

    /** A connection with another system as the map shows it. */
    public record External(String code, String state, long runs, long errors, long pending) {
    }

    public record Map(List<Flow> flows, List<External> external) {
    }

    private IntegrationMapTestSupport() {
    }

    public static Map map(ApplicationContext ctx, boolean consistency) {
        var m = ctx.getBean(IntegrationMapService.class).map(null, consistency);
        return new Map(m.flows().stream().map(f -> new Flow(f.code(), f.status(), f.lastRun(), f.runs(), f.errors(), f.consistency(), f.lastError()))
                .toList(), m.external().stream().map(e -> new External(e.code(), e.state(), e.runs(), e.errors(), e.pending())).toList());
    }

    /** The codes of every flow in the catalogue. */
    public static List<String> flowCodes() {
        return IntegrationMapService.FLOWS.stream().map(IntegrationMapService.Flow::code).toList();
    }
}
