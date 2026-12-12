package ph.gov.pcso.fas.documents.internal;

import com.openhtmltopdf.extend.FSStream;
import com.openhtmltopdf.extend.FSStreamFactory;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FSFontUseCase;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.svgsupport.BatikSVGDrawer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.Document;

/**
 * A printed document made into a PDF on the server (increment 133): the filled template's HTML is parsed as HTML5
 * (templates need not be strict XHTML), laid out with its own CSS by openhtmltopdf and written with Apache PDFBox.
 * <ul>
 * <li>Page size and margins come from the template's {@code @page} rule; without one the page is A4 portrait with 15 mm
 * margins. A check's print offset (the wrapper made by {@link DocumentTemplateService#offset}) moves the fields as in the
 * browser.</li>
 * <li>Fonts are the bundled DejaVu faces ({@code resources/fonts}), embedded as subsets, so the peso sign and accented
 * names print; Arial, Helvetica, Calibri and the generic families map to them, and DejaVu Sans is the last fallback for
 * any other character.</li>
 * <li>Nothing outside the document is loaded: only {@code data:} URIs (the pictures {@link TemplateSafety} allows) are
 * read; network, {@code file:} and {@code jar:} addresses are refused, and scripts, frames and links are dropped.</li>
 * </ul>
 */
final class PdfRenderer {

    /** The page a template without its own {@code @page} prints on; listed first so the template's own rule wins. */
    static final String DEFAULT_PAGE = "@page { size: A4 portrait; margin: 15mm; } body { margin: 0; }";

    private static final String SANS = "DejaVu Sans";
    private static final String SERIF = "DejaVu Serif";
    private static final String MONO = "DejaVu Sans Mono";

    /** Font families the templates and Excel layouts name, mapped to the bundled face that stands in for them. */
    private static final Map<String, List<String>> ALIASES = Map.of(
            SANS, List.of(SANS, "sans-serif", "Arial", "Helvetica", "Arial Narrow", "Calibri", "Carlito", "Segoe UI", "Tahoma", "Verdana", "system-ui",
                    "Aptos", "Liberation Sans"),
            SERIF, List.of(SERIF, "serif", "Times New Roman", "Times", "Cambria", "Georgia", "Book Antiqua", "Liberation Serif"),
            MONO, List.of(MONO, "monospace", "Courier New", "Courier", "Consolas", "Lucida Console", "Liberation Mono"));

    private record Face(String file, int weight, FontStyle style) {
    }

    private static final Map<String, List<Face>> FACES = Map.of(
            SANS, List.of(new Face("DejaVuSans.ttf", 400, FontStyle.NORMAL), new Face("DejaVuSans-Bold.ttf", 700, FontStyle.NORMAL),
                    new Face("DejaVuSans-Oblique.ttf", 400, FontStyle.ITALIC), new Face("DejaVuSans-BoldOblique.ttf", 700, FontStyle.ITALIC)),
            SERIF, List.of(new Face("DejaVuSerif.ttf", 400, FontStyle.NORMAL), new Face("DejaVuSerif-Bold.ttf", 700, FontStyle.NORMAL),
                    new Face("DejaVuSans-Oblique.ttf", 400, FontStyle.ITALIC), new Face("DejaVuSans-BoldOblique.ttf", 700, FontStyle.ITALIC)),
            MONO, List.of(new Face("DejaVuSansMono.ttf", 400, FontStyle.NORMAL), new Face("DejaVuSansMono-Bold.ttf", 700, FontStyle.NORMAL),
                    new Face("DejaVuSansMono.ttf", 400, FontStyle.ITALIC), new Face("DejaVuSansMono-Bold.ttf", 700, FontStyle.ITALIC)));

    private static final Map<String, byte[]> FONT_BYTES = new ConcurrentHashMap<>();

    /** Elements that could load or run something; templates never need them (TemplateSafety refuses them on approval). */
    private static final String DROPPED = "script, noscript, iframe, frame, frameset, object, embed, applet, link, base, meta, form, input, button, "
            + "textarea, select, audio, video, source, track, portal";

    private static final Pattern IMPORT = Pattern.compile("@import[^;]*;?", Pattern.CASE_INSENSITIVE);

    static {
        // PDFBox looks up a stand-in for the standard PDF fonts (e.g. Symbol) among the server's installed fonts, scanning
        // them all and writing a font cache in the home folder. Our PDFs embed their own fonts, so map every such lookup
        // to the bundled DejaVu Sans instead: no system font is read and nothing is written.
        org.apache.pdfbox.pdmodel.font.FontMappers.set(new BundledFontMapper());
        // the layout engine's own log goes to the application's log: its progress notes at debug, problems as warnings
        com.openhtmltopdf.util.XRLog.setLoggerImpl(new Slf4jXrLogger());
    }

