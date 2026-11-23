package ph.gov.pcso.fas.documents.internal;

import java.util.Map;
import org.springframework.context.ApplicationContext;

/** The CSV and Excel exports of a document, for tests outside this package. */
public final class DocumentExports {

    private DocumentExports() {
    }

    public static String csv(ApplicationContext ctx, String type, String ref, Map<String, String> params) {
        return ctx.getBean(DocumentTemplateService.class).export(type, ref, params).content();
    }

    /** The document in its Excel layout (.xlsx bytes). */
    public static byte[] excel(ApplicationContext ctx, String type, String ref, Map<String, String> params) {
        return ctx.getBean(DocumentTemplateService.class).excel(type, ref, params).content();
    }

    /** Every text cell of a workbook, for assertions. */
    public static java.util.List<String> texts(byte[] xlsx) {
        try {
            return ExcelLayoutsTest.texts(xlsx);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
