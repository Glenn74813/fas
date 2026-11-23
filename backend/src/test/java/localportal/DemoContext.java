package localportal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * What a {@link DemoArea} gets once the foundation is loaded (users, chart, settings, number series, the head office):
 * the demo users by name, the head office, today, and shortcuts for acting as a user, uploading a file through its
 * import and posting a demo journal.
 */
record DemoContext(ApplicationContext ctx, Map<String, Long> users, UUID ho, LocalDate today) {

    /** The demo account that holds every role; data meant for "my" pages (accountability, alerts, tasks) is given to it. */
    static final String ALL_ROLES_USER = "Demo All Roles";

    long user(String name) {
        var id = users.get(name);
        if (id == null) {
            throw new IllegalArgumentException("No demo user " + name);
        }
        return id;
    }

    <T> T as(String name, Supplier<T> work) {
        return Actors.as(user(name), work);
    }

    void as(String name, Runnable work) {
        Actors.as(user(name), work);
    }

    <T> T bean(Class<T> type) {
        return ctx.getBean(type);
    }

    JdbcClient jdbc() {
        return ctx.getBean(JdbcClient.class);
    }

    TransactionTemplate tx() {
        return new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    }

    /** Uploads a CSV through its import as one user and approves it as another (the real two-person flow). */
    void upload(String uploader, String approver, String type, String workflow, String fileName, String csv) {
        var job = as(uploader, () -> ImportTestSupport.upload(ctx, type, fileName, new java.io.ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        as(uploader, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve(workflow, job.id(), user(approver));
    }

    /** A posted two-line demo journal in the OPERATING fund of the head office. */
    void post(String actor, String ref, LocalDate date, String text, String debit, String credit, String amount) {
        var a = new BigDecimal(amount);
        as(actor, () -> tx().execute(s -> bean(PostingApi.class).post(new PostingApi.PostingRequest("demo", "DEMO", ref, "POSTED", "demo:" + ref, date, date,
                false, text, List.of(new PostingApi.Line(debit, "OPERATING", ho, a, null, text, null, null),
                        new PostingApi.Line(credit, "OPERATING", ho, null, a, text, null, null))))));
    }
}
