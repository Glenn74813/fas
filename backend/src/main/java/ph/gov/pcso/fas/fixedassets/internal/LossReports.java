package ph.gov.pcso.fas.fixedassets.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** A report of lost, stolen, damaged or destroyed property (RLSDDP/RLSDDSP) and the relief from accountability it supports. */
@Entity
@Table(name = "loss_report", schema = "fa")
class LossReport extends BaseEntity {

    enum Status { REPORTED, RELIEF_REQUESTED, CHARGED, RELIEVED, RELIEF_DENIED }

    @Column(name = "asset_id", nullable = false, updatable = false)
    private long assetId;
    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private String kind;
    @Column(name = "report_date", nullable = false, updatable = false)
    private LocalDate reportDate;
    @Column(name = "circumstances", nullable = false, updatable = false, length = 2000)
    private String circumstances;
    @Column(name = "accountable_employee_id", updatable = false)
    private Long accountableEmployeeId;
    @Column(name = "accountable_name", nullable = false, updatable = false, length = 300)
    private String accountableName;
    @Column(name = "issued", nullable = false, updatable = false)
    private boolean issued;
    @Column(name = "carrying_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal carryingAmount;
    @Column(name = "replacement_cost", updatable = false, precision = 19, scale = 4)
    private BigDecimal replacementCost;
    @Column(name = "charge_amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal chargeAmount;
    @Column(name = "relief_due", nullable = false, updatable = false)
    private LocalDate reliefDue;
    @Column(name = "relief_requested_on")
    private LocalDate reliefRequestedOn;
    @Column(name = "relief_reference", length = 200)
    private String reliefReference;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status = Status.REPORTED;
    @Column(name = "charge_journal_id")
    private UUID chargeJournalId;
    @Column(name = "relief_journal_id")
    private UUID reliefJournalId;
    @Column(name = "decision_date")
    private LocalDate decisionDate;
    @Column(name = "decision_reference", length = 200)
    private String decisionReference;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LossReport() {
    }

    LossReport(long assetId, String kind, LocalDate reportDate, String circumstances, Long accountableEmployeeId, String accountableName, boolean issued,
            BigDecimal carryingAmount, BigDecimal replacementCost, BigDecimal chargeAmount, LocalDate reliefDue, long createdBy, Instant createdAt) {
        this.assetId = assetId;
        this.kind = kind;
        this.reportDate = reportDate;
        this.circumstances = circumstances;
        this.accountableEmployeeId = accountableEmployeeId;
        this.accountableName = accountableName;
        this.issued = issued;
        this.carryingAmount = carryingAmount;
        this.replacementCost = replacementCost;
        this.chargeAmount = chargeAmount;
        this.reliefDue = reliefDue;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    void charged(UUID journal) {
        chargeJournalId = journal;
        if (status == Status.REPORTED) {
            status = Status.CHARGED;
        }
    }

    void reliefRequested(LocalDate on, String reference) {
        if (status != Status.REPORTED && status != Status.CHARGED) {
            throw new Errors.Conflict("LOSS_STATUS", "Relief can be requested only while the loss is reported or charged; it is " + status);
        }
        reliefRequestedOn = on;
        reliefReference = reference;
        status = Status.RELIEF_REQUESTED;
    }

    void decided(boolean granted, LocalDate on, String reference, UUID reversal) {
        if (status != Status.RELIEF_REQUESTED) {
            throw new Errors.Conflict("LOSS_STATUS", "Record the request for relief first");
        }
        decisionDate = on;
        decisionReference = reference;
        reliefJournalId = reversal;
        status = granted ? Status.RELIEVED : Status.RELIEF_DENIED;
    }

    long getAssetId() {
        return assetId;
    }

    String getKind() {
        return kind;
    }

    LocalDate getReportDate() {
        return reportDate;
    }

    String getCircumstances() {
        return circumstances;
    }

    String getAccountableName() {
        return accountableName;
    }

    boolean isIssued() {
        return issued;
    }

    BigDecimal getCarryingAmount() {
        return carryingAmount;
    }

    BigDecimal getReplacementCost() {
        return replacementCost;
    }

    BigDecimal getChargeAmount() {
        return chargeAmount;
    }

    LocalDate getReliefDue() {
        return reliefDue;
    }

    LocalDate getReliefRequestedOn() {
        return reliefRequestedOn;
    }

    String getReliefReference() {
        return reliefReference;
    }

    Status getStatus() {
        return status;
    }

    UUID getChargeJournalId() {
        return chargeJournalId;
    }

    UUID getReliefJournalId() {
        return reliefJournalId;
    }

    LocalDate getDecisionDate() {
        return decisionDate;
    }

    String getDecisionReference() {
        return decisionReference;
    }
}

interface LossReportRepository extends JpaRepository<LossReport, Long> {
    Optional<LossReport> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LossReport l where l.publicId = :id")
    Optional<LossReport> lockByPublicId(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LossReport l where l.status = ph.gov.pcso.fas.fixedassets.internal.LossReport.Status.REPORTED and l.reliefDue < :today order by l.id")
    List<LossReport> lockUnrequestedPastDue(@Param("today") LocalDate today);

    List<LossReport> findAllByOrderByReportDateDescIdDesc();
}

/**
 * Loss of property and relief from accountability (PD 1445 s.73; COA Circular 2022-004 §4.17-4.19; GAM Vol. I ch. 10
 * §41). The report (RLSDDP/RLSDDSP) marks the item lost, stolen, damaged or destroyed. The officer answerable for it
 * is charged Dr {@code FA/DUE_FROM_OFFICERS} / Cr {@code FA/OTHER_DEFERRED_CREDITS}: for property issued to an
 * end-user, on the report at its current replacement cost (§4.19); for property in storage, at its carrying amount when
 * no request for relief is filed within 30 days of the report (§4.18). Relief granted reverses the charge. Taking the
 * item off the books (Dr Loss of Assets) remains its disposal.
 */
@Service
class LossService {

    static final String MANAGE = "fa:loss:manage";
    static final int RELIEF_DAYS = 30;   // PD 1445 s.73: the period is fixed by law, not by PCSO
    private static final List<String> KINDS = List.of("LOST", "STOLEN", "DAMAGED", "DESTROYED");

    record ReportInput(UUID assetId, String kind, LocalDate reportDate, String circumstances, UUID accountableEmployeeId, BigDecimal replacementCost) {
    }

    record ReliefInput(LocalDate date, String reference) {
    }

    record DecisionInput(boolean granted, LocalDate date, String reference) {
    }

    record LossView(UUID id, String propertyNo, String description, String kind, LocalDate reportDate, String circumstances, String accountableName,
            boolean issued, BigDecimal carryingAmount, BigDecimal replacementCost, BigDecimal chargeAmount, LocalDate reliefDue, LocalDate reliefRequestedOn,
            String reliefReference, String status, UUID chargeJournalId, UUID reliefJournalId, LocalDate decisionDate, String decisionReference) {
    }

    private final LossReportRepository losses;
    private final AssetRepository assets;
    private final AssetHistory history;
    private final EmployeeDirectory employees;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    LossService(LossReportRepository losses, AssetRepository assets, AssetHistory history, EmployeeDirectory employees, OrgDirectory org, PostingApi posting,
            AccountDetermination rules, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.losses = losses;
        this.assets = assets;
        this.history = history;
        this.employees = employees;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional
    public LossView report(ReportInput in) {
        access.requireAny(MANAGE);
        var a = assets.findByPublicId(in.assetId()).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new Errors.RuleViolation("INVALID_KIND", "Report the property LOST, STOLEN, DAMAGED or DESTROYED");
        }
        if (in.circumstances() == null || in.circumstances().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Describe the circumstances of the loss");
        }
        var today = clock.today();
        var date = in.reportDate() == null ? today : in.reportDate();
        if (date.isAfter(today)) {
            throw new Errors.RuleViolation("FUTURE_DATE", "The report cannot be dated in the future");
        }
        var from = a.getStatus();
        if (from != Asset.Status.IN_STORAGE && from != Asset.Status.ISSUED && from != Asset.Status.FOR_REPAIR && !from.name().equals(kind)) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + from + "; it cannot be reported " + kind);
        }
        var issued = a.getCustodianId() != null;
        EmployeeDirectory.EmployeeRef officer;
        if (issued) {
            officer = employees.findById(a.getCustodianId()).orElseThrow();
        } else {
            officer = in.accountableEmployeeId() == null ? null : employees.find(in.accountableEmployeeId()).orElse(null);
            if (officer == null) {
                throw new Errors.RuleViolation("ACCOUNTABLE_REQUIRED", "Property in storage: choose the property or supply officer accountable for it");
            }
        }
        var carrying = a.isExpensed() ? BigDecimal.ZERO
                : a.getAcquisitionCost().subtract(a.getAccumulatedDepreciation()).subtract(a.getAccumulatedImpairment()).max(BigDecimal.ZERO);
        var replacement = in.replacementCost();
        if (replacement != null && (replacement.signum() < 0 || replacement.stripTrailingZeros().scale() > 2)) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the replacement cost in centavos");
        }
        if (issued && (replacement == null || replacement.signum() == 0)) {
            throw new Errors.RuleViolation("REPLACEMENT_COST_REQUIRED", "Property lost in an end-user's custody is charged at its current replacement cost "
                    + "in the same condition (COA Circular 2022-004 §4.19); give it");
        }
        var charge = issued ? replacement : carrying;
        if (!from.name().equals(kind)) {
            a.status(Asset.Status.valueOf(kind));
        }
        var loss = losses.save(new LossReport(a.getId(), kind, date, in.circumstances().trim(), officer.id(), officer.name(), issued, carrying, replacement,
                charge, date.plusDays(RELIEF_DAYS), currentUser.requireId(), Instant.from(clock.now())));
        history.record(a, date, "LOSS_REPORTED", "RLSDDP", null, charge, in.circumstances().trim(),
                currentUser.requireId());
        if (issued && charge.signum() > 0) {
            loss.charged(charge(loss, a, date));
        }
        audit.record(AuditEntry.of(Fa.MODULE, "losses", "LOSS_REPORTED").object("Asset", a.getPropertyNo()).severity(AuditEntry.Severity.HIGH)
                .after(Map.of("kind", kind, "accountable", officer.name(), "charge", charge.toPlainString())).build());
        return view(loss, a);
    }

    @Transactional
    public LossView requestRelief(UUID id, ReliefInput in) {
        access.requireAny(MANAGE);
        var loss = losses.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Loss report"));
        requireLoss(loss);
        if (in.reference() == null || in.reference().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reference of the request for relief filed with COA");
        }
        var on = in.date() == null ? clock.today() : in.date();
        if (on.isBefore(loss.getReportDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The request cannot predate the report");
        }
        loss.reliefRequested(on, in.reference().trim());
        var a = assets.findById(loss.getAssetId()).orElseThrow();
        audit.record(AuditEntry.of(Fa.MODULE, "losses", "RELIEF_REQUESTED").object("Asset", a.getPropertyNo()).transactionRef(in.reference().trim()).build());
        return view(loss, a);
    }

    @Transactional
    public LossView decide(UUID id, DecisionInput in) {
        access.requireAny(MANAGE);
        var loss = losses.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Loss report"));
        requireLoss(loss);
        if (in.reference() == null || in.reference().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reference of the COA decision on the request for relief");
        }
        var on = in.date() == null ? clock.today() : in.date();
        var a = assets.findById(loss.getAssetId()).orElseThrow();
        UUID reversal = null;
        if (in.granted() && loss.getChargeJournalId() != null) {
            reversal = posting.reverse(loss.getChargeJournalId(), on, "Relief from accountability granted for " + a.getPropertyNo() + " (" + in.reference().trim() + ")",
                    Fa.MODULE).journalId();
        }
        if (!in.granted() && loss.getChargeJournalId() == null && loss.getChargeAmount().signum() > 0) {
            loss.charged(charge(loss, a, on));
        }
        loss.decided(in.granted(), on, in.reference().trim(), reversal);
        history.record(a, on, "RELIEF", "RLSDDP", in.reference().trim(), loss.getChargeAmount(), in.granted() ? "Relief granted" : "Relief denied",
                currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "losses", in.granted() ? "RELIEF_GRANTED" : "RELIEF_DENIED").object("Asset", a.getPropertyNo())
                .severity(AuditEntry.Severity.HIGH).transactionRef(in.reference().trim()).build());
        return view(loss, a);
    }

    /** Charges the officers whose losses of property in storage have no request for relief 30 days after the report (§4.18). */
    @Transactional
    public int chargeUnrequested(LocalDate today) {
        var due = losses.lockUnrequestedPastDue(today);
        for (var loss : due) {
            var a = assets.findById(loss.getAssetId()).orElseThrow();
            if (loss.getChargeAmount().signum() > 0) {
                loss.charged(charge(loss, a, today));
            } else {
                loss.charged(null);
            }
            audit.record(AuditEntry.of(Fa.MODULE, "losses", "LOSS_CHARGED").object("Asset", a.getPropertyNo())
                    .after(Map.of("amount", loss.getChargeAmount().toPlainString(), "reason", "No request for relief within 30 days")).build());
        }
        return due.size();
    }

    @Transactional(readOnly = true)
    public List<LossView> list() {
        var visible = access.requireAny(Fa.READ);
        return losses.findAllByOrderByReportDateDescIdDesc().stream().map(l -> java.util.Map.entry(l, assets.findById(l.getAssetId()).orElseThrow()))
                .filter(e -> visible.allows(e.getValue().getOrgUnitId(), e.getValue().getFundCode())).map(e -> view(e.getKey(), e.getValue())).toList();
    }

    /** A loss report belongs to its asset's office (Inc 166). */
    private void requireLoss(LossReport loss) {
        var a = assets.findById(loss.getAssetId()).orElseThrow();
        access.requireRecord(MANAGE, a.getOrgUnitId(), a.getFundCode(), "Loss report");
    }

    private UUID charge(LossReport loss, Asset a, LocalDate date) {
        var unit = org.unit(a.getOrgUnitId()).orElseThrow().publicId();
        var text = "Loss of " + a.getPropertyNo() + " charged to " + loss.getAccountableName();
        return posting.post(new PostingApi.PostingRequest(Fa.MODULE, "LOSS_REPORT", a.getPropertyNo() + " " + loss.getReportDate(), "CHARGED", "fa-loss:" + loss.getPublicId(), date, date,
                false, text, List.of(
                        new PostingApi.Line(rules.account(Fa.EVENT, "DUE_FROM_OFFICERS", a.getFundCode(), null, date), a.getFundCode(), unit,
                                loss.getChargeAmount(), null, text, null, null),
                        new PostingApi.Line(rules.account(Fa.EVENT, "OTHER_DEFERRED_CREDITS", a.getFundCode(), null, date), a.getFundCode(), unit,
                                null, loss.getChargeAmount(), text, null, null)))).journalId();
    }

    private static LossView view(LossReport l, Asset a) {
        return new LossView(l.getPublicId(), a.getPropertyNo(), a.getDescription(), l.getKind(), l.getReportDate(), l.getCircumstances(), l.getAccountableName(),
                l.isIssued(), l.getCarryingAmount(), l.getReplacementCost(), l.getChargeAmount(), l.getReliefDue(), l.getReliefRequestedOn(), l.getReliefReference(),
                l.getStatus().name(), l.getChargeJournalId(), l.getReliefJournalId(), l.getDecisionDate(), l.getDecisionReference());
    }
}

@RestController
@RequestMapping("/api/v1/property/losses")
class LossController {