    /** openhtmltopdf's logger, writing to SLF4J. */
    private static final class Slf4jXrLogger implements com.openhtmltopdf.util.XRLogger {

        private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(PdfRenderer.class);

        @Override
        public void log(String where, java.util.logging.Level level, String msg) {
            log(where, level, msg, null);
        }

        @Override
        public void log(String where, java.util.logging.Level level, String msg, Throwable th) {
            if (level.intValue() >= java.util.logging.Level.SEVERE.intValue()) {
                LOG.error("{}: {}", where, msg, th);
            } else if (level.intValue() >= java.util.logging.Level.WARNING.intValue()) {
                LOG.warn("{}: {}", where, msg, th);
            } else {
                LOG.debug("{}: {}", where, msg, th);
            }
        }

        @Override
        public void setLevel(String logger, java.util.logging.Level level) {
            // levels are set in the application's logging configuration
        }

        @Override
        public boolean isLogLevelEnabled(com.openhtmltopdf.util.Diagnostic diagnostic) {
            return diagnostic.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue() || LOG.isDebugEnabled();
        }
    }

    private PdfRenderer() {
    }

    /** Answers PDFBox's font lookups with the bundled DejaVu Sans. */
    private static final class BundledFontMapper implements org.apache.pdfbox.pdmodel.font.FontMapper {

        private volatile org.apache.fontbox.ttf.TrueTypeFont font;

