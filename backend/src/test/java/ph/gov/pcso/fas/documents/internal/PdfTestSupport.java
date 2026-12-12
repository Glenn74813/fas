package ph.gov.pcso.fas.documents.internal;

import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.context.ApplicationContext;

/** Server-made PDFs of printed documents (increment 133), for tests outside this package. */
public final class PdfTestSupport {

    private PdfTestSupport() {
    }

    /** The HTML of a filled template as the PDF the print endpoint sends. */
    public static byte[] render(String html, String title, String copyLabel) {
        return PdfRenderer.render(html, title, copyLabel);
    }

    /** The PDF's text, page after page. */
    public static String text(byte[] pdf) throws IOException {
        try (var doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    /** The number of pages. */
    public static int pages(byte[] pdf) throws IOException {
        try (var doc = Loader.loadPDF(pdf)) {
            return doc.getNumberOfPages();
        }
    }

    /** A type's template in force today, filled with its synthetic sample (as the template preview shows it); empty when none. */
    public static java.util.Optional<String> sample(ApplicationContext ctx, String documentType) {
        var templates = ctx.getBean(DocumentTemplateService.class);
        var type = templates.types().stream().filter(t -> t.code().equals(documentType)).findFirst().orElseThrow();
        if (type.approvedVersion() == null) {
            return java.util.Optional.empty();
        }
        var body = templates.versions(documentType).stream().filter(v -> v.versionNo() == type.approvedVersion()).findFirst().orElseThrow().body();
        return java.util.Optional.of(templates.preview(documentType, body));
    }

    /** The built-in placeholder formats ({@code resources/documents/placeholders}), each filled with its type's synthetic sample. */
    public static java.util.Map<String, String> placeholders(ApplicationContext ctx) throws IOException {
        var templates = ctx.getBean(DocumentTemplateService.class);
        var out = new java.util.TreeMap<String, String>();
        for (var r : new org.springframework.core.io.support.PathMatchingResourcePatternResolver().getResources("classpath*:documents/placeholders/*.html")) {
            var type = r.getFilename().replace(".html", "");
            var body = r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            out.put(type, DocumentTemplateService.placeholderNote(templates.preview(type, body)));
        }
        return out;
    }

    /** Every document type's code. */
    public static List<String> types(ApplicationContext ctx) {
        return ctx.getBean(DocumentTemplateService.class).types().stream().map(DocumentTemplateService.TypeView::code).toList();
    }
}
