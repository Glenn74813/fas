package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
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
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;

/**
 * Accountability for property (TOR 22.5): a Property Acknowledgement Receipt for PPE, an Inventory Custodian Slip for
 * semi-expendables, naming the employee who holds them (per item or a group of items). Issuing numbers it
 * ({@value Fa#PAR_SERIES} / {@value Fa#ICS_SERIES}) and puts the items in the employee's custody; the end-user's
 * acceptance is then recorded. Semi-expendables are charged to expense on their first ICS (Dr {@code FA/SEMI_EXPENSE}
 * / Cr {@code FA/ASSET}, per class). A PAR/ICS can be voided, with a reason, while none of its items has moved on; a
 * voided one stays on record (TOR 22.5.3–22.5.4) and the expense is reversed.
 */
@Service
class AccountabilityService {

    private final AccountabilityRepository docs;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final AssetHistory history;
    private final EmployeeDirectory employees;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final FaSettings settings;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    AccountabilityService(AccountabilityRepository docs, AssetRepository assets, AssetClassRepository classes, AssetHistory history, EmployeeDirectory employees,
            OrgDirectory org, PostingApi posting, AccountDetermination rules, NumberingApi numbering, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, FaSettings settings, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.settings = settings;
        this.jdbc = jdbc;
        this.docs = docs;
        this.assets = assets;
        this.classes = classes;
        this.history = history;
        this.employees = employees;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** {@code reissueJustification}: why a low-valued item of the same nature is issued before the earlier one's life ends (C2022-004 §4.10). */
    record AccInput(UUID employeeId, LocalDate issueDate, String remarks, List<UUID> assetIds, String reissueJustification) {
        AccInput(UUID employeeId, LocalDate issueDate, String remarks, List<UUID> assetIds) {
            this(employeeId, issueDate, remarks, assetIds, null);
        }
    }

    record LineView(UUID assetId, String propertyNo, String description, String serialNo, String unit, BigDecimal cost, LocalDate releasedOn,
            String releasedByDoc) {
    }

    record AccView(UUID id, String type, String docNo, String employeeNo, String employeeName, String position, String orgUnitCode, String fundCode,
            LocalDate issueDate, String status, String remarks, String receivedByName, LocalDate receivedAt, String voidReason, UUID journalId,
            BigDecimal totalCost, List<LineView> lines, String valueClass, String reissueJustification) {
    }

    @Transactional
    public AccView create(AccInput in) {
        access.requireAny(Fa.MANAGE);
        var emp = in.employeeId() == null ? null : employees.find(in.employeeId()).orElse(null);
        if (emp == null || !emp.active()) {
            throw new Errors.RuleViolation("UNKNOWN_EMPLOYEE", "Choose an active employee from the employee master");
        }
        var ids = in.assetIds() == null ? List.<UUID>of() : in.assetIds();
        if (ids.isEmpty() || new HashSet<>(ids).size() != ids.size()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the item(s) to assign, each once");
        }
        var list = assets.lockByPublicIds(ids);
        if (list.size() != ids.size()) {
            throw new Errors.NotFound("Asset");
        }
        var kinds = new HashSet<AssetClass.Kind>();
        var funds = new HashSet<String>();
        for (var a : list) {
            access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
            if (a.getStatus() != Asset.Status.IN_STORAGE) {
                throw new Errors.Conflict("ASSET_NOT_IN_STORAGE", a.getPropertyNo() + " is " + a.getStatus() + "; only property in storage can be assigned");
            }
            if (docs.inDraft(a.getId(), -1)) {
                throw new Errors.Conflict("ASSET_IN_DRAFT", a.getPropertyNo() + " is already on a draft PAR/ICS");
            }
            kinds.add(classes.findById(a.getClassId()).orElseThrow().getKind());
            funds.add(a.getFundCode());
        }
        if (kinds.size() > 1 || funds.size() > 1) {
            throw new Errors.RuleViolation("MIXED_ITEMS", "PPE (PAR) and semi-expendables (ICS), and different funds, go on separate documents");
        }
        // the document belongs to the employee's office (Inc 166)
        access.require(Fa.MANAGE, AccessGuard.Scope.of(emp.orgUnitId(), funds.iterator().next()));
        var type = kinds.iterator().next() != AssetClass.Kind.SEMI_EXPENDABLE ? Accountability.Type.PAR : Accountability.Type.ICS;
        var date = in.issueDate() == null ? clock.today() : in.issueDate();
        var valueClass = type == Accountability.Type.ICS ? valueClass(list, date) : null;
        var justification = blank(in.reissueJustification());
        if ("LOW".equals(valueClass) && justification == null) {
            var held = stillHeld(emp.id(), list, date);
            if (!held.isEmpty()) {
                throw new Errors.RuleViolation("SAME_NATURE_HELD", "The employee still holds low-valued " + String.join(", ", held)
                        + " of the same class within its useful life; state why another is issued (COA Circular 2022-004 §4.10)");
            }
        }
        var acc = new Accountability(type, emp.id(), emp.orgUnitId(), funds.iterator().next(), date, blank(in.remarks()),
                list.stream().map(Asset::getId).toList(), null, currentUser.requireId(), clock.now());
        acc.classified(valueClass, "LOW".equals(valueClass) ? justification : null);
        return view(docs.save(acc));
    }

    @Transactional
    public AccView issue(UUID id) {
        access.requireAny(Fa.MANAGE);
        var acc = docs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("PAR/ICS"));
        access.requireRecord(Fa.MANAGE, acc.getOrgUnitId(), acc.getFundCode(), "PAR/ICS");
        issueInternal(acc);
        return view(acc);
    }

