package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Impairment of PPE (TOR 22.4.17-18). The accountant enters the recoverable amount PCSO has determined and its basis
 * (appraisal, inspection, indication of impairment); the loss is the carrying amount less that amount, computed again
 * when the chief accountant approves (FA_IMPAIRMENT). On approval it posts Dr {@code FA/IMPAIRMENT_LOSS} / Cr
 * {@code FA/ACCUMULATED_IMPAIRMENT} by class, fund and office, and later depreciation spreads the reduced carrying
 * amount over the remaining life. Which impairment standard applies and how its indications are assessed is PCSO's
 * accounting policy. A recoverable amount above the carrying amount of an impaired asset reverses the earlier losses, up to
 * what they were (Dr {@code FA/ACCUMULATED_IMPAIRMENT} / Cr {@code FA/IMPAIRMENT_REVERSAL}). Semi-expendables still in
 * storage are impaired too (COA Circular 2022-004 §4.16).
 */
@Service
class ImpairmentService {

    private final ImpairmentRepository impairments;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final DepreciationRunRepository runs;
    private final AssetHistory history;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ImpairmentService(ImpairmentRepository impairments, AssetRepository assets, AssetClassRepository classes, DepreciationRunRepository runs,
            AssetHistory history, OrgDirectory org, PostingApi posting, AccountDetermination rules, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.impairments = impairments;
        this.assets = assets;
        this.classes = classes;
        this.runs = runs;
        this.history = history;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record Request(UUID assetId, LocalDate date, BigDecimal recoverableAmount, String basis) {
    }

    record ImpairmentView(UUID id, UUID assetId, String propertyNo, String description, String classCode, LocalDate date, BigDecimal carryingAmount,
            BigDecimal recoverableAmount, BigDecimal loss, String basis, String status, boolean mine, String decisionReason, UUID journalId) {
    }

    @Transactional
    public ImpairmentView request(Request in) {
        access.requireAny(Fa.IMPAIRMENT_PREPARE);
        var a = assets.findByPublicId(in.assetId() == null ? new UUID(0, 0) : in.assetId()).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.IMPAIRMENT_PREPARE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        var cls = classes.findById(a.getClassId()).orElseThrow();
        if (a.isExpensed()) {
            throw new Errors.RuleViolation("EXPENSED", a.getPropertyNo() + " was expensed when issued; only PPE and semi-expendables still in storage are impaired");
        }
        if (Set.of(Asset.Status.PENDING, Asset.Status.REJECTED, Asset.Status.DISPOSED).contains(a.getStatus())) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus());
        }
        if (a.isHeldForSale()) {
            throw new Errors.Conflict("HELD_FOR_SALE", a.getPropertyNo() + " is held for sale; remeasure it at fair value less costs to sell (PFRS 5 ¶20)");
        }
        var date = in.date() == null ? clock.today() : in.date();
        if (date.isAfter(clock.today()) || date.isBefore(a.getAcquisitionDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The impairment date must be between the acquisition date and today");
        }
        var recoverable = in.recoverableAmount();
        if (recoverable == null || recoverable.signum() < 0 || recoverable.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the recoverable amount in pesos and centavos");
        }
        if (in.basis() == null || in.basis().isBlank()) {
            throw new Errors.RuleViolation("BASIS_REQUIRED", "State how the recoverable amount was determined (e.g. appraisal report no.)");
        }
        var carryingNow = a.bookValue();
        if (carryingNow.compareTo(recoverable) > 0 && recoverable.compareTo(a.getResidualValue()) < 0) {
            throw new Errors.RuleViolation("BELOW_RESIDUAL", "The recoverable amount is below the residual value of " + DocumentFormat.amount(a.getResidualValue())
                    + "; revising the residual value is not supported (CL-081)");
        }
        requireDepreciatedBefore(a, date);
        var carrying = a.bookValue();
        if (carrying.compareTo(recoverable) == 0 || (carrying.compareTo(recoverable) < 0 && a.getAccumulatedImpairment().signum() <= 0)) {
            throw new Errors.RuleViolation("NOT_IMPAIRED", "The carrying amount " + DocumentFormat.amount(carrying) + " does not exceed the recoverable amount"
                    + (carrying.compareTo(recoverable) < 0 ? ", and no earlier impairment loss is there to reverse" : ""));
        }
        if (impairments.existsByAssetIdAndStatus(a.getId(), Impairment.Status.PENDING)) {
            throw new Errors.Conflict("IMPAIRMENT_PENDING", "An impairment of " + a.getPropertyNo() + " is already awaiting approval");
        }
        var imp = impairments.save(new Impairment(a.getId(), date, carrying, recoverable.setScale(2), in.basis().trim(), currentUser.requireId(),
                clock.now()));
        var office = org.unit(a.getOrgUnitId()).orElseThrow();
        workflow.start(new WorkflowApi.StartRequest(Fa.IMPAIRMENT_WORKFLOW, imp.getPublicId().toString(), "Impairment of " + a.getPropertyNo() + " · "
                + carrying.subtract(recoverable).toPlainString(), carrying.subtract(recoverable), "PHP", a.getFundCode(), office.id(), Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "impairment", "IMPAIRMENT_REQUESTED").object("Asset", a.getPropertyNo())
                .after(Map.of("carrying", carrying.toPlainString(), "recoverable", recoverable.toPlainString())).reason(in.basis()).build());
        return view(imp);
    }

