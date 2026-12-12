package ph.gov.pcso.fas.documents.internal;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Document templates for other modules' tests and the demo portal. */
public final class DocumentFixtures {

    /** The sample COA-format templates kept with the documentation. */
    public static final Path SAMPLES = locate();

    private final ApplicationContext ctx;

    public DocumentFixtures(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Proposes and approves a template version for the type (maker and approver must differ). */
    public void approved(long maker, long approver, String documentType, String name, String body, String note) {
        var service = ctx.getBean(DocumentTemplateService.class);
        var v = Actors.as(maker, () -> service.propose(new DocumentTemplateService.ProposeInput(documentType, name, body, note)));
        new WorkflowFixtures(ctx).approve(DocumentTemplateService.WORKFLOW, v.id(), approver);
    }

    /** A printed copy: the template version it used (0 = the built-in placeholder format), the copy number and the page. */
    public record PrintedCopy(int templateVersion, int copyNo, String html) {
    }

    /** Prints a document as the given user, as the Print button does. */
    public PrintedCopy print(long user, String documentType, String ref, java.util.Map<String, String> params) {
        var p = Actors.as(user, () -> ctx.getBean(DocumentTemplateService.class).print(documentType, ref, params));
        return new PrintedCopy(p.templateVersion(), p.copyNo(), p.html());
    }

    /** The note a print in a built-in placeholder format carries. */
    public static final String PLACEHOLDER_NOTE = DocumentTemplateService.PLACEHOLDER_NOTE;

    /**
     * Loads and approves the sample template of each type found in {@link #SAMPLES}, with the type's sample Excel layout
     * (PCSO's own workbook of the report, docs/samples/coa-excel) when there is one.
     */
    public void approveSamples(long maker, long approver) {
        var service = ctx.getBean(DocumentTemplateService.class);
        try (var files = Files.list(SAMPLES)) {
            for (var f : files.filter(p -> p.toString().endsWith(".html")).sorted().toList()) {
                var type = f.getFileName().toString().replace(".html", "");
                var excel = SAMPLES.resolveSibling("coa-excel").resolve(type + ".xlsx");
                var layout = Files.exists(excel) ? java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(excel)) : "";
                var v = Actors.as(maker, () -> service.propose(new DocumentTemplateService.ProposeInput(type, "Sample (COA format) — "
                        + type.toLowerCase().replace('_', ' '), readString(f), "Sample format following the COA Government Accounting Manual "
                        + "(docs/samples/coa-templates), with PCSO's report workbook as the Excel layout; pending PCSO confirmation", layout,
                        layout.isEmpty() ? null : type + ".xlsx")));
                new WorkflowFixtures(ctx).approve(DocumentTemplateService.WORKFLOW, v.id(), approver);
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot read the sample templates in " + SAMPLES, e);
        }
    }

    private static String readString(Path f) {
        try {
            return Files.readString(f);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path locate() {
        for (var p : new Path[] {Path.of("../docs/samples/coa-templates"), Path.of("docs/samples/coa-templates")}) {
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        return Path.of("../docs/samples/coa-templates");
    }
}
