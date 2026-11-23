package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TemplateRendererTest {

    @Test
    void fillsFieldsRepeatsLinesAndEscapes() {
        var html = TemplateRenderer.render("<h1>{{entity.name}}</h1>{{#lines}}<tr><td>{{account}}</td><td>{{debit}}</td><td>{{no}}</td></tr>{{/lines}}"
                + "{{^lines}}<p>none</p>{{/lines}}{{#approved}}<b>approved by {{approver}}</b>{{/approved}}",
                Map.of("entity", Map.of("name", "A & B <Office>"), "no", "JEV-1", "approved", true, "approver", "Carla",
                        "lines", List.of(Map.of("account", "1-01", "debit", "1,000.00"), Map.of("account", "3-01", "debit", ""))));
        assertThat(html).isEqualTo("<h1>A &amp; B &lt;Office&gt;</h1><tr><td>1-01</td><td>1,000.00</td><td>JEV-1</td></tr>"
                + "<tr><td>3-01</td><td></td><td>JEV-1</td></tr><b>approved by Carla</b>");
        assertThat(TemplateRenderer.render("{{^lines}}<p>none</p>{{/lines}}{{missing}}.", Map.of("lines", List.of()))).isEqualTo("<p>none</p>.");
    }

    @Test
    void refusesUnsafeOrUnbalancedTemplates() {
        assertThat(TemplateRenderer.problems("<p>{{#a}}x{{/a}}</p>")).isEmpty();
        assertThat(TemplateRenderer.problems("<script>alert(1)</script>")).isNotEmpty();
        assertThat(TemplateRenderer.problems("<img src=x onerror=alert(1)>")).isNotEmpty();
        assertThat(TemplateRenderer.problems("<a href='javascript:x'>")).isNotEmpty();
        assertThat(TemplateRenderer.problems("{{#a}}x")).singleElement().asString().contains("not closed");
        assertThat(TemplateRenderer.problems("x{{/a}}")).singleElement().asString().contains("closes nothing");
        assertThat(TemplateRenderer.problems(" ")).isNotEmpty();
    }
}
