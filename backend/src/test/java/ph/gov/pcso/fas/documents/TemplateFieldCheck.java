package ph.gov.pcso.fas.documents;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Checks that each sample template of a source uses only the fields its document type declares. */
public final class TemplateFieldCheck {

    public static final Path SAMPLES = Files.isDirectory(Path.of("../docs/samples/coa-templates")) ? Path.of("../docs/samples/coa-templates")
            : Path.of("docs/samples/coa-templates");
    private static final Pattern TAG = Pattern.compile("\\{\\{\\s*[#^/]?\\s*([A-Za-z0-9_.]+)\\s*}}");
    private static final Set<String> PRINT = Set.of("copyLabel", "printedBy", "printedAt", "copyNo", "reprint", "preparedBy", "preparedOn", "submittedBy",
            "submittedOn", "checkedBy", "checkedOn", "approvedBy", "approvedOn", "issuedBy", "issuedOn", "acceptedBy", "acceptedOn", "postedBy", "postedOn",
            "approvals", "step", "name", "date", "form", "taxpayerName", "taxpayerAddress", "taxpayerTin", "softwareName", "softwareVersion", "acNumber", "acDate",
            "invoiceSeries");

    private TemplateFieldCheck() {
    }

    /** Every document type of the source has a sample template, and the template's tags are all declared fields. */
    public static void check(DocumentDataSource source) throws Exception {
        for (var t : source.documentTypes()) {
            var file = SAMPLES.resolve(t.code() + ".html");
            assertThat(file).as("sample template of " + t.code()).exists();
            var known = known(t.fields());
            var m = TAG.matcher(Files.readString(file));
            while (m.find()) {
                var name = m.group(1);
                assertThat(known.contains(name) || PRINT.contains(name)).as(t.code() + " uses an undeclared field {{" + name + "}}").isTrue();
            }
            var sample = source.sample(t.code());
            assertThat(sample).as("sample of " + t.code()).isNotEmpty();
        }
    }

    private static Set<String> known(List<String> fields) {
        var out = new HashSet<String>();
        var list = Pattern.compile("([A-Za-z0-9_]+)\\[(.*)]");
        for (var f : fields) {
            var lm = list.matcher(f.trim());
            if (lm.matches()) {
                out.add(lm.group(1));
                for (var c : lm.group(2).split(",")) {
                    var name = c.trim().replaceAll("[\\[\\]]", "");
                    out.add(name);
                    if (name.contains(".")) {
                        out.add(name.substring(0, name.indexOf('.')));
                        out.add(name.substring(name.indexOf('.') + 1));
                    }
                    if (name.contains("[")) {
                        out.add(name.substring(0, name.indexOf('[')));
                    }
                }
                // nested lists such as groups[className, rows[a, b], subtotal.x]
                for (var inner : lm.group(2).split("[\\[\\],]")) {
                    out.add(inner.trim());
                    if (inner.contains(".")) {
                        out.add(inner.trim().substring(0, inner.trim().indexOf('.')));
                    }
                }
            } else {
                out.add(f.trim());
                if (f.contains(".")) {
                    out.add(f.trim().substring(0, f.trim().indexOf('.')));
                }
            }
        }
        return out;
    }
}