    /** Numbers the document, puts its items in the employee's custody and, for an ICS, charges new items to expense. */
    void issueInternal(Accountability acc) {
        var list = assets.lockByIds(acc.getLines().stream().map(AccountabilityLine::getAssetId).toList());
        var office = org.unit(acc.getOrgUnitId()).orElseThrow();
        var ics = acc.getType() == Accountability.Type.ICS;
        var scope = new java.util.HashMap<>(Map.of("FUND", acc.getFundCode(), "ORG_UNIT", office.code()));
        if (acc.getValueClass() != null) { // separate ICS control numbers for low- and high-valued items (C2022-004 §4.14)
            scope.put("VALUE_CLASS", "LOW".equals(acc.getValueClass()) ? "SPLV" : "SPHV");
        }
        var no = numbering.allocate(ics ? Fa.ICS_SERIES : Fa.PAR_SERIES, scope, acc.getIssueDate(), acc.getType().name(), acc.getPublicId().toString());
        var debits = new TreeMap<String, BigDecimal>();
        var credits = new TreeMap<String, BigDecimal>();
        for (var a : list) {
            a.issued(acc.getEmployeeId(), acc.getId(), a.getOrgUnitId());
            if (ics && !a.isExpensed()) {
                var cls = classes.findById(a.getClassId()).orElseThrow().getCode();
                var from = org.unit(a.getOrgUnitId()).orElseThrow().publicId();
                debits.merge(cls, a.getAcquisitionCost(), BigDecimal::add);
                credits.merge(cls + "|" + from, a.getAcquisitionCost(), BigDecimal::add);
                a.expensed(true);
                acc.getLines().stream().filter(l -> l.getAssetId() == a.getId()).forEach(AccountabilityLine::expensedHere);
            }
            history.record(a, acc.getIssueDate(), "ISSUED", acc.getType().name(), no.number(), a.getAcquisitionCost(), null, currentUser.requireId());
        }
        java.util.UUID journal = null;
        if (!debits.isEmpty()) {
            var text = "ICS " + no.number() + " · semi-expendable property issued";
            var lines = new ArrayList<PostingApi.Line>();
            debits.forEach((cls, amount) -> lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "SEMI_EXPENSE", acc.getFundCode(), cls, acc.getIssueDate()),
                    acc.getFundCode(), office.publicId(), amount, null, text, null, null)));
            credits.forEach((key, amount) -> {
                var k = key.split("\\|");
                lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ASSET", acc.getFundCode(), k[0], acc.getIssueDate()), acc.getFundCode(),
                        UUID.fromString(k[1]), null, amount, text, null, null));
            });
            journal = posting.post(new PostingApi.PostingRequest(Fa.MODULE, "ICS", no.number(), "ISSUED", "ics:" + acc.getPublicId(), acc.getIssueDate(),
                    clock.today(), false, text, lines)).journalId();
        }
        acc.issued(no.number(), no.id(), journal, Instant.from(clock.now()));
        audit.record(AuditEntry.of(Fa.MODULE, "accountability", acc.getType().name() + "_ISSUED").object("Accountability", no.number())
                .after(Map.of("items", list.size())).build());
    }

    /** The end-user's acceptance of the items (TOR 22.5.1). */
    @Transactional
    public AccView acknowledge(UUID id, String receivedBy, LocalDate on) {
        access.requireAny(Fa.MANAGE);
        var acc = docs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("PAR/ICS"));
        access.requireRecord(Fa.MANAGE, acc.getOrgUnitId(), acc.getFundCode(), "PAR/ICS");
        if (receivedBy == null || receivedBy.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Who received the items");
        }
        acc.acknowledged(receivedBy.trim(), on == null ? clock.today() : on);
        return view(acc);
    }

    @Transactional
    public AccView voidIssued(UUID id, String reason) {
        access.requireAny(Fa.MANAGE);
        var acc = docs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("PAR/ICS"));
        access.requireRecord(Fa.MANAGE, acc.getOrgUnitId(), acc.getFundCode(), "PAR/ICS");
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the PAR/ICS is voided");
        }
        if (acc.getStatus() == Accountability.Status.DRAFT) {
            acc.cancelDraft(reason.trim());
            return view(acc);
        }
        var reversal = acc.getJournalId() == null ? null : posting.reverse(acc.getJournalId(), clock.today(), acc.getDocNo() + " voided: " + reason.trim(),
                Fa.MODULE).journalId();
        acc.voided(reason.trim(), reversal);
        var list = assets.lockByIds(acc.getLines().stream().map(AccountabilityLine::getAssetId).toList());
        for (var a : list) {
            if (a.getStatus() != Asset.Status.ISSUED) {
                throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus() + "; put it back in service first");
            }
            a.released();
            if (acc.getLines().stream().anyMatch(l -> l.getAssetId() == a.getId() && l.isExpensedHere())) {
                a.expensed(false);
            }
            history.record(a, clock.today(), "VOIDED", acc.getType().name(), acc.getDocNo(), null, reason.trim(), currentUser.requireId());
        }
        audit.record(AuditEntry.of(Fa.MODULE, "accountability", acc.getType().name() + "_VOIDED").object("Accountability", acc.getDocNo())
                .severity(AuditEntry.Severity.HIGH).reason(reason).build());
        return view(acc);
    }

    @Transactional(readOnly = true)
    public List<AccView> list(String type, String status) {
        var visible = access.requireAny(Fa.READ);
        var t = blank(type) == null ? null : Accountability.Type.valueOf(type.trim().toUpperCase(Locale.ROOT));
        var s = blank(status) == null ? null : Accountability.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return docs.search(t, s).stream().filter(d -> visible.allows(d.getOrgUnitId(), d.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public AccView get(UUID id) {
        access.requireAny(Fa.READ);
        var acc = docs.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("PAR/ICS"));
        access.requireRecord(Fa.READ, acc.getOrgUnitId(), acc.getFundCode(), "PAR/ICS");
        return view(acc);
    }

    AccView view(Accountability acc) {
        var emp = employees.findById(acc.getEmployeeId()).orElseThrow();
        var lines = acc.getLines().stream().map(l -> {
            var a = assets.findById(l.getAssetId()).orElseThrow();
            return new LineView(a.getPublicId(), a.getPropertyNo(), a.getDescription(), a.getSerialNo(), a.getUnit(), a.getAcquisitionCost(), l.getReleasedOn(),
                    l.getReleasedByDoc());
        }).toList();
        return new AccView(acc.getPublicId(), acc.getType().name(), acc.getDocNo(), emp.employeeNo(), emp.name(), emp.position(),
                org.unit(acc.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), acc.getFundCode(), acc.getIssueDate(), acc.getStatus().name(),
                acc.getRemarks(), acc.getReceivedByName(), acc.getReceivedAt(), acc.getVoidReason(), acc.getJournalId(),
                lines.stream().map(LineView::cost).reduce(BigDecimal.ZERO, BigDecimal::add), lines, acc.getValueClass(), acc.getReissueJustification());
    }

    /**
     * LOW or HIGH when PCSO has set the low-valued limit (C2022-004 §4.8): each item's cost against it. Low- and
     * high-valued items go on separate ICSs, which carry separate control numbers (§4.14).
     */
    private String valueClass(List<Asset> items, LocalDate date) {
        var limit = settings.lowValueLimit(date).orElse(null);
        if (limit == null) {
            return null;
        }
        var classesFound = new HashSet<String>();
        items.forEach(a -> classesFound.add(a.getAcquisitionCost().compareTo(limit) <= 0 ? "LOW" : "HIGH"));
        if (classesFound.size() > 1) {
            throw new Errors.RuleViolation("MIXED_VALUE_CLASSES", "Low-valued items (up to " + limit.toPlainString()
                    + ") and high-valued items go on separate ICSs (COA Circular 2022-004 §4.14)");
        }
        return classesFound.iterator().next();
    }

    /** Low-valued items of the same classes the employee still holds within their useful life (C2022-004 §4.10). */
    private List<String> stillHeld(long employeeId, List<Asset> items, LocalDate date) {
        var classIds = items.stream().map(Asset::getClassId).distinct().toList();
        return jdbc.sql("""
                SELECT a.property_no FROM fa.asset a
                JOIN fa.accountability_line l ON l.asset_id = a.id AND l.released_on IS NULL
                JOIN fa.accountability d ON d.id = l.accountability_id AND d.status IN ('ISSUED', 'ACKNOWLEDGED') AND d.value_class = 'LOW'
                WHERE d.employee_id = :emp AND a.class_id IN (:classes) AND a.useful_life_months IS NOT NULL
                  AND DATEADD(MONTH, a.useful_life_months, d.issue_date) > :date
                ORDER BY a.property_no""").param("emp", employeeId).param("classes", classIds).param("date", date).query(String.class).list();
    }

    /**
     * Ends the accountability for low-valued items whose estimated useful life has run out in use: the ICS line is
     * cancelled and the item leaves the register of items held (C2022-004 §4.9a, 4.10). Its cost was expensed on issue,
     * so nothing is posted. The life runs from the item's first issue.
     */
    @Transactional
    public int endLowValuedLives(LocalDate today) {
        var due = jdbc.sql("""
                SELECT d.id, a.id FROM fa.accountability d
                JOIN fa.accountability_line l ON l.accountability_id = d.id AND l.released_on IS NULL
                JOIN fa.asset a ON a.id = l.asset_id
                CROSS APPLY (SELECT MIN(d2.issue_date) AS first_issue FROM fa.accountability d2 JOIN fa.accountability_line l2 ON l2.accountability_id = d2.id
                             WHERE l2.asset_id = a.id AND d2.doc_type = 'ICS' AND d2.status IN ('ISSUED', 'ACKNOWLEDGED', 'CLOSED')) f
                WHERE d.doc_type = 'ICS' AND d.value_class = 'LOW' AND d.status IN ('ISSUED', 'ACKNOWLEDGED') AND a.status = 'ISSUED'
                  AND a.useful_life_months IS NOT NULL AND DATEADD(MONTH, a.useful_life_months, f.first_issue) <= :today
                ORDER BY d.id, a.id""").param("today", today).query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).list();
        for (var row : due) {
            var acc = docs.lockById(row[0]).orElseThrow();
            var a = assets.lockByIds(List.of(row[1])).get(0);
            acc.lifeEnded(a.getId(), today);
            a.lifeEnded();
            history.record(a, today, "LIFE_ENDED", "ICS", acc.getDocNo(), null, "Estimated useful life ended; accountability extinguished (COA Circular 2022-004 §4.10)",
                    null);
            audit.record(AuditEntry.of(Fa.MODULE, "accountability", "ICS_LIFE_ENDED").object("Asset", a.getPropertyNo()).transactionRef(acc.getDocNo()).build());
        }
        return due.size();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
