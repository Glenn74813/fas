package ph.gov.pcso.fas.operations.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Records retention through its services, for the demo data and tests outside this package (each call as a user). */
public final class RetentionTestSupport {

    private final ApplicationContext ctx;

    public RetentionTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Proposes a series rule as {@code maker} and has {@code checker} approve it; returns its ID. */
    public UUID approvedRule(long maker, long checker, String family, String series, String grdsItem, Integer years, boolean permanent, int activeYears,
            boolean postAudit, String basis, String trigger, LocalDate from) {
        var id = proposedRule(maker, family, series, grdsItem, years, permanent, activeYears, postAudit, basis, trigger, from);
        Actors.as(checker, () -> ctx.getBean(RetentionSchedules.class).approve(id, "Checked against the NAP GRDS (demo)"));
        return id;
    }

    public UUID proposedRule(long maker, String family, String series, String grdsItem, Integer years, boolean permanent, int activeYears, boolean postAudit,
            String basis, String trigger, LocalDate from) {
        return Actors.as(maker, () -> ctx.getBean(RetentionSchedules.class).propose(new RetentionSchedules.Proposal(family, series, grdsItem, years, permanent,
                activeYears, postAudit, basis, trigger, from, "Records retention schedule after the NAP GRDS (demo)"))).id();
    }

    public void postAudited(long user, int year, String aar, LocalDate aarDate) {
        Actors.as(user, () -> ctx.getBean(RetentionSchedules.class).recordPostAudit(year, aar, aarDate, null));
    }

    /** Archives a family's records past their active period; returns the archived records' IDs by number. */
    public java.util.Map<String, UUID> archive(long user, String family) {
        var batch = Actors.as(user, () -> ctx.getBean(RecordsArchive.class).archive(family));
        var out = new java.util.LinkedHashMap<String, UUID>();
        Actors.as(user, () -> ctx.getBean(RecordsArchive.class).inBatch(batch.id())).forEach(r -> out.put(r.number(), r.id()));
        return out;
    }

    public void restore(long user, UUID archived, String reason) {
        Actors.as(user, () -> ctx.getBean(RecordsArchive.class).restore(archived, reason));
    }

    public UUID hold(long user, String family, String recordRef, String reason, String authority) {
        return Actors.as(user, () -> ctx.getBean(RetentionService.class).place(family, recordRef, reason, authority)).id();
    }

    public UUID requestDisposal(long user, String family, List<UUID> records, String napAuthority, LocalDate napDate, String method, String reason) {
        return Actors.as(user, () -> ctx.getBean(RecordsDisposal.class).request(new RecordsDisposal.NewRequest(family, records, napAuthority, napDate, method,
                reason))).request().id();
    }

    public void approveDisposal(long user, UUID request, String reason) {
        Actors.as(user, () -> ctx.getBean(RecordsDisposal.class).approve(request, reason));
    }
}
