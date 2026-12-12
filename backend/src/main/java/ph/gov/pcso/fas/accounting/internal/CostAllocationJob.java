package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Prepares the runs of cost allocation rules scheduled monthly (TOR 1.15, 2.1.15), once each month has ended: each run
 * is prepared as the rule's proposer, in step-down order, and sent for approval by someone else. Nothing is posted here.
 * A month that cannot be prepared (e.g. its statistic figures are missing) stays due and is tried again on the next pass.
 */
@Component
class CostAllocationJob {

    private static final Logger log = LoggerFactory.getLogger(CostAllocationJob.class);

    private final CostAllocationService allocation;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final boolean enabled;

    CostAllocationJob(CostAllocationService allocation, BusinessClock clock, AuditTrail audit, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.allocation = allocation;
        this.clock = clock;
        this.audit = audit;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.accounting.allocation-cron:0 20 2 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("cost-allocation-schedule"));
        try {
            var n = run(clock.today());
            if (n > 0) {
                log.info("Prepared {} scheduled cost allocation run(s) for approval", n);
            }
        } finally {
            RequestContext.clear();
        }
    }

    /** Prepares every scheduled run due before {@code today}; @return runs prepared. */
    int run(LocalDate today) {
        return run(today, code -> true);
    }

    /** As {@link #run(LocalDate)}, for the rules whose code {@code rules} accepts (tests keep to their own rules). */
    int run(LocalDate today, java.util.function.Predicate<String> rules) {
        int prepared = 0;
        var blocked = new java.util.HashSet<Long>();
        var batches = new HashMap<LocalDate, UUID>();
        // a rule may be several months behind: take one month per pass until nothing is due
        for (int pass = 0; pass < 24; pass++) {
            var due = allocation.dueSchedules(today).stream().filter(s -> !blocked.contains(s.ruleId()) && rules.test(s.code())).toList();
            if (due.isEmpty()) {
                break;
            }
            var month = due.getFirst().month();
            for (var s : due) {
                if (!s.month().equals(month)) {
                    continue;
                }
                var previous = RequestContext.current();
                try {
                    RequestContext.set(previous.withActor(s.ownerId(), null, "allocation-schedule:" + s.code()));
                    if (allocation.prepareScheduled(s, batches.computeIfAbsent(month, m -> UUID.randomUUID())).isPresent()) {
                        prepared++;
                    }
                } catch (DomainException e) {
                    blocked.add(s.ruleId());
                    log.warn("Scheduled cost allocation {} for {} not prepared: {}", s.code(), s.month(), e.getMessage());
                    audit.recordIndependently(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_SCHEDULE_FAILED").transactionRef(s.code())
                            .outcome(AuditEntry.Outcome.FAILED).reason(s.month() + ": " + e.getMessage()).build());
                } finally {
                    RequestContext.set(previous);
                }
            }
        }
        return prepared;
    }
}