        private org.apache.fontbox.ttf.TrueTypeFont font() {
            if (font == null) {
                synchronized (this) {
                    if (font == null) {
                        try {
                            font = new org.apache.fontbox.ttf.TTFParser().parse(new org.apache.pdfbox.io.RandomAccessReadBuffer(PdfRenderer.font("DejaVuSans.ttf")));
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                }
            }
            return font;
        }

        @Override
        public org.apache.pdfbox.pdmodel.font.FontMapping<org.apache.fontbox.ttf.TrueTypeFont> getTrueTypeFont(String baseFont,
                org.apache.pdfbox.pdmodel.font.PDFontDescriptor descriptor) {
            return new org.apache.pdfbox.pdmodel.font.FontMapping<>(font(), true);
        }

        @Override
        public org.apache.pdfbox.pdmodel.font.FontMapping<org.apache.fontbox.FontBoxFont> getFontBoxFont(String baseFont,
                org.apache.pdfbox.pdmodel.font.PDFontDescriptor descriptor) {
            return new org.apache.pdfbox.pdmodel.font.FontMapping<>(font(), true);
        }

        @Override
        public org.apache.pdfbox.pdmodel.font.CIDFontMapping getCIDFont(String baseFont, org.apache.pdfbox.pdmodel.font.PDFontDescriptor descriptor,
                org.apache.pdfbox.pdmodel.font.PDCIDSystemInfo cidSystemInfo) {
            return new org.apache.pdfbox.pdmodel.font.CIDFontMapping(null, font(), true);
        }
    }

    /**
     * The document as PDF bytes.
     *
     * @param html the filled template, as {@link DocumentTemplateService#print} returns it (a fragment or a whole page)
     * @param title the PDF's title (document properties)
     * @param copyLabel the copy's label (ORIGINAL, REPRINT — COPY n, or a draft's); added above the document when the
     *        template does not print it itself, so every PDF says which copy it is
     */
    static byte[] render(String html, String title, String copyLabel) {
        var doc = prepare(html, title, copyLabel);
        var out = new ByteArrayOutputStream();
        try {
            var builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.withProducer("PCSO Financial Accounting System");
            builder.withW3cDocument(new W3CDom().fromJsoup(doc), "about:blank");
            // nothing outside the document: only embedded data: pictures are read, before and after resolving
            builder.useExternalResourceAccessControl((uri, type) -> isData(uri), ExternalResourceControlPriority.RUN_BEFORE_RESOLVING_URI);
            builder.useExternalResourceAccessControl((uri, type) -> isData(uri), ExternalResourceControlPriority.RUN_AFTER_RESOLVING_URI);
            builder.useUriResolver((base, uri) -> isData(uri) ? uri : null);
            builder.useHttpStreamImplementation(REFUSED);
            builder.useProtocolsStreamImplementation(REFUSED, "http", "https", "file", "jar", "ftp", "classpath");
            builder.useSVGDrawer(new BatikSVGDrawer(BatikSVGDrawer.SvgScriptMode.SECURE, BatikSVGDrawer.SvgExternalResourceMode.SECURE));
            fonts(builder);
            builder.toStream(out);
            builder.run();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** The parsed page: unsafe elements dropped, the default page rule first, a title, and the copy label when missing. */
    static Document prepare(String html, String title, String copyLabel) {
        var doc = Jsoup.parse(html == null ? "" : html);
        doc.select(DROPPED).remove();
        doc.select("[srcset], [srcdoc]").removeAttr("srcset").removeAttr("srcdoc");
        for (var img : doc.select("img[src]")) {
            if (!isData(img.attr("src"))) {
                img.removeAttr("src");
            }
        }
        for (var style : doc.select("style")) {
            var css = style.data();
            if (IMPORT.matcher(css).find()) {
                style.text("");
                style.appendChild(new org.jsoup.nodes.DataNode(IMPORT.matcher(css).replaceAll("")));
            }
        }
        // the layout engine reads style sheets from the head only; a template's <style> sits in the body (or inside the
        // print-offset and watermark wrappers), so move each one to the head, in order
        for (var style : doc.body().select("style")) {
            doc.head().appendChild(style);
        }
        doc.charset(java.nio.charset.StandardCharsets.UTF_8);
        doc.head().prependElement("style").appendChild(new org.jsoup.nodes.DataNode(DEFAULT_PAGE));
        doc.title(title == null ? "" : title);
        if (copyLabel != null && !copyLabel.isBlank() && !doc.body().text().contains(copyLabel)) {
            doc.body().prependElement("div").attr("data-copy-label", "true").attr("style", "font:7pt 'DejaVu Sans',sans-serif;text-align:right;margin:0 0 2mm")
                    .text(copyLabel);
        }
        return doc;
    }

    private static final Pattern WATERMARK = Pattern.compile("data-watermark=\"([^\"]*)\"");

    /** The copy's label as {@link DocumentTemplateService#print} gives it to the template (a draft's from its watermark). */
    static String copyLabel(DocumentTemplateService.Printed p) {
        var draft = WATERMARK.matcher(p.html() == null ? "" : p.html());
        if (!p.reprint() && draft.find()) {
            return org.jsoup.parser.Parser.unescapeEntities(draft.group(1), true) + " — DRAFT COPY " + p.copyNo();
        }
        return p.reprint() ? "REPRINT — COPY " + p.copyNo() : "ORIGINAL";
    }

    /** The download's name: the document type and date, and the copy when it is a reprint, e.g. {@code STALE_CHECKS_LIST_2026-12-11.pdf}. */
    static String fileName(DocumentTemplateService.Printed p) {
        var date = p.documentDate() == null ? "" : "_" + p.documentDate();
        var copy = p.reprint() ? "_REPRINT-COPY-" + p.copyNo() : p.copyNo() > 1 ? "_COPY-" + p.copyNo() : "";
        return p.documentType().replaceAll("[^A-Za-z0-9_-]", "_") + date + copy + ".pdf";
    }

    private static boolean isData(String uri) {
        return uri != null && uri.regionMatches(true, 0, "data:", 0, 5);
    }

    private static void fonts(PdfRendererBuilder builder) {
        FACES.forEach((family, faces) -> {
            for (var alias : ALIASES.get(family)) {
                for (var face : faces) {
                    builder.useFont(() -> new ByteArrayInputStream(font(face.file())), alias, face.weight(), face.style(), true,
                            EnumSet.of(FSFontUseCase.DOCUMENT, FSFontUseCase.SVG));
                }
            }
        });
        // any character the chosen face lacks (or a family not listed above) falls back to DejaVu Sans
        builder.useFont(() -> new ByteArrayInputStream(font("DejaVuSans.ttf")), SANS + " Fallback", 400, FontStyle.NORMAL, true,
                EnumSet.of(FSFontUseCase.FALLBACK_FINAL));
    }

    private static byte[] font(String file) {
        return FONT_BYTES.computeIfAbsent(file, f -> {
            try (InputStream in = PdfRenderer.class.getClassLoader().getResourceAsStream("fonts/" + f)) {
                if (in == null) {
                    throw new IllegalStateException("Font not bundled: fonts/" + f);
                }
                return in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** Answers every request outside the document with nothing. */
    private static final FSStreamFactory REFUSED = url -> new FSStream() {
        @Override
        public InputStream getStream() {
            return null;
        }

        @Override
        public Reader getReader() {
            return null;
        }
    };
}
