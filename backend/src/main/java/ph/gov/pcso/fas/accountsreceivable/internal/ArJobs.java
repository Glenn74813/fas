package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The scheduled AR steps (process inventory §3.3, 3.6, 3.7). Each runs at most once per business day: it first claims
 * the day in {@code ar.scheduled_run} (a second node, or a second firing, finds the claim and does nothing), and a day
 * whose run failed is claimed again at the next firing. The schedules are properties, PLACEHOLDERS until PCSO sets its
 * own (Manila time):
 * <ul>
 * <li>{@code fas.ar.agent-credit-cron}, 23:00 daily: agents' credits pay their dues ({@link AgentCredits}), after the
 *     day's sales and remittances are in and before the night's penalty assessment, so a due a credit covers is not
 *     charged a penalty;</li>
 * <li>{@code fas.ar.penalty-cron}, 00:30 daily: penalties under the approved {@code ar.penalty-rules} (TOR 25.1.11), on
 *     the dues whose grace days ended with the day before; no approval ({@link PenaltyService#assessScheduled});</li>
 * <li>{@code fas.ar.dunning-cron}, 06:00 every Monday: dunning letters to agents and to employees (TOR 25.1.17), drafted
 *     for review before the work week. The batch is released only through {@value LetterService#WORKFLOW} (TOR 25.1.18);
 *     a debtor gets each template's letter once for the same oldest debt, so a weekly or daily schedule never repeats one.</li>
 * </ul>
 */
@Component
class ArJobs {

    static final String PENALTIES = "PENALTIES";
    static final String DUNNING_AGENT = "DUNNING_AGENT";
    static final String DUNNING_EMPLOYEE = "DUNNING_EMPLOYEE";
    static final String AGENT_CREDITS = "AGENT_CREDITS";

    private static final Logger log = LoggerFactory.getLogger(ArJobs.class);

    private final PenaltyService penalties;
    private final LetterService letters;
    private final AgentCredits credits;
    private final JdbcClient jdbc;
    private final ErrorRecorder errors;
    private final BusinessClock clock;
    private final boolean enabled;

    ArJobs(PenaltyService penalties, LetterService letters, AgentCredits credits, JdbcClient jdbc, ErrorRecorder errors, BusinessClock clock,
            @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.penalties = penalties;
        this.letters = letters;
        this.credits = credits;
        this.jdbc = jdbc;
        this.errors = errors;
        this.clock = clock;
        this.enabled = enabled;
    }

    /** What one firing did: {@code ran} false when the day was already claimed. */
    record Run(String job, LocalDate day, boolean ran, String outcome, int items, BigDecimal amount, String reference, String detail) {
        static Run skipped(String job, LocalDate day) {
            return new Run(job, day, false, null, 0, BigDecimal.ZERO, null, "already run for " + day);
        }
    }

    @Scheduled(cron = "${fas.ar.penalty-cron:0 30 0 * * *}", zone = "Asia/Manila")
    void scheduledPenalties() {
        if (enabled) {
            penalties();
        }
    }

    @Scheduled(cron = "${fas.ar.dunning-cron:0 0 6 * * MON}", zone = "Asia/Manila")
    void scheduledDunning() {
        if (enabled) {
            dunning("AGENT");
            dunning("EMPLOYEE");
        }
    }

    @Scheduled(cron = "${fas.ar.agent-credit-cron:0 0 23 * * *}", zone = "Asia/Manila")
    void scheduledAgentCredits() {
        if (enabled) {
            agentCredits();
        }
    }

    /** Assesses the penalties due today on every agent's dues. */
    Run penalties() {
        return run(PENALTIES, "ar-penalties", day -> {
            try {
                var a = penalties.assessScheduled(day);
                return a.journalId() == null ? done(PENALTIES, day, "NOTHING", 0, BigDecimal.ZERO, null, "No penalty due")
                        : done(PENALTIES, day, "DONE", a.rows().size(), a.total(), a.journalId().toString(), "Penalties charged and posted");
            } catch (Errors.RuleViolation e) {
                if ("NO_PENALTY_RULES".equals(e.code())) {
                    return done(PENALTIES, day, "NOTHING", 0, BigDecimal.ZERO, null, e.getMessage());
                }
                throw e;
            }
        });
    }

    /** Drafts this week's dunning letters to debtors of one type (AGENT or EMPLOYEE). */
    Run dunning(String debtorType) {
        var job = "EMPLOYEE".equals(debtorType) ? DUNNING_EMPLOYEE : DUNNING_AGENT;
        return run(job, "ar-dunning", day -> {
            try {
                var b = letters.generateScheduledDunning(debtorType, day);
                return done(job, day, "DONE", b.letters(), b.amountDue(), b.id().toString(), "Letters drafted for review and release");
            } catch (Errors.RuleViolation e) {
                if ("NO_LETTERS".equals(e.code()) || "NO_LETTER_TEMPLATES".equals(e.code())) {
                    return done(job, day, "NOTHING", 0, BigDecimal.ZERO, null, e.getMessage());
                }
                throw e;
            }
        });
    }

    /** Applies every agent's credit to the agent's dues up to today. */
    Run agentCredits() {
        return run(AGENT_CREDITS, "ar-agent-credits", day -> {
            var a = credits.applyScheduled(day);
            if (!a.problems().isEmpty()) {
                // the other agents' credits are applied; these wait for the next run
                log.warn("Agent credits not applied: {}", a.problems());
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "AGENT_CREDIT_NOT_APPLIED", a.problems().size()
                        + " agent(s), e.g. " + a.problems().getFirst(), "ar-agent-credits", "ar.agent_credit_application",
                        "Left as the agents' credit; retried on the next run", null));
            }
            if (a.applications().isEmpty() && !a.problems().isEmpty()) {
                throw new IllegalStateException("No agent credit could be applied: " + a.problems().getFirst());
            }
            return done(AGENT_CREDITS, day, a.applications().isEmpty() ? "NOTHING" : "DONE", a.applications().size(), a.total(),
                    a.journals().isEmpty() ? null : a.journals().getFirst().toString(), a.agents() + " agent(s)"
                            + (a.problems().isEmpty() ? "" : "; not applied: " + String.join("; ", a.problems())));
        });
    }

    private Run run(String job, String actor, java.util.function.Function<LocalDate, Run> work) {
        var day = clock.today();
        if (!claim(job, day)) {
            return Run.skipped(job, day);
        }
        RequestContext.set(RequestContext.system(actor));
        try {
            return work.apply(day);
        } catch (RuntimeException e) {
            log.warn("AR job {} failed for {}: {}", job, day, e.getMessage());
            errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.ERROR, "AR_JOB_FAILED", job + ": " + e.getMessage(), actor,
                    "ar.scheduled_run", "Nothing kept; retried at the next run", e));
            return done(job, day, "FAILED", 0, BigDecimal.ZERO, null, e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }

    /** Claims the day for the job: true for a first run, or a run again after a failure. */
    private boolean claim(String job, LocalDate day) {
        var now = Timestamp.from(clock.now());
        try {
            jdbc.sql("INSERT INTO ar.scheduled_run (job, run_date, outcome, started_at) VALUES (:j, :d, 'RUNNING', :at)")
                    .param("j", job).param("d", day).param("at", now).update();
            return true;
        } catch (DataIntegrityViolationException e) {
            return jdbc.sql("""
                    UPDATE ar.scheduled_run SET outcome = 'RUNNING', started_at = :at, finished_at = NULL, items = NULL, amount = NULL,
                        reference = NULL, detail = NULL
                    WHERE job = :j AND run_date = :d AND outcome = 'FAILED'""").param("j", job).param("d", day).param("at", now).update() == 1;
        }
    }

    private Run done(String job, LocalDate day, String outcome, int items, BigDecimal amount, String reference, String detail) {
        var text = detail == null ? null : detail.length() > 1000 ? detail.substring(0, 1000) : detail;
        jdbc.sql("""
                UPDATE ar.scheduled_run SET outcome = :o, finished_at = :at, items = :n, amount = :a, reference = :r, detail = :t
                WHERE job = :j AND run_date = :d""").param("o", outcome).param("at", Timestamp.from(clock.now())).param("n", items)
                .param("a", amount).param("r", reference, Types.NVARCHAR).param("t", text, Types.NVARCHAR).param("j", job).param("d", day).update();
        return new Run(job, day, true, outcome, items, amount, reference, text);
    }
}
