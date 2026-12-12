package localportal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;
import ph.gov.pcso.fas.documents.internal.PdfTestSupport;
import ph.gov.pcso.fas.support.Actors;

/**
 * Increment 133: every printed form can be downloaded as a PDF made on the server. Through the print endpoint, a Journal
 * Entry Voucher (PCSO's Excel layout of the COA form) and the list of stale checks come back as PDFs, each a logged copy
 * (ORIGINAL, then REPRINT — COPY n, printed on the PDF) and audited like the browser print. And every template in force in
 * the demo, and every built-in placeholder format, makes a PDF without error. Same context as {@link DemoDataIT}, so the
 * demo data is loaded once for both.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
@Tag("TOR-1.22")
class DemoPdfIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    @Autowired
    WebApplicationContext web;

    private long user() {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", DemoContext.ALL_ROLES_USER).query(Long.class).single();
    }

    @Test
    void formsDownloadAsPdfThroughThePrintEndpointAndEachCopyIsLogged() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(web).apply(springSecurity()).build();
        var user = user();
        var oid = jdbc.sql("SELECT entra_oid FROM iam.fas_user WHERE id = :id").param("id", user).query(String.class).single();
        var as = oidcLogin().idToken(t -> t.claim("oid", oid.toLowerCase()).subject("sub-" + user));
        var jev = jdbc.sql("SELECT TOP 1 public_id FROM acct.journal WHERE status = 'POSTED' AND journal_no IS NOT NULL ORDER BY id DESC")
                .query(String.class).single().toLowerCase();
        var jevNo = jdbc.sql("SELECT journal_no FROM acct.journal WHERE public_id = :id").param("id", jev).query(String.class).single();
        var asOf = LocalDate.now(ZoneId.of("Asia/Manila")).minusDays(1).toString();
        record Doc(String type, String ref, Map<String, String> params, String[] texts) {
        }
        for (var d : new Doc[] {new Doc("JOURNAL_ENTRY_VOUCHER", jev, Map.of(), new String[] {"JOURNAL ENTRY VOUCHER", jevNo}),
            new Doc("STALE_CHECKS_LIST", asOf, Map.of("bank", "HO-DSB-01"), new String[] {"LIST OF STALE CHECKS", "Demo layout"})}) {
            int before = copies(d.type(), d.ref());
            var body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("documentType", d.type(), "ref", d.ref(), "params", d.params()));
            // asked with ?format=pdf (the print dialog's download), then with Accept: application/pdf
            var first = mvc.perform(post("/api/v1/documents/print").param("format", "pdf").with(as).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isOk()).andReturn().getResponse();
            var second = mvc.perform(post("/api/v1/documents/print").accept(MediaType.APPLICATION_PDF).with(as).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn().getResponse();
            int n = 0;
            for (var res : new org.springframework.mock.web.MockHttpServletResponse[] {first, second}) {
                n++;
                int copy = before + n;
                assertThat(res.getContentType()).as(d.type()).startsWith(MediaType.APPLICATION_PDF_VALUE);
                assertThat(res.getHeader("Content-Disposition")).as(d.type()).contains("attachment").contains(d.type() + "_").contains(".pdf");
                var pdf = res.getContentAsByteArray();
                assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
                var text = PdfTestSupport.text(pdf);
                assertThat(text).as(d.type()).contains(d.texts()).contains(copy == 1 ? "ORIGINAL" : "REPRINT — COPY " + copy);
                review(d.type() + "-copy" + copy, pdf);
            }
            // two prints, two copies in the log, one audit entry each, the first an original when the document was never printed before
            assertThat(copies(d.type(), d.ref())).isEqualTo(before + 2);
            var audited = jdbc.sql("""
                    SELECT action FROM aud.audit_event WHERE module = 'documents' AND object_type = :t AND object_id = :r
                        AND action IN ('DOCUMENT_PRINTED', 'DOCUMENT_REPRINTED') ORDER BY id""").param("t", d.type()).param("r", d.ref()).query(String.class).list();
            assertThat(audited).hasSize(before + 2);
            assertThat(audited.get(before + 1)).isEqualTo("DOCUMENT_REPRINTED");
            assertThat(audited.get(before)).isEqualTo(before == 0 ? "DOCUMENT_PRINTED" : "DOCUMENT_REPRINTED");
        }
        // the JSON print is unchanged
        var json = mvc.perform(post("/api/v1/documents/print").with(as).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentType\":\"STALE_CHECKS_LIST\",\"ref\":\"" + asOf + "\",\"params\":{\"bank\":\"HO-DSB-01\"}}")).andExpect(status().isOk())
                .andReturn().getResponse();
        assertThat(json.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(json.getContentAsString()).contains("\"copyNo\"");
    }

    @Test
    void everyTemplateInForceAndEveryPlaceholderFormatMakesAPdf() throws Exception {
        var user = user();
        var failures = new TreeMap<String, String>();
        var made = new TreeMap<String, Integer>();
        Actors.as(user, () -> {
            for (var type : PdfTestSupport.types(ctx)) {
                try {
                    var html = PdfTestSupport.sample(ctx, type);
                    if (html.isPresent()) {
                        made.put(type, render(type, html.get(), failures));
                    }
                } catch (RuntimeException e) {
                    failures.put(type, "fill: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                }
            }
            try {
                PdfTestSupport.placeholders(ctx).forEach((type, html) -> made.put("placeholder " + type, render("placeholder-" + type, html, failures)));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            return null;
        });
        assertThat(failures).isEmpty();
        // the sample templates approved in the demo (docs/samples/coa-templates) and the placeholder formats
        assertThat(made).hasSizeGreaterThanOrEqualTo(90);
        assertThat(made.values()).allMatch(pages -> pages >= 1);
    }

    private int render(String name, String html, Map<String, String> failures) {
        try {
            var pdf = PdfTestSupport.render(html, name, "SAMPLE — NOT A VALID DOCUMENT");
            review(name, pdf);
            var text = PdfTestSupport.text(pdf);
            if (text.isBlank()) {
                failures.put(name, "no text in the PDF");
            }
            return PdfTestSupport.pages(pdf);
        } catch (Exception e) {
            failures.put(name, "pdf: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return 0;
        }
    }

    private int copies(String type, String ref) {
        return jdbc.sql("SELECT COUNT(*) FROM doc.print_log WHERE document_type = :t AND document_ref = :r AND draft_copy = 0").param("t", type)
                .param("r", ref).query(Integer.class).single();
    }

    /** With -Dfas.pdf.review=<folder>, each PDF is written there to look at. */
    private static void review(String name, byte[] pdf) {
        var dir = System.getProperty("fas.pdf.review");
        if (dir == null || dir.isBlank()) {
            return;
        }
        try {
            Files.createDirectories(Path.of(dir));
            Files.write(Path.of(dir, name + ".pdf"), pdf);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
