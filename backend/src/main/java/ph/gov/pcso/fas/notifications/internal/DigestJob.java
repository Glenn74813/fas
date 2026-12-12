package ph.gov.pcso.fas.notifications.internal;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;

/**
 * The daily summary of approvals waiting (TOR 8.1): each working morning, one e-mail to each person with something
 * waiting for their decision (directly or as a delegate), listing it with its due time, overdue items first. Sent once a
 * day per person (the row in {@code ntf.digest_run} is the claim across nodes); people who turned it off are skipped.
 */
@Component
class DigestJob {

    private static final Logger log = LoggerFactory.getLogger(DigestJob.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH);
    static final int MAX_LISTED = 30;

    private final WorkflowApi workflow;
    private final NotificationService service;
    private final NotificationSettings settings;
    private final UserDirectory users;
    private final JdbcClient jdbc;
    private final BusinessClock clock;
    private final TransactionTemplate tx;
    private final ErrorRecorder errors;
    private final boolean enabled;

    DigestJob(WorkflowApi workflow, NotificationService service, NotificationSettings settings, UserDirectory users, JdbcClient jdbc, BusinessClock clock,
            PlatformTransactionManager txManager, ErrorRecorder errors, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.workflow = workflow;
        this.service = service;
        this.settings = settings;
        this.users = users;
        this.jdbc = jdbc;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.errors = errors;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.notifications.digest.cron:0 0 7 * * MON-FRI}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("approval-digest"));
        try {
            run(clock.today());
        } catch (RuntimeException ex) {
            log.error("Daily approval summary failed", ex);
            errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "APPROVAL_DIGEST_FAILED", ex.getMessage(), "approval-digest",
                    "ntf.digest_run", "Summaries not sent today are sent on the next run", ex));
        } finally {
            RequestContext.clear();
        }
    }

    /** Sends today's summaries not yet sent; returns how many were sent. */
    int run(LocalDate today) {
        var pending = tx.execute(s -> workflow.pendingApprovals());
        int sent = 0;
        for (var e : pending.entrySet()) {
            long user = e.getKey();
            var items = e.getValue();
            Boolean done = tx.execute(s -> send(user, items, today));
            if (Boolean.TRUE.equals(done)) {
                sent++;
            }
        }
        return sent;
    }

    private boolean send(long userId, List<WorkflowApi.PendingApproval> items, LocalDate today) {
        var user = users.find(userId).filter(UserDirectory.UserRef::active).orElse(null);
        if (user == null || items.isEmpty() || !settings.digest(userId)) {
            return false;
        }
        int claimed = jdbc.sql("""
                INSERT INTO ntf.digest_run (user_id, run_date, task_count, sent_at)
                SELECT :u, :d, :n, SYSUTCDATETIME() WHERE NOT EXISTS (SELECT 1 FROM ntf.digest_run WHERE user_id = :u AND run_date = :d)""")
                .param("u", userId).param("d", today).param("n", items.size()).update();
        if (claimed == 0) {
            return false;
        }
        var subject = items.size() + (items.size() == 1 ? " approval waits" : " approvals wait") + " for you";
        var body = body(user.displayName(), items, today);
        boolean email = service.sender(Notification.Channel.EMAIL).isPresent() && user.email() != null && !user.email().isBlank();
        // no e-mail service or address: the summary is left in the bell instead
        service.queue(userId, email ? Notification.Channel.EMAIL : Notification.Channel.IN_APP, NoticeKinds.APPROVAL_DIGEST, subject, body, "/tasks",
                email ? user.email() : null, null, !email);
        return true;
    }

    static String body(String name, List<WorkflowApi.PendingApproval> items, LocalDate today) {
        var sorted = items.stream().sorted(java.util.Comparator.comparing(WorkflowApi.PendingApproval::overdue).reversed()
                .thenComparing(p -> p.dueAt() == null ? java.time.Instant.MAX : p.dueAt())).toList();
        long overdue = items.stream().filter(WorkflowApi.PendingApproval::overdue).count();
        var out = new StringBuilder();
        out.append("Good morning").append(name == null || name.isBlank() ? "" : ", " + name).append(".\n")
                .append("As of ").append(DAY.format(today)).append(", ").append(items.size()).append(items.size() == 1 ? " approval waits" : " approvals wait")
                .append(" for your decision").append(overdue > 0 ? " (" + overdue + " past the due time)" : "").append(":\n");
        int i = 0;
        for (var p : sorted) {
            if (++i > MAX_LISTED) {
                out.append("... and ").append(items.size() - MAX_LISTED).append(" more.\n");
                break;
            }
            out.append(i).append(". ").append(p.documentName()).append(": ").append(p.summary()).append(" (step \"").append(p.stepName()).append("\"")
                    .append(p.dueAt() == null ? "" : (p.overdue() ? ", OVERDUE since " : ", due ") + WorkflowNotifier.manila(p.dueAt()))
                    .append(p.asDelegate() ? ", as delegate" : "").append(")\n");
        }
        out.append("Open Approvals in FAS to decide them.");
        return out.toString();
    }
}
