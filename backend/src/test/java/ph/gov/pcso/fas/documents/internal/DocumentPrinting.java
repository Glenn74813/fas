package ph.gov.pcso.fas.documents.internal;

import java.util.Map;
import org.springframework.context.ApplicationContext;

/** Prints a document through its approved template, for tests outside this package. */
public final class DocumentPrinting {

    private DocumentPrinting() {
    }

    /** The rendered HTML of one copy (logged like any other print). */
    public static String print(ApplicationContext ctx, String type, String ref, Map<String, String> params) {
        return ctx.getBean(DocumentTemplateService.class).print(type, ref, params).html();
    }
}
