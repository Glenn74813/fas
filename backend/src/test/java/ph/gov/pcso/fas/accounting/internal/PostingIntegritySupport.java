package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Demo and test access to the posting exceptions log (increment 66). */
public final class PostingIntegritySupport {

    private final PostingExceptions exceptions;

    public PostingIntegritySupport(ApplicationContext ctx) {
        this.exceptions = ctx.getBean(PostingExceptions.class);
    }

    /** The IDs of the open exceptions whose source reference is {@code sourceRef}. */
    public List<UUID> open(long reader, String sourceRef) {
        return Actors.as(reader, () -> exceptions.list("OPEN", null, null)).items().stream().filter(e -> sourceRef.equals(e.sourceRef()))
                .map(PostingExceptions.ExceptionView::id).toList();
    }

    public void resolve(long resolver, UUID id, String note) {
        Actors.as(resolver, () -> exceptions.resolve(id, note));
    }
}
