package ph.gov.pcso.fas.operations.internal;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Recovery checks (MP 19-04): runs every module's {@link IntegrityCheck}, after a restore or an outage on request
 * and every night by itself. Each run is audited; problems found at night go to the error log, which alerts.
 */
@Service
class IntegrityService {

    private static final Logger log = LoggerFactory.getLogger(IntegrityService.class);

    private final List<IntegrityCheck> checks;
    private final AccessGuard access;
    private final AuditTrail audit;
    private final ErrorRecorder errors;
    private final BusinessClock clock;
    private final boolean enabled;
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private IntegrityService self;

    IntegrityService(List<IntegrityCheck> checks, AccessGuard access, AuditTrail audit, ErrorRecorder errors, BusinessClock clock,
            @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.checks = checks;
        this.access = access;
        this.audit = audit;
        this.errors = errors;
        this.clock = clock;
        this.enabled = enabled;
    }

    record Result(String code, String area, String description, String remedy, boolean passed, int problems, List<String> examples, String error) {
    }

    record Run(Instant at, List<Result> results, int failed) {
    }

    /** Runs every check now; a check that cannot run counts as failed, with the reason. */
    @org.springframework.transaction.annotation.Transactional
    public Run runAll() {
        access.require(OperationsLogs.READ);
        return run();
    }

    @org.springframework.transaction.annotation.Transactional
    Run run() {
        var results = checks.stream().sorted(Comparator.comparing(IntegrityCheck::area).thenComparing(IntegrityCheck::code)).map(c -> {
            try {
                var f = c.run();
                return new Result(c.code(), c.area(), c.description(), c.remedy(), f.problems() == 0, f.problems(), f.examples(), null);
            } catch (RuntimeException e) {
                log.warn("Integrity check {} could not run", c.code(), e);
                return new Result(c.code(), c.area(), c.description(), c.remedy(), false, 0, List.of(), "The check could not run: " + e.getMessage());
            }
        }).toList();
        var failed = (int) results.stream().filter(r -> !r.passed()).count();
        audit.record(AuditEntry.of("operations", "integrity", "INTEGRITY_CHECKED").outcome(failed == 0 ? AuditEntry.Outcome.SUCCESS : AuditEntry.Outcome.FAILED)
                .after(Map.of("checks", results.size(), "failed", failed, "failing", results.stream().filter(r -> !r.passed()).map(Result::code).toList())).build());
        return new Run(clock.now(), results, failed);
    }

    @Scheduled(cron = "${fas.integrity.cron:0 30 1 * * *}", zone = "Asia/Manila")
    void nightly() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("integrity-checks"));
        try {
            var r = self.run();
            for (var f : r.results().stream().filter(x -> !x.passed()).toList()) {
                errors.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.WARNING, "INTEGRITY_" + f.code(), f.description() + ": "
                        + (f.error() != null ? f.error() : f.problems() + " found, e.g. " + String.join("; ", f.examples())), "integrity-checks", f.area(),
                        f.remedy(), null));
            }
        } finally {
            RequestContext.clear();
        }
    }
}

@RestController
class IntegrityController {

    private final IntegrityService integrity;

    IntegrityController(IntegrityService integrity) {
        this.integrity = integrity;
    }

    /** Runs the recovery checks now (MP 19-04). */
    @PostMapping("/api/v1/ops/integrity-checks")
    public IntegrityService.Run run() {
        return integrity.runAll();
    }
}