    /** The carrying amount must include depreciation up to the month before the impairment. */
    private static void requireDepreciatedBefore(Asset a, LocalDate date) {
        if (a.getUsefulLifeMonths() == null || a.getDepreciationStart() == null) {
            return;
        }
        var before = YearMonth.from(date).minusMonths(1);
        var due = Depreciation.through(a.getAcquisitionCost(), a.getResidualValue(), a.getUsefulLifeMonths(), YearMonth.from(a.getDepreciationStart()),
                a.getDepreciatedThrough() == null ? null : YearMonth.from(a.getDepreciatedThrough()), a.getAccumulatedDepreciation(),
                a.getAccumulatedImpairment(), a.remeasured(), before);
        if (due.months() > 0) {
            throw new Errors.RuleViolation("DEPRECIATION_DUE", "Run depreciation up to " + before + " first, so the carrying amount is current");
        }
    }

    void complete(WorkflowEvents.InstanceCompleted e) {
        var imp = impairments.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var now = Instant.from(clock.now());
        switch (e.outcome()) {
            case APPROVED -> {
                if (runs.anyOpen()) {
                    throw new Errors.Conflict("RUN_OPEN", "A depreciation run is being prepared or approved; finish it before approving the impairment");
                }
                var a = assets.lockByIds(List.of(imp.getAssetId())).getFirst();
                if (a.getStatus() == Asset.Status.DISPOSED) {
                    throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " has been disposed");
                }
                var carrying = a.bookValue();
                var loss = carrying.subtract(imp.getRecoverableAmount());
                if (loss.signum() < 0) {
                    // a reversal, up to the impairment losses recognized before (the carrying amount without impairment)
                    loss = loss.max(a.getAccumulatedImpairment().negate());
                }
                if (loss.signum() == 0) {
                    throw new Errors.RuleViolation("NOT_IMPAIRED", "The carrying amount is now " + DocumentFormat.amount(carrying) + "; reject this impairment");
                }
                var cls = classes.findById(a.getClassId()).orElseThrow().getCode();
                var unit = org.unit(a.getOrgUnitId()).orElseThrow().publicId();
                var fund = a.getFundCode();
                var date = imp.getImpairmentDate();
                var reversal = loss.signum() < 0;
                var amount = loss.abs();
                var text = (reversal ? "Reversal of impairment of " : "Impairment of ") + a.getPropertyNo();
                var accumulated = rules.account(Fa.EVENT, "ACCUMULATED_IMPAIRMENT", fund, cls, date);
                var other = rules.account(Fa.EVENT, reversal ? "IMPAIRMENT_REVERSAL" : "IMPAIRMENT_LOSS", fund, cls, date);
                var journal = posting.post(new PostingApi.PostingRequest(Fa.MODULE, "IMPAIRMENT", a.getPropertyNo() + "/" + date, reversal ? "REVERSED" : "IMPAIRED",
                        "imp:" + imp.getPublicId(), date, clock.today(), false, text, List.of(
                                new PostingApi.Line(reversal ? accumulated : other, fund, unit, amount, null, text, null, null),
                                new PostingApi.Line(reversal ? other : accumulated, fund, unit, null, amount, text, null, null)))
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now()))
                        .journalId();
                a.impaired(loss);
                imp.approved(carrying, loss, journal, e.actorUserId(), e.reason(), now);
                history.record(a, date, "IMPAIRED", "IMPAIRMENT", null, loss, "Recoverable amount " + DocumentFormat.amount(imp.getRecoverableAmount()) + ": "
                        + imp.getBasis(), e.actorUserId());
            }
            case REJECTED -> imp.ended(Impairment.Status.REJECTED, e.actorUserId(), e.reason(), now);
            case RETURNED, CANCELLED -> imp.ended(Impairment.Status.CANCELLED, e.actorUserId(), e.reason(), now);
        }
        audit.record(AuditEntry.of(Fa.MODULE, "impairment", "IMPAIRMENT_" + e.outcome().name()).object("Impairment", imp.getPublicId())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<ImpairmentView> list(String status) {
        var visible = access.requireAny(Fa.READ);
        var s = status == null || status.isBlank() ? null : Impairment.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return impairments.search(s).stream().filter(i -> {
            var a = assets.findById(i.getAssetId()).orElseThrow();
            return visible.allows(a.getOrgUnitId(), a.getFundCode());
        }).map(this::view).toList();
    }

    ImpairmentView view(Impairment i) {
        var a = assets.findById(i.getAssetId()).orElseThrow();
        return new ImpairmentView(i.getPublicId(), a.getPublicId(), a.getPropertyNo(), a.getDescription(), classes.findById(a.getClassId()).orElseThrow().getCode(),
                i.getImpairmentDate(), i.getCarryingAmount(), i.getRecoverableAmount(), i.getLoss() != null ? i.getLoss()
                        : i.getCarryingAmount().subtract(i.getRecoverableAmount()), i.getBasis(), i.getStatus().name(), i.getPreparedBy() == currentUser.requireId(),
                i.getDecisionReason(), i.getJournalId());
    }
}
