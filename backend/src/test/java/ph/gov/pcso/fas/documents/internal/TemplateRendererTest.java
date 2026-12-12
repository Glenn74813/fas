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

    /** The allow-list reads the page as a browser does, so respelling a tag or an attribute does not get it through. */
    @Test
    void refusesWhatRunsLoadsOrSendsHoweverItIsSpelt() {
        for (var unsafe : List.of("<img/onerror=alert(1) src=x>", "<svg/onload=alert(2)></svg>", "<a href=\"java&#115;cript:alert(3)\">l</a>",
                "<A HREF=\"JaVaScRiPt:alert(1)\">l</A>", "<img src=https://example.org/t.gif>", "<img src=\"data:image/svg+xml;base64,PHN2Zz4=\">",
                "<style>@import url(https://example.org/x.css);</style>", "<p style=\"background:url(https://example.org/a.png)\">x</p>",
                "<p style=\"width:expression(alert(1))\">x</p>", "<p style=\"background:u\\72l(https://example.org)\">x</p>",
                "<form action=https://example.org><input name=a></form>", "<meta http-equiv=refresh content='0;url=https://example.org'>",
                "<base href=https://example.org/>", "<link rel=stylesheet href=https://example.org/x.css>", "<svg><foreignObject><p>x</p></foreignObject></svg>",
                "<svg><use xlink:href=\"https://example.org/x.svg#a\"/></svg>", "<svg><a xlink:href=\"data:text/html,x\">x</a></svg>",
                "<math><mi>x</mi></math>", "<video src=x></video>", "<button formaction=x>go</button>")) {
            assertThat(TemplateRenderer.problems(unsafe)).as(unsafe).isNotEmpty();
        }
        for (var safe : List.of("<style>.a td { border: 1px solid #000; }</style><table class=a><tr><td colspan=2 style=\"width:3mm\">{{x}}</td></tr></table>",
                "{{#qr}}<img src=\"{{qr}}\" alt=\"QR\">{{/qr}}<img src=\"data:image/png;base64,iVBORw0KGgo=\">",
                "<a href=\"https://www.pcso.gov.ph/\">site</a> <a href=\"mailto:someone@example.org\">mail</a> <a href=\"{{viewUrl}}\">view</a>",
                "<svg viewBox=\"0 0 9 9\"><defs><clipPath id=\"c\"><path d=\"M0 0h9v9z\"/></clipPath><g id=\"g\"><path d=\"M0 0\"/></g></defs>"
                        + "<g clip-path=\"url(#c)\"><use xlink:href=\"#g\" x=\"1\" y=\"1\"/></g></svg>",
                "<!-- a note --><div data-fit=\"1,2,3,c\">{{copyLabel}}</div>{{form}}")) {
            assertThat(TemplateRenderer.problems(safe)).as(safe).isEmpty();
        }
    }
}
