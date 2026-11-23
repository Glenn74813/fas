package ph.gov.pcso.fas.accounting.internal;

import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Auto-reversal of accruals (TOR 4.7): a posted journal with an auto-reversal date is reversed on that date. Each
 * journal is reversed in its own transaction; one that cannot be reversed (e.g. its period is closed) is logged and
 * audited, and retried on the next run.
 */
@Component
class AutoReversalJob {

    private static final Logger log = LoggerFactory.getLogger(AutoReversalJob.class);

    private final JournalRepository journals;
    private final PostingService posting;
    private final TransactionTemplate tx;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ErrorRecorder errors;
    private final boolean enabled;

    AutoReversalJob(JournalRepository journals, PostingService posting, TransactionTemplate tx, BusinessClock clock,
            AuditTrail audit, ErrorRecorder errors, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.errors = errors;
        this.journals = journals;
        this.posting = posting;
        this.tx = tx;
        this.clock = clock;
        this.audit = audit;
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

    /** Reverses journals due on or before {@code today}; @return number reversed */
    int run(java.time.LocalDate today) {
        var due = tx.execute(s -> journals.findDueForAutoReversal(today).stream()
                .map(j -> new Object[] {j.getPublicId(), j.getAutoReverseOn(), j.getJournalNo()}).toList());
        int done = 0;
        for (var d : due) {
            var id = (java.util.UUID) d[0];
            try {
                tx.executeWithoutResult(s -> posting.reverse(id, (java.time.LocalDate) d[1], "Automatic reversal (accrual)", "accounting"));
                done++;
            } catch (DomainException ex) {
                log.warn("Auto-reversal of journal {} failed: {}", d[2], ex.getMessage());
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "AUTO_REVERSAL_FAILED", ex.getMessage(), "accounting-auto-reversal",
                        "Journal " + d[2], "Journal left unreversed; retried on the next run", ex));
                audit.recordIndependently(AuditEntry.of("accounting", "journal", "JOURNAL_AUTO_REVERSAL_FAILED")
                        .object("Journal", d[2]).outcome(AuditEntry.Outcome.FAILED).severity(AuditEntry.Severity.MEDIUM)
                        .reason(ex.getMessage()).build());
            }
        }
        return done;
    }
}
