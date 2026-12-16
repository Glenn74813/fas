package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Dunning and demand letters (TOR 25.1.17-25.1.19, 25.4.2) from the approved {@code ar.letter-templates}. Dunning
 * letters go to every debtor whose oldest debt has reached a template's age (e.g. 30, 60, 90 days), at most once per
 * template for the same oldest debt; demand letters go to the debtors matching criteria the user chooses. Letters are
 * drafted in a batch, reviewed (a letter can be discarded) and released only after authorization
 * ({@value #WORKFLOW}, TOR 25.1.18); on release each is numbered ({@value #SERIES}) and its text fixed.
 */
@Service
class LetterService {

    static final String GENERATE = "ar:letter:generate";
    static final String WORKFLOW = "AR_LETTER_RELEASE";
    static final String SERIES = "AR_LETTER";

    /** What a debtor owes, as a letter sees it: for agents the open receivables, for employees the overdue cash advances. */
    record Debt(String debtorType, long debtorId, String code, String name, long orgUnitId, BigDecimal amount, LocalDate oldestDate, long days) {
    }

    private final LetterBatchRepository batches;
    private final LetterRepository letters;
    private final ReceivableRepository receivables;
    private final AgentRepository agents;
    private final EmployeeAdvanceService employees;
    private final ArSettings settings;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    LetterService(LetterBatchRepository batches, LetterRepository letters, ReceivableRepository receivables, AgentRepository agents,
            EmployeeAdvanceService employees, ArSettings settings, NumberingApi numbering, OrgDirectory org, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.batches = batches;
        this.letters = letters;
        this.receivables = receivables;
        this.agents = agents;
        this.employees = employees;
        this.settings = settings;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record TemplateView(String code, String name, String kind, String debtorType, Integer minDays, String subject, String body) {
    }

    record LetterView(UUID id, String letterNo, String debtorType, String debtorCode, String debtorName, String templateCode, BigDecimal amountDue,
            LocalDate oldestDate, int daysOverdue, String subject, String body, String status, Instant releasedAt) {
    }

    record BatchView(UUID id, String kind, String debtorType, LocalDate asOf, String criteria, String status, Instant createdAt, int letters,
            int discarded, BigDecimal amountDue, List<LetterView> items) {
    }

    record DemandCriteria(String debtorType, String templateCode, BigDecimal minAmount, LocalDate oldestFrom, LocalDate oldestTo, String orgUnitCode) {
    }

    @Transactional(readOnly = true)
    public List<TemplateView> templates() {
        access.requireAny(AgentService.READ);
        return settings.letterTemplates(clock.today()).map(v -> v.items().stream().map(t -> new TemplateView(t.code(), t.name(), t.kind(),
                t.debtorType(), t.minDays(), t.subject(), t.body())).toList()).orElse(List.of());
    }

    /** Drafts dunning letters as of a date for every debtor of the type whose oldest debt reached a template's age. */
    @Transactional
    public BatchView generateDunning(String debtorType, LocalDate asOf) {
        var visible = access.requireAny(GENERATE);
        return dunning(type(debtorType), asOf == null ? clock.today() : asOf, visible, false);
    }

    /**
     * The weekly dunning job ({@link ArJobs}): drafts the batch for every debtor of the type, as no user. The batch is
     * still reviewed, submitted and released by people ({@value #WORKFLOW}); an empty run drafts nothing
     * ({@code NO_LETTERS}).
     */
    @Transactional
    public BatchView generateScheduledDunning(String debtorType, LocalDate asOf) {
        return dunning(type(debtorType), asOf, ph.gov.pcso.fas.shared.security.DataScope.all(), true);
    }

    private BatchView dunning(String type, LocalDate d, ph.gov.pcso.fas.shared.security.DataScope visible, boolean scheduled) {
        var set = templates(d);
        var batch = scheduled
                ? batches.save(new LetterBatch("DUNNING", type, d, "Drafted by the weekly dunning job", set.versionId(), null, clock.now()).scheduled())
                : batches.save(new LetterBatch("DUNNING", type, d, null, set.versionId(), currentUser.requireId(), clock.now()));
        int n = 0;
        for (var debt : debts(type, d, visible)) {
            var t = LetterTemplates.dunningFor(set.items(), type, debt.days());
            if (t.isEmpty() || letters.alreadySent(type, debt.debtorId(), t.get().code(), debt.oldestDate())) {
                continue;
            }
            letters.save(draft(batch, debt, t.get(), d));
            n++;
        }
        return finish(batch, n, "Dunning");
    }

    /** Drafts demand letters with one template for the debtors matching user-defined criteria (TOR 25.1.19). */
    @Transactional
    public BatchView generateDemand(DemandCriteria c) {
        var visible = access.requireAny(GENERATE);
        var type = type(c.debtorType());
        var d = clock.today();
        var set = templates(d);
        var t = set.items().stream().filter(x -> x.code().equals(c.templateCode()) && "DEMAND".equals(x.kind()) && type.equals(x.debtorType()))
                .findFirst().orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_TEMPLATE", "No approved DEMAND template " + c.templateCode()
                        + " for " + type.toLowerCase() + "s"));
        var unit = c.orgUnitCode() == null || c.orgUnitCode().isBlank() ? null
                : org.unitByCodeOn(c.orgUnitCode().trim(), d).orElseThrow(() -> new Errors.NotFound("Org unit " + c.orgUnitCode())).id();
        var criteria = "template " + t.code() + (c.minAmount() == null ? "" : ", at least " + c.minAmount().toPlainString())
                + (c.oldestFrom() == null ? "" : ", oldest debt from " + c.oldestFrom()) + (c.oldestTo() == null ? "" : " to " + c.oldestTo())
                + (unit == null ? "" : ", under " + c.orgUnitCode().trim());
        var batch = batches.save(new LetterBatch("DEMAND", type, d, criteria, set.versionId(), currentUser.requireId(), clock.now()));
        int n = 0;
        for (var debt : debts(type, d, visible)) {
            if ((c.minAmount() != null && debt.amount().compareTo(c.minAmount()) < 0)
                    || (c.oldestFrom() != null && debt.oldestDate().isBefore(c.oldestFrom()))
                    || (c.oldestTo() != null && debt.oldestDate().isAfter(c.oldestTo()))
                    || (unit != null && !org.selfAndAncestorsOn(debt.orgUnitId(), d).contains(unit))) {
                continue;
            }
            letters.save(draft(batch, debt, t, d));
            n++;
        }
        return finish(batch, n, "Demand");
    }

    private BatchView finish(LetterBatch batch, int n, String what) {
        if (n == 0) {
            throw new Errors.RuleViolation("NO_LETTERS", "No debtor needs a letter on these terms");
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "letters", "LETTERS_DRAFTED").object("LetterBatch", batch.getPublicId())
                .after(Map.of("kind", batch.getKind(), "debtorType", batch.getDebtorType(), "letters", n)).build());
        return view(batch, true);
    }

    private Letter draft(LetterBatch batch, Debt debt, LetterTemplates.Template t, LocalDate d) {
        var values = Map.of("debtorName", debt.name(), "debtorCode", debt.code(), "amountDue", peso(debt.amount()), "oldestDate",
                debt.oldestDate().toString(), "daysOverdue", Long.toString(debt.days()), "asOf", d.toString());
        return new Letter(batch.getId(), debt.debtorType(), debt.debtorId(), debt.code(), debt.name(), t.code(), debt.amount(), debt.oldestDate(),
                (int) debt.days(), LetterTemplates.render(t.subject(), values), LetterTemplates.render(t.body(), values));
    }

    @Transactional
    public LetterView discard(UUID letterId) {
        access.requireAny(GENERATE);
        var l = letters.findByPublicId(letterId).orElseThrow(() -> new Errors.NotFound("Letter"));
        ArScopes.requireUnit(access, GENERATE, unitOf(l), "Letter");
        batches.lockByPublicId(batches.findById(l.getBatchId()).orElseThrow().getPublicId()).orElseThrow().requireDraft();
        l.discard();
        return view(l);
    }

    /** Submits the batch for release authorization (TOR 25.1.18). */
    @Transactional
    public BatchView submit(UUID batchId) {
        access.requireAny(GENERATE);
        var b = batches.lockByPublicId(batchId).orElseThrow(() -> new Errors.NotFound("Letter batch"));
        requireBatch(GENERATE, b);
        var live = letters.findByBatchIdOrderByDebtorCodeAsc(b.getId()).stream().filter(l -> "DRAFT".equals(l.getStatus())).toList();
        if (live.isEmpty()) {
            throw new Errors.RuleViolation("NO_LETTERS", "Every letter in the batch was discarded");
        }
        b.submitted();
        // a batch of one office goes to that office's approvers; a batch across offices stays with head office (Inc 165)
        var units = live.stream().map(this::unitOf).distinct().toList();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, b.getPublicId().toString(), "Release " + live.size() + " " + b.getKind().toLowerCase()
                + " letters to " + b.getDebtorType().toLowerCase() + "s as of " + b.getAsOf(), live.stream().map(Letter::getAmountDue)
                .reduce(BigDecimal.ZERO, BigDecimal::add), "PHP", null, units.size() == 1 ? units.get(0) : null, Set.of()));
        return view(b, true);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var b = batches.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var items = letters.findByBatchIdOrderByDebtorCodeAsc(b.getId());
        switch (e.outcome()) {
            case APPROVED -> {
                var d = clock.today();
                for (var l : items) {
                    if (!"DRAFT".equals(l.getStatus())) {
                        continue;
                    }
                    var unitCode = org.unit(unitOf(l)).orElseThrow().code();
                    var no = numbering.allocate(SERIES, Map.of("ORG_UNIT", unitCode, "KIND", b.getKind()), d, "AR_LETTER", l.getPublicId().toString());
                    var values = Map.of("letterNo", no.number());
                    l.released(no.number(), no.id(), LetterTemplates.render(l.getSubject(), values), LetterTemplates.render(l.getBody(), values), clock.now());
                }
                b.decided("RELEASED", e.actorUserId(), clock.now());
            }
            case RETURNED, CANCELLED -> b.decided("DRAFT", e.actorUserId(), clock.now());
            case REJECTED -> {
                items.stream().filter(l -> "DRAFT".equals(l.getStatus())).forEach(Letter::discard);
                b.decided("REJECTED", e.actorUserId(), clock.now());
            }
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "letters", "LETTERS_" + b.getStatus()).object("LetterBatch", b.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<BatchView> batches() {
        var visible = access.requireAny(AgentService.READ);
        return batches.findAllByOrderByCreatedAtDesc().stream().filter(b -> visible.everything() || inScope(visible, b)).map(b -> view(b, false)).toList();
    }

    @Transactional(readOnly = true)
    public BatchView batch(UUID id) {
        access.requireAny(AgentService.READ);
        var b = batches.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Letter batch"));
        requireBatch(AgentService.READ, b);
        return view(b, true);
    }

    /** A batch has no office of its own: it is the user's when every letter's debtor is in one of their offices (Inc 165). */
    private boolean inScope(ph.gov.pcso.fas.shared.security.DataScope scope, LetterBatch b) {
        return letters.findByBatchIdOrderByDebtorCodeAsc(b.getId()).stream().allMatch(l -> scope.allowsUnit(unitOf(l)));
    }

    private void requireBatch(String permission, LetterBatch b) {
        var scope = access.requireAny(permission);
        if (!scope.everything() && !inScope(scope, b)) {
            throw access.outOfScope(permission, "Letter batch");
        }
    }

    /** Letters released to one debtor, newest first, for the collection case. */
    List<LetterView> releasedTo(String debtorType, long debtorId) {
        return letters.findByDebtorTypeAndDebtorIdOrderByIdDesc(debtorType, debtorId).stream().filter(l -> "RELEASED".equals(l.getStatus()))
                .map(this::view).toList();
    }

    /** The debts within {@code scope}: an agent's receivables by its branch and their fund, an employee's advances by theirs. */
    private List<Debt> debts(String type, LocalDate d, ph.gov.pcso.fas.shared.security.DataScope scope) {
        if ("EMPLOYEE".equals(type)) {
            return employees.overdueDebts(d, scope);
        }
        var byAgent = new TreeMap<Long, BigDecimal>();
        var oldest = new HashMap<Long, LocalDate>();
        var branches = new HashMap<Long, Long>();
        for (var r : receivables.openAsOf(d)) {
            if (!scope.everything() && !scope.allows(branches.computeIfAbsent(r.getAgentId(), id -> agents.findById(id).orElseThrow().getBranchUnitId()),
                    r.getFundCode())) {
                continue;
            }
            byAgent.merge(r.getAgentId(), r.getOpenAmount(), BigDecimal::add);
            oldest.merge(r.getAgentId(), r.getBusinessDate(), (a, b) -> a.isBefore(b) ? a : b);
        }
        var out = new ArrayList<Debt>();
        byAgent.forEach((id, sum) -> {
            var a = agents.findById(id).orElseThrow();
            var o = oldest.get(id);
            out.add(new Debt("AGENT", id, a.getAgencyCode(), a.getAgencyName(), a.getBranchUnitId(), sum, o, ChronoUnit.DAYS.between(o, d)));
        });
        return out;
    }

    private long unitOf(Letter l) {
        if ("AGENT".equals(l.getDebtorType())) {
            return agents.findById(l.getDebtorId()).orElseThrow().getBranchUnitId();
        }
        return employees.orgUnitOf(l.getDebtorId());
    }

    private ArSettings.VersionedList<LetterTemplates.Template> templates(LocalDate d) {
        return settings.letterTemplates(d).orElseThrow(() -> new Errors.RuleViolation("NO_LETTER_TEMPLATES",
                "PCSO has not approved letter templates (" + ArSettings.LETTER_TEMPLATES + ")"));
    }

    private static String type(String t) {
        var s = t == null ? "" : t.trim().toUpperCase(Locale.ROOT);
        if (!s.equals("AGENT") && !s.equals("EMPLOYEE")) {
            throw new Errors.RuleViolation("INVALID_DEBTOR_TYPE", "Letters go to AGENT or EMPLOYEE debtors");
        }
        return s;
    }

    static String peso(BigDecimal v) {
        var f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return "PHP " + f.format(v);
    }

    private BatchView view(LetterBatch b, boolean withItems) {
        var items = letters.findByBatchIdOrderByDebtorCodeAsc(b.getId());
        var live = items.stream().filter(l -> !"DISCARDED".equals(l.getStatus())).toList();
        return new BatchView(b.getPublicId(), b.getKind(), b.getDebtorType(), b.getAsOf(), b.getCriteria(), b.getStatus(), b.getCreatedAt(), live.size(),
                items.size() - live.size(), live.stream().map(Letter::getAmountDue).reduce(BigDecimal.ZERO, BigDecimal::add),
                withItems ? items.stream().map(this::view).toList() : List.of());
    }

    private LetterView view(Letter l) {
        return new LetterView(l.getPublicId(), l.getLetterNo(), l.getDebtorType(), l.getDebtorCode(), l.getDebtorName(), l.getTemplateCode(),
                l.getAmountDue(), l.getOldestDate(), l.getDaysOverdue(), l.getSubject(), l.getBody(), l.getStatus(), l.getReleasedAt());
    }
}
