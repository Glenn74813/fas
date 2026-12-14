package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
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
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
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
 * Property transfers (PTR for PPE, ITR for semi-expendables) to another employee, and returns to storage (RRP/RRSP),
 * numbered {@value Fa#TRANSFER_SERIES} and approved ({@value Fa#TRANSFER_WORKFLOW}). On approval the items leave the
 * holder's PAR/ICS; a transfer issues a new PAR/ICS to the receiving employee. When PPE moves to another office the GL
 * moves its cost, accumulated depreciation and impairment with it (Dr/Cr {@code FA/ASSET}, {@code FA/ACCUMULATED_DEPRECIATION},
 * {@code FA/ACCUMULATED_IMPAIRMENT}).
 */
@Service
class TransferService {

    private final PropertyTransferRepository transfers;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final AccountabilityRepository accountabilities;
    private final AccountabilityService accountability;
    private final AssetHistory history;
    private final EmployeeDirectory employees;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    TransferService(PropertyTransferRepository transfers, AssetRepository assets, AssetClassRepository classes, AccountabilityRepository accountabilities,
            AccountabilityService accountability, AssetHistory history, EmployeeDirectory employees, OrgDirectory org, PostingApi posting,
            AccountDetermination rules, NumberingApi numbering, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit) {
        this.transfers = transfers;
        this.assets = assets;
        this.classes = classes;
        this.accountabilities = accountabilities;
        this.accountability = accountability;
        this.history = history;
        this.employees = employees;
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

    record LineInput(UUID assetId, String condition) {
    }

    /** @param type TRANSFER or RETURN; @param toOrgUnitId the receiving office (default: the receiving employee's) */
    record TransferInput(String type, UUID fromEmployeeId, UUID toEmployeeId, UUID toOrgUnitId, LocalDate date, String reason, List<LineInput> lines) {
    }

    record LineView(UUID assetId, String propertyNo, String description, BigDecimal cost, String condition) {
    }

    record TransferView(UUID id, String type, String docNo, String fromEmployee, String toEmployee, String toOrgUnitCode, LocalDate date, String reason,
            String status, boolean mine, String decisionReason, String newAccountabilityNo, UUID journalId, List<LineView> lines) {
    }

    @Transactional
    public TransferView create(TransferInput in) {
        access.requireAny(Fa.TRANSFER_CREATE);
        PropertyTransfer.Type type;
        try {
            type = PropertyTransfer.Type.valueOf(in.type() == null ? "" : in.type().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_TYPE", "TRANSFER to another employee or RETURN to storage");
        }
        var from = in.fromEmployeeId() == null ? null : employees.find(in.fromEmployeeId()).orElse(null);
        if (from == null) {
            throw new Errors.RuleViolation("UNKNOWN_EMPLOYEE", "Choose the employee who holds the property");
        }
        Long toEmp = null;
        Long toOffice = null;
        if (type == PropertyTransfer.Type.TRANSFER) {
            var to = in.toEmployeeId() == null ? null : employees.find(in.toEmployeeId()).orElse(null);
            if (to == null || !to.active() || to.id() == from.id()) {
                throw new Errors.RuleViolation("UNKNOWN_EMPLOYEE", "Choose another, active employee to receive the property");
            }
            toEmp = to.id();
            toOffice = in.toOrgUnitId() == null ? to.orgUnitId() : org.unitOn(in.toOrgUnitId(), clock.today())
                    .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the receiving office")).id();
        }
        if (in.reason() == null || in.reason().isBlank() || in.reason().length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason (up to 1,000 characters)");
        }
        var lines = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (lines.isEmpty() || lines.stream().map(LineInput::assetId).distinct().count() != lines.size()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the item(s), each once");
        }
        var kinds = new HashSet<AssetClass.Kind>();
        var out = new ArrayList<TransferLine>();
        for (var l : lines) {
            var a = assets.findByPublicId(l.assetId()).orElseThrow(() -> new Errors.NotFound("Asset"));
            // started by the source office: every item must be in the user's offices; the receiving office may be any (Inc 166)
            access.requireRecord(Fa.TRANSFER_CREATE, a.getOrgUnitId(), a.getFundCode(), "Asset");
            if (a.getStatus() != Asset.Status.ISSUED || a.getCustodianId() == null || a.getCustodianId() != from.id()) {
                throw new Errors.Conflict("NOT_HELD", a.getPropertyNo() + " is not issued to " + from.name());
            }
            if (transfers.inProgress(a.getId(), -1)) {
                throw new Errors.Conflict("TRANSFER_IN_PROGRESS", a.getPropertyNo() + " is on another transfer in progress");
            }
            kinds.add(classes.findById(a.getClassId()).orElseThrow().getKind());
            out.add(new TransferLine(a.getId(), blank(l.condition())));
        }
        if (kinds.size() > 1) {
            throw new Errors.RuleViolation("MIXED_ITEMS", "PPE and semi-expendables are transferred on separate documents");
        }
        var t = transfers.save(new PropertyTransfer(type, from.id(), toEmp, toOffice, in.date() == null ? clock.today() : in.date(), in.reason().trim(), out,
                currentUser.requireId(), clock.now()));
        return view(t);
    }

    @Transactional
    public TransferView submit(UUID id) {
        var t = own(id);
        var first = assets.findById(t.getLines().get(0).getAssetId()).orElseThrow();
        var office = org.unit(first.getOrgUnitId()).orElseThrow();
        var no = t.getDocNo() != null ? null : numbering.allocate(Fa.TRANSFER_SERIES, Map.of("FUND", first.getFundCode(), "ORG_UNIT", office.code()),
                t.getTransferDate(), Fa.TRANSFER_SERIES, t.getPublicId().toString());
        var number = no == null ? t.getDocNo() : no.number();
        workflow.start(new WorkflowApi.StartRequest(Fa.TRANSFER_WORKFLOW, t.getPublicId().toString(), (t.getType() == PropertyTransfer.Type.TRANSFER ? "Transfer "
                : "Return ") + number + " · " + t.getLines().size() + " item(s) · " + employees.findById(t.getFromEmployeeId()).orElseThrow().name(), null, null,
                first.getFundCode(), office.id(), Set.of()));
        t.submitted(number, no == null ? null : no.id());
        return view(t);
    }

    @Transactional
    public TransferView cancel(UUID id, String reason) {
        var t = own(id);
        t.cancelled(blank(reason) == null ? "cancelled" : reason.trim());
        if (t.getNumberAllocationId() != null) {
            numbering.voidNumber(t.getNumberAllocationId(), "Transfer cancelled");
        }
        return view(t);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var t = transfers.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                apply(t, e);
                t.decided(PropertyTransfer.Status.APPROVED, e.actorUserId(), Instant.from(clock.now()), e.reason());
            }
            case REJECTED -> {
                t.decided(PropertyTransfer.Status.REJECTED, e.actorUserId(), Instant.from(clock.now()), e.reason());
                numbering.voidNumber(t.getNumberAllocationId(), "Transfer rejected: " + e.reason());
            }
            case RETURNED, CANCELLED -> t.returned(e.reason());
        }
        audit.record(AuditEntry.of(Fa.MODULE, "transfers", "TRANSFER_" + e.outcome().name()).object("PropertyTransfer", t.getDocNo()).reason(e.reason()).build());
    }

    private void apply(PropertyTransfer t, WorkflowEvents.InstanceCompleted e) {
        var list = assets.lockByIds(t.getLines().stream().map(TransferLine::getAssetId).toList());
        var date = t.getTransferDate();
        var transfer = t.getType() == PropertyTransfer.Type.TRANSFER;
        var lines = new ArrayList<PostingApi.Line>();
        var text = (transfer ? "Property transfer " : "Property returned ") + t.getDocNo();
        String fund = null;
        for (var a : list) {
            if (a.getStatus() != Asset.Status.ISSUED || a.getCustodianId() == null || a.getCustodianId() != t.getFromEmployeeId()) {
                throw new Errors.Conflict("NOT_HELD", a.getPropertyNo() + " is no longer issued to the transferring employee");
            }
            fund = a.getFundCode();
            accountabilities.lockById(a.getAccountabilityId()).orElseThrow().release(a.getId(), date, t.getDocNo());
            a.released();
            if (transfer && t.getToOrgUnitId() != a.getOrgUnitId()) {
                var cls = classes.findById(a.getClassId()).orElseThrow().getCode();
                var fromUnit = org.unit(a.getOrgUnitId()).orElseThrow().publicId();
                var toUnit = org.unit(t.getToOrgUnitId()).orElseThrow().publicId();
                if (!a.isExpensed()) {
                    var asset = rules.account(Fa.EVENT, "ASSET", a.getFundCode(), cls, date);
                    lines.add(new PostingApi.Line(asset, a.getFundCode(), toUnit, a.getAcquisitionCost(), null, text + " · " + a.getPropertyNo(), null, null));
                    lines.add(new PostingApi.Line(asset, a.getFundCode(), fromUnit, null, a.getAcquisitionCost(), text + " · " + a.getPropertyNo(), null, null));
                    if (a.getAccumulatedDepreciation().signum() > 0) {
                        var accum = rules.account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", a.getFundCode(), cls, date);
                        lines.add(new PostingApi.Line(accum, a.getFundCode(), fromUnit, a.getAccumulatedDepreciation(), null, text, null, null));
                        lines.add(new PostingApi.Line(accum, a.getFundCode(), toUnit, null, a.getAccumulatedDepreciation(), text, null, null));
                    }
                    if (a.getAccumulatedImpairment().signum() > 0) {
                        var imp = rules.account(Fa.EVENT, "ACCUMULATED_IMPAIRMENT", a.getFundCode(), cls, date);
                        lines.add(new PostingApi.Line(imp, a.getFundCode(), fromUnit, a.getAccumulatedImpairment(), null, text, null, null));
                        lines.add(new PostingApi.Line(imp, a.getFundCode(), toUnit, null, a.getAccumulatedImpairment(), text, null, null));
                    }
                }
                a.moved(t.getToOrgUnitId());
            }
            history.record(a, date, transfer ? "TRANSFERRED" : "RETURNED", "PTR", t.getDocNo(), null, t.getReason(), currentUser.requireId());
        }
        Long newAcc = null;
        if (transfer) {
            var kind = classes.findById(list.get(0).getClassId()).orElseThrow().getKind();
            var acc = accountabilities.save(new Accountability(kind != AssetClass.Kind.SEMI_EXPENDABLE ? Accountability.Type.PAR : Accountability.Type.ICS,
                    t.getToEmployeeId(), t.getToOrgUnitId(), fund, date, "Transferred by " + t.getDocNo(), list.stream().map(Asset::getId).toList(), t.getId(),
                    t.getPreparedBy(), clock.now()));
            accountabilities.flush();
            accountability.issueInternal(acc);
            newAcc = acc.getId();
        }
        UUID journal = null;
        if (!lines.isEmpty()) {
            journal = posting.post(new PostingApi.PostingRequest(Fa.MODULE, "PROPERTY_TRANSFER", t.getDocNo(), "TRANSFERRED", "ptr:" + t.getPublicId(), date,
                    clock.today(), false, text, lines)
                .approvedBy(t.getPreparedBy(), t.getCreatedAt(), e.actorUserId(), clock.now())).journalId();
        }
        t.applied(newAcc, journal);
    }

    @Transactional(readOnly = true)
    public List<TransferView> list(String status) {
        var scope = access.requireAny(Fa.READ);
        var s = blank(status) == null ? null : PropertyTransfer.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return transfers.search(s).stream().filter(t -> visible(scope, t)).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public TransferView get(UUID id) {
        var scope = access.requireAny(Fa.READ);
        var t = transfers.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Transfer"));
        if (!visible(scope, t)) {
            throw access.outOfScope(Fa.READ, "Transfer");
        }
        return view(t);
    }

    TransferView view(PropertyTransfer t) {
        var lines = t.getLines().stream().map(l -> {
            var a = assets.findById(l.getAssetId()).orElseThrow();
            return new LineView(a.getPublicId(), a.getPropertyNo(), a.getDescription(), a.getAcquisitionCost(), l.getCondition());
        }).toList();
        var acc = t.getNewAccountabilityId() == null ? null : accountabilities.findById(t.getNewAccountabilityId()).orElse(null);
        return new TransferView(t.getPublicId(), t.getType().name(), t.getDocNo(), employees.findById(t.getFromEmployeeId()).map(EmployeeDirectory.EmployeeRef::name)
                .orElse(null), t.getToEmployeeId() == null ? null : employees.findById(t.getToEmployeeId()).map(EmployeeDirectory.EmployeeRef::name).orElse(null),
                t.getToOrgUnitId() == null ? null : org.unit(t.getToOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), t.getTransferDate(), t.getReason(),
                t.getStatus().name(), t.getPreparedBy() == currentUser.requireId(), t.getDecisionReason(), acc == null ? null : acc.getDocNo(), t.getJournalId(),
                lines);
    }

    /**
     * A transfer has no office of its own (Inc 166): it is seen by the source office (its items' offices, or the
     * transferring employee's) and by the receiving office.
     */
    private boolean visible(DataScope scope, PropertyTransfer t) {
        if (scope.everything()) {
            return true;
        }
        var items = assets.findAllById(t.getLines().stream().map(TransferLine::getAssetId).toList());
        if (!items.isEmpty() && items.stream().allMatch(a -> scope.allows(a.getOrgUnitId(), a.getFundCode()))) {
            return true;
        }
        var fund = items.isEmpty() ? null : items.get(0).getFundCode();
        var fromUnit = employees.findById(t.getFromEmployeeId()).map(EmployeeDirectory.EmployeeRef::orgUnitId).orElse(null);
        return (fromUnit != null && scope.allows(fromUnit, fund)) || (t.getToOrgUnitId() != null && scope.allows(t.getToOrgUnitId(), fund));
    }

    private PropertyTransfer own(UUID id) {
        var scope = access.requireAny(Fa.TRANSFER_CREATE);
        var t = transfers.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Property transfer"));
        // the preparer acts for the source office: every item must still be in the user's offices (Inc 166)
        if (!scope.everything() && !assets.findAllById(t.getLines().stream().map(TransferLine::getAssetId).toList()).stream()
                .allMatch(a -> scope.allows(a.getOrgUnitId(), a.getFundCode()))) {
            throw access.outOfScope(Fa.TRANSFER_CREATE, "Property transfer");
        }
        if (t.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this transfer");
        }
        return t;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
