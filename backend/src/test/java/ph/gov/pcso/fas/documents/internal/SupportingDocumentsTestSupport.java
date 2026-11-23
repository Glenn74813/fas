package ph.gov.pcso.fas.documents.internal;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Files supporting documents as the given user (tests and the demo portal). */
public final class SupportingDocumentsTestSupport {

    private final SupportingDocumentService documents;

    public SupportingDocumentsTestSupport(ApplicationContext ctx) {
        this.documents = ctx.getBean(SupportingDocumentService.class);
    }

    /** Attaches a small synthetic text file as a document of {@code kind}. */
    public void attach(long actor, String ownerType, String ownerRef, String kind) {
        Actors.as(actor, () -> {
            try {
                return documents.attach(ownerType, ownerRef, kind, kind.replaceAll("[^A-Za-z0-9]+", "-").toLowerCase() + ".txt",
                        new ByteArrayInputStream(("Synthetic " + kind + " (test)").getBytes(StandardCharsets.UTF_8)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    public List<String> kinds(long actor, String ownerType, String ownerRef) {
        return Actors.as(actor, () -> documents.list(ownerType, ownerRef)).documents().stream().map(SupportingDocumentService.DocumentView::kind).toList();
    }
}
