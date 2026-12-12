package ph.gov.pcso.fas.documents.internal;

import java.util.List;
import org.springframework.context.ApplicationContext;

/** A document's history (the shared timeline) for tests outside this package: each event as "what · who". */
public final class DocumentHistories {

    private DocumentHistories() {
    }

    public static List<String> events(ApplicationContext ctx, List<String> types, List<String> refs) {
        return ctx.getBean(DocumentTimelineService.class).timeline(types, refs).events().stream()
                .map(e -> e.what() + " · " + (e.who() == null ? "" : e.who())).toList();
    }
}
