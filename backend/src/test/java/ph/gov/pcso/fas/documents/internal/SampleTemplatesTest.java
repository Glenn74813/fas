package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Every sample COA-format template is valid and is completely filled by its document type's fields. */
class SampleTemplatesTest {

    @Test
    void samplesAreSafeBalancedAndUseOnlyKnownFields() throws Exception {
        try (var files = Files.list(DocumentFixtures.SAMPLES)) {
            var html = files.filter(p -> p.toString().endsWith(".html")).toList();
            // At least the samples present when this was last checked; each new document type adds its own sample.
            assertThat(html).hasSizeGreaterThanOrEqualTo(90);
            for (var f : html) {
                var body = Files.readString(f);
                assertThat(TemplateRenderer.problems(body)).as(f.toString()).isEmpty();
                var out = TemplateRenderer.render(body, Map.of());
                assertThat(out).as(f.toString()).doesNotContain("{{").doesNotContain("}}");
            }
        }
    }
}