    private final LossService losses;

    LossController(LossService losses) {
        this.losses = losses;
    }

    @GetMapping
    public List<LossService.LossView> list() {
        return losses.list();
    }

    @PostMapping
    public LossService.LossView report(@RequestBody LossService.ReportInput b) {
        return losses.report(b);
    }

    @PostMapping("/{id}/relief-request")
    public LossService.LossView requestRelief(@PathVariable UUID id, @RequestBody LossService.ReliefInput b) {
        return losses.requestRelief(id, b);
    }

    @PostMapping("/{id}/relief-decision")
    public LossService.LossView decide(@PathVariable UUID id, @RequestBody LossService.DecisionInput b) {
        return losses.decide(id, b);
    }
}

/** Daily property duties: ending low-valued accountability at the end of useful life, and charging unrequested losses. */
@Component
class PropertyJobs {

    private final AccountabilityService accountability;
    private final LossService losses;
    private final BusinessClock clock;

    PropertyJobs(AccountabilityService accountability, LossService losses, BusinessClock clock) {
        this.accountability = accountability;
        this.losses = losses;
        this.clock = clock;
    }

    @Scheduled(cron = "${fas.property.daily-cron:0 15 1 * * *}", zone = "Asia/Manila")
    void daily() {
        var today = clock.today();
        accountability.endLowValuedLives(today);
        losses.chargeUnrequested(today);
    }
}
