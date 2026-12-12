package ph.gov.pcso.fas.accounting.internal;

import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Auto-reversal of accruals (TOR 4.7): a posted journal with an auto-reversal date is reversed on that date, cleared
 * the way its preparer chose and its approver approved with it:
 * <ul>
 *   <li>{@code AUTO_POST}: the reversal is posted on the date under the accrual's own approval (its approver is recorded
 *       as the reversal's approver; it was approved knowing the date);</li>
 *   <li>{@code FOR_APPROVAL}: the reversal is prepared on the date in the accrual preparer's name and sent for approval
 *       ({@value JournalService#REVERSAL_WORKFLOW}) by someone other than the preparer; it posts when approved.</li>
 * </ul>
 * Each journal is handled in its own transaction and every run is logged ({@code acct.auto_reversal_run}); one that
 * cannot be reversed (e.g. its period is closed) is logged, audited and retried on the next run.
 */
@Component
class AutoReversalJob {

    private static final Logger log = LoggerFactory.getLogger(AutoReversalJob.class);

    private final JournalRepository journals;
    private final PostingService posting;
    private final JournalService journalService;
    private final TransactionTemplate tx;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ErrorRecorder errors;
    private final JdbcClient jdbc;
    private final boolean enabled;

    AutoReversalJob(JournalRepository journals, PostingService posting, JournalService journalService, TransactionTemplate tx,
            BusinessClock clock, AuditTrail audit, ErrorRecorder errors, JdbcClient jdbc,
            @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.errors = errors;
        this.journals = journals;
        this.posting = posting;
        this.journalService = journalService;
        this.tx = tx;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${fas.accounting.auto-reversal-interval:PT1H}")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("accounting-auto-reversal"));
        try {
            run(clock.today());
        } finally {
            RequestContext.clear();
        }
    }

    /** Reverses (or sends for approval) the accruals due on or before {@code today}; @return the number handled */
    int run(LocalDate today) {
        var due = tx.execute(s -> journals.findDueForAutoReversal(today).stream()
                .map(j -> new Object[] {j.getPublicId(), j.getAutoReverseOn(), j.getJournalNo(), j.getId()}).toList());
        int done = 0;
        for (var d : due) {
            var id = (UUID) d[0];
            var dueOn = (LocalDate) d[1];
            try {
                if (Boolean.TRUE.equals(tx.execute(s -> reverse(id, dueOn)))) {
                    done++;
                }
            } catch (DomainException ex) {
                log.warn("Auto-reversal of journal {} failed: {}", d[2], ex.getMessage());
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "AUTO_REVERSAL_FAILED", ex.getMessage(), "accounting-auto-reversal",
                        "Journal " + d[2], "Journal left unreversed; retried on the next run", ex));
                tx.executeWithoutResult(s -> logRun((Long) d[3], dueOn, "FAILED", null, ex.getMessage()));
                audit.recordIndependently(AuditEntry.of("accounting", "journal", "JOURNAL_AUTO_REVERSAL_FAILED")
                        .object("Journal", d[2]).outcome(AuditEntry.Outcome.FAILED).severity(AuditEntry.Severity.MEDIUM)
                        .reason(ex.getMessage()).build());
            }
        }
        return done;
    }

    /** One accrual; false when there is nothing to do (already reversed, or its reversal is waiting for approval). */
    private boolean reverse(UUID id, LocalDate dueOn) {
        var original = journals.lockByPublicId(id).orElseThrow();
        if (original.getStatus() != Journal.Status.POSTED || original.getReversedById() != null
                || journals.findLiveReversal(original.getId()).isPresent()) {
            return false;
        }
        var reason = "Automatic reversal of accrual " + original.getJournalNo() + " due " + dueOn;
        if ("FOR_APPROVAL".equals(journalService.autoReverseMode(original.getId())) && original.getPreparedBy() != null) {
            var previous = RequestContext.current();
            RequestContext.set(previous.withActor(original.getPreparedBy(), null, "auto-reversal:" + original.getJournalNo()));
            try {
                var rev = posting.newReversal(original, dueOn, reason, JournalService.MODULE, original.getPreparedBy());
                journalService.submitReversal(original, rev, reason);
                logRun(original.getId(), dueOn, "SUBMITTED", rev.getId(), null);
            } finally {
                RequestContext.set(previous);
            }
            return true;
        }
        var rev = posting.newReversal(original, dueOn, reason, JournalService.MODULE, null);
        journals.save(rev);
        posting.postReversal(rev, original, original.getApprovedBy()); // cleared by the accrual's approval
        logRun(original.getId(), dueOn, "POSTED", rev.getId(), null);
        return true;
    }

    private void logRun(long journalId, LocalDate dueOn, String outcome, Long reversalId, String message) {
        jdbc.sql("""
                INSERT INTO acct.auto_reversal_run (journal_id, due_on, run_at, outcome, reversal_id, message)
                VALUES (:j, :d, :at, :o, :r, :m)""").param("j", journalId).param("d", dueOn)
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("o", outcome)
                .param("r", new SqlParameterValue(java.sql.Types.BIGINT, reversalId))
                .param("m", new SqlParameterValue(java.sql.Types.NVARCHAR, message == null ? null
                        : message.length() > 1000 ? message.substring(0, 1000) : message)).update();
    }
}
