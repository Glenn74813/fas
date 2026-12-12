package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Increment 133: a filled template made into a PDF on the server, with the peso sign, tables, page size and copy label. */
class PdfRendererTest {

    /** A 1x1 red PNG. */
    private static final String PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==";

    @Test
    void aTemplateWithThePesoSignAndATablePrintsItsText() throws Exception {
        var html = """
                <!-- a fragment, not XHTML: unclosed cells and a bare <br> -->
                <style>.f { font-family: Arial, Helvetica, sans-serif; font-size: 10px } .f td { border: 1px solid #000 }</style>
                <div class="f">
                  <h3>LIST OF STALE CHECKS</h3>
                  <img alt="PCSO" src="%s" width="20" height="20">
                  <table>
                    <tr><th>Check No.<th>Payee<th>Amount
                    <tr><td>0001234<td>Juan Dela Cruz Señor<td>₱ 1,234.50
                    <tr><td>0001235<td>Peña Trading — branch<td>₱ 99,000.00
                  </table>
                  <p>Total ₱ 100,234.50<br>Prepared by Ben Accountant</p>
                </div>""".formatted(PNG);
        var pdf = PdfRenderer.render(html, "Stale checks", "ORIGINAL");
        try (var doc = Loader.loadPDF(pdf)) {
            var text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("LIST OF STALE CHECKS").contains("₱ 1,234.50").contains("₱ 99,000.00").contains("Total ₱ 100,234.50")
                    .contains("Juan Dela Cruz Señor").contains("Peña Trading — branch").contains("Prepared by Ben Accountant");
            // the template has no {{copyLabel}}, so the label is added above it
            assertThat(text).contains("ORIGINAL");
            assertThat(doc.getDocumentInformation().getTitle()).isEqualTo("Stale checks");
            // no @page in the template: A4 portrait
            var box = doc.getPage(0).getMediaBox();
            assertThat(box.getWidth()).isCloseTo(595.3f, org.assertj.core.data.Offset.offset(1f));
            assertThat(box.getHeight()).isCloseTo(841.9f, org.assertj.core.data.Offset.offset(1f));
            assertThat(fontsEmbedded(doc)).isTrue();
            assertThat(images(doc)).isEqualTo(1);
        }
    }

    @Test
    void theTemplatesPageRuleSetsSizeAndTheCopyLabelIsNotRepeated() throws Exception {
        var html = """
                <style>@page { size: 8in 3.5in; margin: 5mm }</style>
                <div style="text-align:right">REPRINT — COPY 3</div>
                <div data-print-offset="2;3" style="position:relative;top:2mm;left:3mm"><b>PAY TO THE ORDER OF</b> Demo Supplier Inc. ₱ 5,000.00</div>""";
        var pdf = PdfRenderer.render(html, "Check", "REPRINT — COPY 3");
        try (var doc = Loader.loadPDF(pdf)) {
            var box = doc.getPage(0).getMediaBox();
            assertThat(box.getWidth()).isCloseTo(576f, org.assertj.core.data.Offset.offset(1f));
            assertThat(box.getHeight()).isCloseTo(252f, org.assertj.core.data.Offset.offset(1f));
            var text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("PAY TO THE ORDER OF").contains("₱ 5,000.00");
            assertThat(text.split("REPRINT — COPY 3", -1)).hasSize(2);
        }
    }

    @Test
    void nothingOutsideTheDocumentIsFetched() throws Exception {
        var hits = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            hits.incrementAndGet();
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        server.start();
        var secret = Files.createTempFile("fas-pdf", ".css");
        try {
            Files.writeString(secret, "body { color: red }");
            var base = "http://127.0.0.1:" + server.getAddress().getPort();
            var html = """
                    <link rel="stylesheet" href="%1$s/a.css">
                    <style>@import url("%1$s/b.css"); @import url("%2$s"); .x { background: url("%1$s/c.png") }
                      @font-face { font-family: Evil; src: url("%1$s/d.ttf") }</style>
                    <base href="%1$s/">
                    <div class="x" style="font-family:Evil">Safe text</div>
                    <img src="%1$s/e.png"><img src="%2$s"><img src="relative.png">
                    <iframe src="%1$s/f.html"></iframe><object data="%1$s/g"></object>
                    <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="10" height="10">
                      <image xlink:href="%1$s/h.png" width="10" height="10"/><rect width="5" height="5"/></svg>
                    """.formatted(base, secret.toUri());
            var pdf = PdfRenderer.render(html, "x", null);
            try (var doc = Loader.loadPDF(pdf)) {
                assertThat(new PDFTextStripper().getText(doc)).contains("Safe text");
            }
            assertThat(hits.get()).as("requests to the network").isZero();
        } finally {
            server.stop(0);
            Files.deleteIfExists(secret);
        }
    }

    @Test
    void copyLabelsAndFileNamesFollowThePrintLog() {
        var day = LocalDate.of(2026, 12, 11);
        var original = new DocumentTemplateService.Printed("STALE_CHECKS_LIST", "today", "List", 1, 1, false, "<p>x</p>", false, day, day);
        assertThat(PdfRenderer.copyLabel(original)).isEqualTo("ORIGINAL");
        assertThat(PdfRenderer.fileName(original)).isEqualTo("STALE_CHECKS_LIST_2026-12-11.pdf");
        var reprint = new DocumentTemplateService.Printed("DISBURSEMENT_VOUCHER", "x", "DV", 1, 2, true, "<p>x</p>", false, day, day);
        assertThat(PdfRenderer.copyLabel(reprint)).isEqualTo("REPRINT — COPY 2");
        assertThat(PdfRenderer.fileName(reprint)).isEqualTo("DISBURSEMENT_VOUCHER_2026-12-11_REPRINT-COPY-2.pdf");
        var draft = new DocumentTemplateService.Printed("DISBURSEMENT_VOUCHER", "x", "DV", 1, 1, false,
                DocumentTemplateService.watermark("<p>x</p>", "NOT APPROVED & UNSIGNED"), false, day, day);
        assertThat(PdfRenderer.copyLabel(draft)).isEqualTo("NOT APPROVED & UNSIGNED — DRAFT COPY 1");
    }

    private static boolean fontsEmbedded(PDDocument doc) throws Exception {
        for (var page : doc.getPages()) {
            for (var name : page.getResources().getFontNames()) {
                var font = page.getResources().getFont(name);
                if (!font.isEmbedded()) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int images(PDDocument doc) throws Exception {
        int n = 0;
        for (var page : doc.getPages()) {
            for (var name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject) {
                    n++;
                }
            }
        }
        return n;
    }
}
