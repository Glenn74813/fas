package ph.gov.pcso.fas.documents.internal;

import java.time.LocalDate;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Template versions for the demo portal and tests outside this package (TOR 1.22): scheduled and restored versions. */
public final class TemplateDemoSupport {

    private final ApplicationContext ctx;
    private final DocumentTemplateService service;

    public TemplateDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.service = ctx.getBean(DocumentTemplateService.class);
    }

    /**
     * Proposes a new version of the type's template from the one in force (its body changed by {@code change}, its Excel
     * layout kept), taking effect on {@code from} (null: on approval), and approves it as another person.
     */
    public int approvedVersion(long maker, long approver, String type, UnaryOperator<String> change, String note, LocalDate from) {
        var current = Actors.as(maker, () -> service.approved(type)).orElseThrow(() -> new IllegalStateException("No template in force for " + type));
        var v = Actors.as(maker, () -> service.propose(new DocumentTemplateService.ProposeInput(type, current.name(), change.apply(current.body()), note, null, null,
                from)));
        new WorkflowFixtures(ctx).approve(DocumentTemplateService.WORKFLOW, v.id(), approver);
        return v.versionNo();
    }

    /** Restores version {@code versionNo} of the type's template as a proposal waiting for approval; returns its ID. */
    public UUID restorePending(long maker, String type, int versionNo, String note, LocalDate from) {
        var old = Actors.as(maker, () -> service.versions(type)).stream().filter(v -> v.versionNo() == versionNo).findFirst().orElseThrow();
        return Actors.as(maker, () -> service.restore(old.id(), new DocumentTemplateService.RestoreInput(from, note))).id();
    }
}
