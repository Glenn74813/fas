package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Recurring journals (MP-5.4-01): a template that creates a draft journal for its owner on each run date. The draft
 * is reviewed, submitted and approved like any manual journal, so a template never posts by itself. A run that fails
 * (the owner lost the permission, an account closed) is audited and the template is left due for the next run.
 */
@Service
class RecurringJournalService {

    private static final Logger log = LoggerFactory.getLogger(RecurringJournalService.class);

    private final RecurringJournalRepository templates;
    private final JournalService journals;
    private final JournalRepository journalRepository;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final boolean enabled;

    RecurringJournalService(RecurringJournalRepository templates, JournalService journals, JournalRepository journalRepository,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ObjectMapper json,
            TransactionTemplate tx, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.templates = templates;
        this.journals = journals;
        this.journalRepository = journalRepository;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.tx = tx;
        this.enabled = enabled;
    }

    record TemplateInput(String name, String description, String frequency, LocalDate firstRunDate, LocalDate endDate,
            List<JournalService.LineInput> lines) {
    }

    record TemplateView(UUID id, String name, String description, String frequency, LocalDate nextRunDate, LocalDate endDate,
            boolean active, boolean mine, List<JournalService.LineInput> lines, UUID lastJournalId) {
    }

    @Transactional(readOnly = true)
    public List<TemplateView> list() {
        var visible = access.requireAny(JournalService.READ);
        var me = currentUser.requireId();
        // head office sees every template; a branch user their own (a template's lines charge the owner's offices)
        return templates.findAllByOrderByNameAsc().stream().filter(t -> visible.everything() || t.getOwnerId() == me)
                .map(this::view).toList();
    }

    @Transactional
    public TemplateView create(TemplateInput in) {
        access.requireAny(JournalService.CREATE);
        var f = check(in);
        var t = templates.save(new RecurringJournal(in.name().trim(), in.description().trim(), currentUser.requireId(), f,
                in.firstRunDate(), in.endDate(), toJson(in.lines()), clock.now()));
        audit.record(AuditEntry.of("accounting", "journal", "RECURRING_JOURNAL_CREATED").object("RecurringJournal", t.getPublicId())
                .after(view(t)).build());
        return view(t);
    }

    /** The owner changes a template; {@code firstRunDate} is the next run. */
    @Transactional
    public TemplateView update(UUID id, TemplateInput in) {
        access.requireAny(JournalService.CREATE);
        var t = templates.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Recurring journal"));
        if (t.getOwnerId() != currentUser.requireId()) {
            throw new Errors.Forbidden("owner of this template");
        }
        if (in.firstRunDate() != null && in.firstRunDate().isBefore(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The next run cannot be in the past");
        }
        var f = check(in);
        var before = view(t);
        t.edit(in.name().trim(), in.description().trim(), f, in.firstRunDate(), in.endDate(), toJson(in.lines()));
        audit.record(AuditEntry.of("accounting", "journal", "RECURRING_JOURNAL_CHANGED").object("RecurringJournal", id)
                .before(before).after(view(t)).build());
        return view(t);
    }

    private RecurringJournal.Frequency check(TemplateInput in) {
        RecurringJournal.Frequency f;
        try {
            f = RecurringJournal.Frequency.valueOf(in.frequency());
        } catch (RuntimeException e) {
            throw new Errors.RuleViolation("INVALID_FREQUENCY", "Frequency must be MONTHLY, QUARTERLY or ANNUALLY");
        }
        if (in.name() == null || in.name().isBlank() || in.description() == null || in.description().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "A name and a journal description are required");
        }
        if (in.firstRunDate() == null || in.firstRunDate().getDayOfMonth() > 28) {
            throw new Errors.RuleViolation("INVALID_DATE", "Give a first run date on day 1-28 of a month, so every month has it");
        }
        if (in.endDate() != null && in.endDate().isBefore(in.firstRunDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The end date is before the first run");
        }
        // Validate the lines the way a draft would be validated, as of the first run date.
        journals.validateLines(in.firstRunDate(), in.lines());
        return f;
    }

    @Transactional
    public TemplateView deactivate(UUID id, String reason) {
        access.requireAny(JournalService.CREATE);
        var t = templates.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Recurring journal"));
        if (t.getOwnerId() != currentUser.requireId()) {
            throw new Errors.Forbidden("owner of this template");
        }
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for stopping this recurring journal");
        }
        t.deactivate();
        audit.record(AuditEntry.of("accounting", "journal", "RECURRING_JOURNAL_DEACTIVATED").object("RecurringJournal", id)
                .reason(reason).build());
        return view(t);
    }

    @Scheduled(fixedDelayString = "${fas.accounting.recurring-interval:PT1H}")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("accounting-recurring"));
        try {
            run(clock.today());
        } finally {
            RequestContext.clear();
        }
    }

    /** Creates the drafts due on or before {@code today}, each as its template's owner; @return drafts created. */
    int run(LocalDate today) {
        var due = tx.execute(s -> templates.findByActiveTrueAndNextRunDateLessThanEqualOrderByIdAsc(today).stream()
                .map(RecurringJournal::getId).toList());
        int created = 0;
        for (var id : due) {
            var previous = RequestContext.current();
            try {
                var owner = tx.execute(s -> templates.findById(id).orElseThrow().getOwnerId());
                RequestContext.set(previous.withActor(owner, null, "recurring:" + id));
                tx.executeWithoutResult(s -> {
                    var t = templates.findById(id).orElseThrow();
                    var draft = journals.create(new JournalService.JournalInput(t.getNextRunDate(), t.getNextRunDate(), false,
                            t.getDescription() + " (" + t.getNextRunDate() + ")", null, fromJson(t.getLinesJson())));
                    t.ran(journalRepository.findByPublicId(draft.id()).orElseThrow().getId());
                });
                created++;
            } catch (DomainException ex) {
                log.warn("Recurring journal {} did not run: {}", id, ex.getMessage());
                audit.recordIndependently(AuditEntry.of("accounting", "journal", "RECURRING_JOURNAL_FAILED")
                        .object("RecurringJournal", id).outcome(AuditEntry.Outcome.FAILED).reason(ex.getMessage()).build());
            } finally {
                RequestContext.set(previous);
            }
        }
        return created;
    }

    private TemplateView view(RecurringJournal t) {
        var actor = RequestContext.current().actorUserId();
        var last = t.getLastJournalId() == null ? null
                : journalRepository.findById(t.getLastJournalId()).map(Journal::getPublicId).orElse(null);
        return new TemplateView(t.getPublicId(), t.getName(), t.getDescription(), t.getFrequency().name(), t.getNextRunDate(),
                t.getEndDate(), t.isActive(), actor != null && actor == t.getOwnerId(), fromJson(t.getLinesJson()), last);
    }

    private String toJson(List<JournalService.LineInput> lines) {
        try {
            return json.writeValueAsString(lines);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<JournalService.LineInput> fromJson(String s) {
        try {
            return json.readValue(s, new TypeReference<List<JournalService.LineInput>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
