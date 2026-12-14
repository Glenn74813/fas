package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Disposal of property by an approved mode (TOR 22.7.1; modes from {@code fa.disposal-modes}), numbered
 * {@value Fa#DISPOSAL_SERIES} and approved ({@value Fa#DISPOSAL_WORKFLOW}). Property in storage, unserviceable, lost,
 * stolen, damaged or destroyed can be disposed; issued property is returned first. On approval, per asset:
 * Dr {@code FA/ACCUMULATED_DEPRECIATION}, Dr {@code FA/ACCUMULATED_IMPAIRMENT} and Dr {@code FA/DISPOSAL_PROCEEDS} (what the mode brings) / Cr
 * {@code FA/ASSET} at cost, the difference to {@code FA/DISPOSAL_GAIN} or {@code FA/DISPOSAL_LOSS}. Semi-expendables
 * already expensed carry no cost: only proceeds are recorded, as a gain.
 */
@Service
class DisposalService {

    private static final Set<Asset.Status> DISPOSABLE = EnumSet.of(Asset.Status.IN_STORAGE, Asset.Status.UNSERVICEABLE, Asset.Status.LOST,
            Asset.Status.STOLEN, Asset.Status.DAMAGED, Asset.Status.DESTROYED);

    private final DisposalRepository disposals;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final AccountabilityRepository accountabilities;
    private final AssetHistory history;
    private final FaSettings settings;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    DisposalService(DisposalRepository disposals, AssetRepository assets, AssetClassRepository classes, AccountabilityRepository accountabilities,
            AssetHistory history, FaSettings settings, OrgDirectory org, PostingApi posting, AccountDetermination rules, NumberingApi numbering,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.disposals = disposals;
        this.assets = assets;
        this.classes = classes;
        this.accountabilities = accountabilities;
        this.history = history;
        this.settings = settings;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record LineInput(UUID assetId, BigDecimal proceeds) {
    }

    record DisposalInput(String mode, LocalDate date, String reason, List<LineInput> lines) {
    }

    record LineView(String propertyNo, String description, String status, BigDecimal proceeds, BigDecimal cost, BigDecimal accumulated, BigDecimal bookValue,
            BigDecimal gainLoss) {
    }

    record DisposalView(UUID id, String docNo, String mode, String modeName, String fundCode, LocalDate date, String reason, String status, boolean mine,
            String decisionReason, UUID journalId, BigDecimal proceeds, List<LineView> lines) {
    }

    @Transactional
    public DisposalView create(DisposalInput in) {
        access.requireAny(Fa.DISPOSE_CREATE);
        var date = in.date() == null ? clock.today() : in.date();
        var modes = settings.modes(date);
        var mode = modes.modes().stream().filter(m -> m.code().equals(in.mode() == null ? "" : in.mode().trim().toUpperCase(Locale.ROOT))).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_MODE", "Choose an approved mode of disposal"));
        if (in.reason() == null || in.reason().isBlank() || in.reason().length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the basis of the disposal (e.g. the IIRUP or the committee's resolution)");
        }
        var input = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (input.isEmpty() || input.stream().map(LineInput::assetId).distinct().count() != input.size()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the item(s) to dispose, each once");
        }
        var funds = new HashSet<String>();
        var lines = new ArrayList<DisposalLine>();
        for (var l : input) {
            var a = assets.findByPublicId(l.assetId()).orElseThrow(() -> new Errors.NotFound("Asset"));
            access.requireRecord(Fa.DISPOSE_CREATE, a.getOrgUnitId(), a.getFundCode(), "Asset");
            if (a.isHeldForSale()) {
                throw new Errors.Conflict("HELD_FOR_SALE", a.getPropertyNo() + " is held for sale; record its sale under PFRS year-end, Property measurement");
            }
            if (!DISPOSABLE.contains(a.getStatus()) || (a.getStatus() == Asset.Status.IN_STORAGE && a.getCustodianId() != null)) {
                throw new Errors.Conflict("NOT_DISPOSABLE", a.getPropertyNo() + " is " + a.getStatus() + "; return issued property to storage first");
            }
            if (disposals.inProgress(a.getId(), -1)) {
                throw new Errors.Conflict("DISPOSAL_IN_PROGRESS", a.getPropertyNo() + " is on another disposal in progress");
            }
            var proceeds = l.proceeds() == null ? BigDecimal.ZERO : l.proceeds();
            if (proceeds.signum() < 0 || proceeds.stripTrailingZeros().scale() > 2 || (!mode.proceeds() && proceeds.signum() > 0)) {
                throw new Errors.RuleViolation("INVALID_PROCEEDS", mode.name() + (mode.proceeds() ? ": proceeds in centavos" : " brings no proceeds"));
            }
            funds.add(a.getFundCode());
            lines.add(new DisposalLine(a.getId(), proceeds));
        }
        if (funds.size() > 1) {
            throw new Errors.RuleViolation("MIXED_FUNDS", "Property of different funds is disposed on separate documents");
        }
        var d = disposals.save(new Disposal(mode.code(), modes.versionId(), funds.iterator().next(), date, in.reason().trim(), lines, currentUser.requireId(),
                clock.now()));
        return view(d);
    }

    @Transactional
    public DisposalView submit(UUID id) {
        var d = own(id);
        var first = assets.findById(d.getLines().get(0).getAssetId()).orElseThrow();
        var office = org.unit(first.getOrgUnitId()).orElseThrow();
        var no = d.getDocNo() != null ? null : numbering.allocate(Fa.DISPOSAL_SERIES, Map.of("FUND", d.getFundCode(), "ORG_UNIT", office.code()),
                d.getDisposalDate(), Fa.DISPOSAL_SERIES, d.getPublicId().toString());
        var number = no == null ? d.getDocNo() : no.number();
        var value = d.getLines().stream().map(l -> assets.findById(l.getAssetId()).orElseThrow().getAcquisitionCost()).reduce(BigDecimal.ZERO, BigDecimal::add);
        workflow.start(new WorkflowApi.StartRequest(Fa.DISPOSAL_WORKFLOW, d.getPublicId().toString(), "Disposal " + number + " · " + d.getMode() + " · "
                + d.getLines().size() + " item(s)", value, "PHP", d.getFundCode(), office.id(), Set.of()));
        d.submitted(number, no == null ? null : no.id());
        return view(d);
    }

    @Transactional
    public DisposalView cancel(UUID id, String reason) {
        var d = own(id);
        d.cancelled(reason == null || reason.isBlank() ? "cancelled" : reason.trim());
        if (d.getNumberAllocationId() != null) {
            numbering.voidNumber(d.getNumberAllocationId(), "Disposal cancelled");
        }
        return view(d);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var d = disposals.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> d.decided(Disposal.Status.APPROVED, e.actorUserId(), Instant.from(clock.now()), e.reason(), apply(d, e));
            case REJECTED -> {
                d.decided(Disposal.Status.REJECTED, e.actorUserId(), Instant.from(clock.now()), e.reason(), null);
                numbering.voidNumber(d.getNumberAllocationId(), "Disposal rejected: " + e.reason());
            }
            case RETURNED, CANCELLED -> d.returned(e.reason());
        }
        audit.record(AuditEntry.of(Fa.MODULE, "disposals", "DISPOSAL_" + e.outcome().name()).object("Disposal", d.getDocNo())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).build());
    }

    private UUID apply(Disposal d, WorkflowEvents.InstanceCompleted e) {
        var date = d.getDisposalDate();
        var fund = d.getFundCode();
        var text = "Disposal " + d.getDocNo() + " · " + d.getMode();
        var lines = new ArrayList<PostingApi.Line>();
        var list = assets.lockByIds(d.getLines().stream().map(DisposalLine::getAssetId).toList());
        for (var l : d.getLines()) {
            var a = list.stream().filter(x -> x.getId() == l.getAssetId()).findFirst().orElseThrow();
            if (!DISPOSABLE.contains(a.getStatus())) {
                throw new Errors.Conflict("NOT_DISPOSABLE", a.getPropertyNo() + " is now " + a.getStatus());
            }
            var cls = classes.findById(a.getClassId()).orElseThrow().getCode();
            var unit = org.unit(a.getOrgUnitId()).orElseThrow().publicId();
            var cost = a.isExpensed() ? BigDecimal.ZERO : a.getAcquisitionCost();
            var depreciation = a.isExpensed() ? BigDecimal.ZERO : a.getAccumulatedDepreciation();
            var impairment = a.isExpensed() ? BigDecimal.ZERO : a.getAccumulatedImpairment();
            var accumulated = depreciation.add(impairment);
            var gain = l.getProceeds().subtract(cost.subtract(accumulated));
            l.valued(cost, accumulated, gain);
            var item = text + " · " + a.getPropertyNo();
            if (depreciation.signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", fund, cls, date), fund, unit, depreciation, null, item, null, null));
            }
            if (impairment.signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ACCUMULATED_IMPAIRMENT", fund, cls, date), fund, unit, impairment, null, item, null, null));
            }
            if (l.getProceeds().signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "DISPOSAL_PROCEEDS", fund, cls, date), fund, unit, l.getProceeds(), null, item, null, null));
            }
            if (cost.signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ASSET", fund, cls, date), fund, unit, null, cost, item, null, null));
            }
            if (gain.signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "DISPOSAL_GAIN", fund, cls, date), fund, unit, null, gain, item, null, null));
            } else if (gain.signum() < 0) {
                lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "DISPOSAL_LOSS", fund, cls, date), fund, unit, gain.negate(), null, item, null, null));
            }
            if (a.getAccountabilityId() != null) {
                accountabilities.lockById(a.getAccountabilityId()).orElseThrow().release(a.getId(), date, d.getDocNo());
            }
            a.disposed();
            history.record(a, date, "DISPOSED", "DISPOSAL", d.getDocNo(), l.getProceeds(), d.getMode() + ": " + d.getReason(), currentUser.requireId());
        }
        if (lines.isEmpty()) {
            return null; // expensed semi-expendables disposed without proceeds: nothing to post
        }
        return posting.post(new PostingApi.PostingRequest(Fa.MODULE, "DISPOSAL", d.getDocNo(), "DISPOSED", "disp:" + d.getPublicId(), date, clock.today(), false,
                text, lines)
                .approvedBy(d.getPreparedBy(), null, e.actorUserId(), clock.now())).journalId();
    }

    @Transactional(readOnly = true)
    public List<DisposalView> list(String status) {
        var scope = access.requireAny(Fa.READ);
        var s = status == null || status.isBlank() ? null : Disposal.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return disposals.search(s).stream().filter(d -> visible(scope, d)).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<FaSettings.Mode> modes() {
        access.requireAny(Fa.READ); // approved setting: shared (Inc 166)
        return settings.modes(clock.today()).modes();
    }

    DisposalView view(Disposal d) {
        var lines = d.getLines().stream().map(l -> {
            var a = assets.findById(l.getAssetId()).orElseThrow();
            return new LineView(a.getPropertyNo(), a.getDescription(), a.getStatus().name(), l.getProceeds(), l.getCost(), l.getAccumulated(),
                    l.getCost() == null ? a.bookValue() : l.getCost().subtract(l.getAccumulated()), l.getGainLoss());
        }).toList();
        String modeName;
        try {
            modeName = settings.modes(d.getDisposalDate()).modes().stream().filter(m -> m.code().equals(d.getMode())).map(FaSettings.Mode::name).findFirst()
                    .orElse(d.getMode());
        } catch (Errors.RuleViolation e) {
            modeName = d.getMode();
        }
        return new DisposalView(d.getPublicId(), d.getDocNo(), d.getMode(), modeName, d.getFundCode(), d.getDisposalDate(), d.getReason(), d.getStatus().name(),
                d.getPreparedBy() == currentUser.requireId(), d.getDecisionReason(), d.getJournalId(),
                lines.stream().map(LineView::proceeds).reduce(BigDecimal.ZERO, BigDecimal::add), lines);
    }

    /** A disposal has a fund but no office: it is within the scope when all its items are (Inc 166). */
    private boolean visible(DataScope scope, Disposal d) {
        return scope.everything() || d.getLines().stream().allMatch(l -> {
            var a = assets.findById(l.getAssetId()).orElseThrow();
            return scope.allows(a.getOrgUnitId(), a.getFundCode());
        });
    }

    private Disposal own(UUID id) {
        var scope = access.requireAny(Fa.DISPOSE_CREATE);
        var d = disposals.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Disposal"));
        if (!visible(scope, d)) {
            throw access.outOfScope(Fa.DISPOSE_CREATE, "Disposal");
        }
        if (d.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this disposal");
        }
        return d;
    }
}
