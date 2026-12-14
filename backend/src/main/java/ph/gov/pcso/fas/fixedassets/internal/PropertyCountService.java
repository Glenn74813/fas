package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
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
 * Physical count of an office's PPE or semi-expendables of one fund (TOR 22.9.1(9), (17), (24): RPCPPE / RPCSP). Opening
 * a count takes the items on the office's records; the committee scans each tag (or types the property number), which
 * also finds items recorded elsewhere (List of PPE Found at Station, TOR 22.9.1(10)) and tags the register does not
 * know. On submission what was not found is missing (TOR 22.9.1(11)); the property approver approves the result
 * (FA_COUNT). The count changes no balance: missing or found items are then reported, transferred or registered through
 * the usual documents, and the count is the evidence.
 */
@Service
class PropertyCountService {

    /** On the books and expected on hand. Lost, stolen and destroyed items were already reported. */
    static final Set<Asset.Status> ON_HAND = EnumSet.of(Asset.Status.IN_STORAGE, Asset.Status.ISSUED, Asset.Status.FOR_REPAIR, Asset.Status.UNSERVICEABLE,
            Asset.Status.DAMAGED);

    private final PropertyCountRepository counts;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final TagService tags;
    private final AssetHistory history;
    private final EmployeeDirectory employees;
    private final OrgDirectory org;
    private final NumberingApi numbering;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    PropertyCountService(PropertyCountRepository counts, AssetRepository assets, AssetClassRepository classes, TagService tags, AssetHistory history,
            EmployeeDirectory employees, OrgDirectory org, NumberingApi numbering, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.counts = counts;
        this.assets = assets;
        this.classes = classes;
        this.tags = tags;
        this.history = history;
        this.employees = employees;
        this.org = org;
        this.numbering = numbering;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record OpenInput(String kind, String fundCode, UUID orgUnitId, LocalDate countDate, String committee) {
    }

    record ScanInput(String code, String condition, String location, String remarks) {
    }

    record CountRow(UUID assetId, String propertyNo, String description, String unit, BigDecimal unitValue, int perCard, int perCount, int shortage,
            BigDecimal shortageValue, String result, String custodian, String scannedCode, String condition, String location, String remarks) {
    }

    record CountView(UUID id, String docNo, String kind, String report, String fundCode, String orgUnitCode, LocalDate countDate, String committee,
            String status, boolean mine, String decisionReason, int expected, int found, int missing, BigDecimal missingValue, int foundElsewhere,
            int unknownTags, List<CountRow> rows) {
    }

    @Transactional
    public CountView open(OpenInput in) {
        access.requireAny(Fa.MANAGE);
        AssetClass.Kind kind;
        try {
            kind = AssetClass.Kind.valueOf(in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_KIND", "Count PPE or SEMI_EXPENDABLE property");
        }
        var date = in.countDate() == null ? clock.today() : in.countDate();
        var office = in.orgUnitId() == null ? null : org.unitOn(in.orgUnitId(), date).orElse(null);
        if (office == null || in.fundCode() == null || in.fundCode().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the office and the fund counted");
        }
        var fund = in.fundCode().trim().toUpperCase(Locale.ROOT);
        access.require(Fa.MANAGE, AccessGuard.Scope.of(office.id(), fund));
        if (counts.anyOpen(office.id(), fund, kind)) {
            throw new Errors.Conflict("COUNT_OPEN", "A count of this office's " + kind + " (" + fund + ") is already in progress");
        }
        var id = UUID.randomUUID();
        var no = numbering.allocate(Fa.COUNT_SERIES, Map.of("FUND", fund, "ORG_UNIT", office.code()), date, Fa.COUNT_SERIES, id.toString());
        var count = new PropertyCount(no.number(), no.id(), kind, fund, office.id(), date, blank(in.committee()), currentUser.requireId(), clock.now());
        for (var a : assets.register()) {
            if (a.getOrgUnitId() == office.id() && fund.equals(a.getFundCode()) && ON_HAND.contains(a.getStatus())
                    && classes.findById(a.getClassId()).orElseThrow().getKind() == kind) {
                count.getLines().add(PropertyCountLine.expected(a));
            }
        }
        count = counts.save(count);
        audit.record(AuditEntry.of(Fa.MODULE, "counts", "COUNT_OPENED").object("PropertyCount", count.getDocNo())
                .after(Map.of("items", count.getLines().size(), "office", office.code(), "fund", fund)).build());
        return view(count);
    }

    /** Records one item seen: by its tag (current or superseded) or its property number. */
    @Transactional
    public CountView scan(UUID countId, ScanInput in) {
        access.requireAny(Fa.MANAGE);
        var count = counts.findByPublicId(countId).orElseThrow(() -> new Errors.NotFound("Physical count"));
        access.requireRecord(Fa.MANAGE, count.getOrgUnitId(), count.getFundCode(), "Physical count");
        count.requireOpen();
        var code = TagService.clean(in.code());
        if (code.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Scan the tag or type the property number");
        }
        var found = tags.resolve(code);
        var remarks = blank(in.remarks());
        if (found != null && !found.current()) {
            remarks = join("Superseded tag scanned" + (found.currentTag() == null ? "" : "; current tag " + found.currentTag()), remarks);
        }
        var by = currentUser.requireId();
        var now = clock.now();
        if (found == null) {
            var known = count.getLines().stream().filter(l -> l.getResult() == PropertyCountLine.Result.UNKNOWN_TAG && code.equals(l.getScannedCode())).findFirst();
            var line = known.orElseGet(() -> {
                var l = PropertyCountLine.unexpected(null, code);
                count.getLines().add(l);
                return l;
            });
            line.counted(code, blank(in.condition()), blank(in.location()), remarks, by, now);
        } else {
            var asset = found.asset();
            var line = count.getLines().stream().filter(l -> asset.getId().equals(l.getAssetId())).findFirst().orElseGet(() -> {
                var l = PropertyCountLine.unexpected(asset, code);
                count.getLines().add(l);
                return l;
            });
            line.counted(code, blank(in.condition()), blank(in.location()), remarks, by, now);
        }
        return view(counts.save(count));
    }

    @Transactional
    public CountView submit(UUID countId) {
        access.requireAny(Fa.MANAGE);
        var count = counts.findByPublicId(countId).orElseThrow(() -> new Errors.NotFound("Physical count"));
        access.requireRecord(Fa.MANAGE, count.getOrgUnitId(), count.getFundCode(), "Physical count");
        if (count.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("Only the property officer who opened the count submits it");
        }
        count.submitted();
        var v = view(count);
        workflow.start(new WorkflowApi.StartRequest(Fa.COUNT_WORKFLOW, count.getPublicId().toString(), "Physical count " + count.getDocNo() + " · "
                + v.found() + " found, " + v.missing() + " missing", v.missingValue(), "PHP", count.getFundCode(), count.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "counts", "COUNT_SUBMITTED").object("PropertyCount", count.getDocNo())
                .after(Map.of("found", v.found(), "missing", v.missing(), "missingValue", v.missingValue().toPlainString())).build());
        return v;
    }

    @Transactional
    public CountView cancel(UUID countId, String reason) {
        access.requireAny(Fa.MANAGE);
        var count = counts.findByPublicId(countId).orElseThrow(() -> new Errors.NotFound("Physical count"));
        access.requireRecord(Fa.MANAGE, count.getOrgUnitId(), count.getFundCode(), "Physical count");
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the count is cancelled");
        }
        count.requireOpen();
        count.decided(PropertyCount.Status.CANCELLED, currentUser.requireId(), reason.trim(), Instant.from(clock.now()));
        numbering.voidNumber(count.getNumberAllocationId(), "Count cancelled: " + reason.trim());
        audit.record(AuditEntry.of(Fa.MODULE, "counts", "COUNT_CANCELLED").object("PropertyCount", count.getDocNo()).reason(reason).build());
        return view(count);
    }

    void complete(WorkflowEvents.InstanceCompleted e) {
        var count = counts.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                count.decided(PropertyCount.Status.APPROVED, e.actorUserId(), e.reason(), Instant.from(clock.now()));
                for (var l : count.getLines()) {
                    if (l.getAssetId() != null && (l.getResult() == PropertyCountLine.Result.FOUND || l.getResult() == PropertyCountLine.Result.FOUND_ELSEWHERE)) {
                        var a = assets.findById(l.getAssetId()).orElseThrow();
                        history.record(a, count.getCountDate(), "COUNTED", "COUNT", count.getDocNo(), null, l.getResult() == PropertyCountLine.Result.FOUND
                                ? "Found" : "Found at another office's station", e.actorUserId());
                    }
                }
            }
            case REJECTED -> count.decided(PropertyCount.Status.REJECTED, e.actorUserId(), e.reason(), Instant.from(clock.now()));
            case RETURNED, CANCELLED -> count.reopened(e.reason());
        }
        audit.record(AuditEntry.of(Fa.MODULE, "counts", "COUNT_" + e.outcome().name()).object("PropertyCount", count.getDocNo()).reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<CountView> list(String status) {
        var visible = access.requireAny(Fa.READ);
        var s = status == null || status.isBlank() ? null : PropertyCount.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return counts.search(s).stream().filter(c -> visible.allows(c.getOrgUnitId(), c.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public CountView get(UUID id) {
        access.requireAny(Fa.READ);
        var count = counts.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Physical count"));
        access.requireRecord(Fa.READ, count.getOrgUnitId(), count.getFundCode(), "Physical count");
        return view(count);
    }

    CountView view(PropertyCount c) {
        var rows = new ArrayList<CountRow>();
        int found = 0, missing = 0, elsewhere = 0, unknown = 0;
        var missingValue = BigDecimal.ZERO;
        for (var l : c.getLines()) {
            var a = l.getAssetId() == null ? null : assets.findById(l.getAssetId()).orElseThrow();
            var perCard = l.isExpected() ? 1 : 0;
            var perCount = l.getResult() == PropertyCountLine.Result.FOUND || l.getResult() == PropertyCountLine.Result.FOUND_ELSEWHERE
                    || l.getResult() == PropertyCountLine.Result.UNKNOWN_TAG ? 1 : 0;
            var shortage = Math.max(0, perCard - perCount);
            var value = l.getCost() == null ? BigDecimal.ZERO : l.getCost().multiply(BigDecimal.valueOf(shortage));
            switch (l.getResult()) {
                case FOUND -> found++;
                case MISSING -> {
                    missing++;
                    missingValue = missingValue.add(value);
                }
                case FOUND_ELSEWHERE -> elsewhere++;
                case UNKNOWN_TAG -> unknown++;
                default -> {
                }
            }
            rows.add(new CountRow(a == null ? null : a.getPublicId(), a == null ? null : a.getPropertyNo(), a == null ? "Not in the register" : a.getDescription(),
                    a == null ? null : a.getUnit(), l.getCost(), perCard, perCount, shortage, value, l.getResult().name(),
                    l.getCustodianId() == null ? null : employees.findById(l.getCustodianId()).map(EmployeeDirectory.EmployeeRef::name).orElse(null),
                    l.getScannedCode(), l.getConditionFound(), l.getLocationFound(), l.getRemarks()));
        }
        rows.sort(java.util.Comparator.comparing((CountRow r) -> r.propertyNo() == null ? "~" + r.scannedCode() : r.propertyNo()));
        return new CountView(c.getPublicId(), c.getDocNo(), c.getKind().name(), c.getKind() == AssetClass.Kind.PPE ? "RPCPPE" : "RPCSP", c.getFundCode(),
                org.unit(c.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), c.getCountDate(), c.getCommittee(), c.getStatus().name(),
                c.getPreparedBy() == currentUser.requireId(), c.getDecisionReason(), (int) c.getLines().stream().filter(PropertyCountLine::isExpected).count(), found,
                missing, missingValue, elsewhere, unknown, rows);
    }

    private static String join(String a, String b) {
        return b == null ? a : a + "; " + b;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
