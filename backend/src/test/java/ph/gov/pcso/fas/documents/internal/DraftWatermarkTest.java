package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** TOR 4.9: a document not yet final prints with its words across the page, escaped. */
class DraftWatermarkTest {

    @Test
    void theWordsGoOverThePageEscaped() {
        var html = DocumentTemplateService.watermark("<table><tr><td>JEV</td></tr></table>", "DRAFT — NOT <APPROVED>");
        assertThat(html).contains("data-watermark=\"DRAFT — NOT &lt;APPROVED&gt;\"").contains("rotate(-30deg)")
                .contains("<table><tr><td>JEV</td></tr></table>").doesNotContain("<APPROVED>");
    }
}
