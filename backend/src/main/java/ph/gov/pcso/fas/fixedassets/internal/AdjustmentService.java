package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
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
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Capitalized improvements and reclassification of PPE (MP 10.3-04), prepared by the property officer and approved by
 * the chief accountant ({@value #WORKFLOW}).
 * <ul>
 * <li><b>Improvement</b>: a betterment that adds to the asset's capacity or life (routine repair stays an expense,
 * {@link RepairService}). On approval it posts Dr {@code FA/ASSET} / Cr {@code FA/IMPROVEMENT_SOURCE} (the account it was
 * first charged to, e.g. construction in progress), adds the amount to the cost and any added months to the life, and
 * later depreciation spreads the carrying amount over the remaining life.</li>
 * <li><b>Reclassification</b> to another PPE class: on approval it moves the cost, the accumulated depreciation and any
 * accumulated impairment from the old class's accounts to the new class's.</li>
 * </ul>
 * Depreciation must be up to date first, and no depreciation run may be open when either is approved.
 */
@Service
class AdjustmentService {

    static final String WORKFLOW = "FA_ADJUSTMENT";

    private final JdbcClient jdbc;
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

    AdjustmentService(JdbcClient jdbc, AssetRepository assets, AssetClassRepository classes, DepreciationRunRepository runs, AssetHistory history,
            OrgDirectory org, PostingApi posting, AccountDetermination rules, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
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

    record ImprovementInput(UUID assetId, LocalDate date, BigDecimal amount, Integer addedLifeMonths, String description, String reference) {
    }

    record ReclassificationInput(UUID assetId, LocalDate date, String toClassCode, String reason) {
    }

    /** A change in estimate: the new total useful life in months (from the start of depreciation) and residual value. */
    record EstimateInput(UUID assetId, LocalDate date, Integer usefulLifeMonths, BigDecimal residualValue, String reason) {
    }

    record AdjustmentView(UUID id, UUID assetId, String propertyNo, String assetDescription, String kind, LocalDate date, BigDecimal amount,
            Integer addedLifeMonths, String fromClass, String toClass, String description, String reference, String status, boolean mine, UUID journalId,
            String decisionReason, Instant preparedAt) {
    }

    @Transactional
    public AdjustmentView improve(ImprovementInput in) {
        access.requireAny(Fa.MANAGE);
        var a = eligible(in.assetId());
        var date = date(in.date(), a);
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the cost of the improvement in pesos and centavos");
        }
        var added = in.addedLifeMonths() == null ? 0 : in.addedLifeMonths();
        if (added < 0 || added > 600) {
            throw new Errors.RuleViolation("INVALID_LIFE", "Months added to the useful life: 0 to 600");
        }
        if (in.description() == null || in.description().isBlank() || in.description().length() > 1000) {
            throw new Errors.RuleViolation("REQUIRED", "Describe the improvement and why it is capitalized (it adds capacity or life)");
        }
        requireDepreciatedBefore(a, date);
        var id = insert(a, "IMPROVEMENT", date, in.amount().setScale(2), added, null, null, in.description().trim(), in.reference());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Improvement of " + a.getPropertyNo() + " · " + in.amount().setScale(2).toPlainString(),
                in.amount(), "PHP", a.getFundCode(), a.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "adjustments", "IMPROVEMENT_REQUESTED").object("Asset", a.getPropertyNo())
                .after(Map.of("amount", in.amount().toPlainString(), "addedLifeMonths", added)).reason(in.description().trim()).build());
        return get(id);
    }

    @Transactional
    public AdjustmentView reclassify(ReclassificationInput in) {
        access.requireAny(Fa.MANAGE);
        var a = eligible(in.assetId());
        var date = date(in.date(), a);
        var from = classes.findById(a.getClassId()).orElseThrow();
        var to = in.toClassCode() == null ? null : classes.findAll().stream().filter(c -> c.getCode().equalsIgnoreCase(in.toClassCode().trim())).findFirst().orElse(null);
        if (to == null || !to.ppe()) {
            throw new Errors.RuleViolation("INVALID_CLASS", "Choose another PPE class; semi-expendable items are not reclassified to or from PPE");
        }
        // a transfer to or from investment property only when there is a change in use, with evidence (PAS 40 ¶57)
        var changeOfUse = (from.getKind() == AssetClass.Kind.INVESTMENT_PROP) != (to.getKind() == AssetClass.Kind.INVESTMENT_PROP);
        if (changeOfUse && (from.getKind() == AssetClass.Kind.INTANGIBLE || to.getKind() == AssetClass.Kind.INTANGIBLE)) {
            throw new Errors.RuleViolation("INVALID_CLASS", "An intangible asset is not investment property");
        }
        if (changeOfUse && (in.reason() == null || !in.reason().toLowerCase(Locale.ROOT).contains("use"))) {
            throw new Errors.RuleViolation("CHANGE_IN_USE", "A transfer to or from investment property needs evidence of a change in use (PAS 40 ¶57), "
                    + "e.g. \"change in use: owner-occupation ended, lease to a third party signed\"");
        }
        if (to.getId().equals(from.getId())) {
            throw new Errors.RuleViolation("SAME_CLASS", a.getPropertyNo() + " is already in " + from.getCode());
        }
        if (in.reason() == null || in.reason().isBlank() || in.reason().length() > 1000) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reason and authority for the reclassification");
        }
        requireDepreciatedBefore(a, date);
        var id = insert(a, "RECLASSIFICATION", date, null, null, from.getId(), to.getId(), in.reason().trim(), null);
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Reclassification of " + a.getPropertyNo() + " · " + from.getCode() + " → " + to.getCode(),
                a.getAcquisitionCost(), "PHP", a.getFundCode(), a.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "adjustments", "RECLASSIFICATION_REQUESTED").object("Asset", a.getPropertyNo())
                .after(Map.of("from", from.getCode(), "to", to.getCode())).reason(in.reason().trim()).build());
        return get(id);
    }

    /**
     * A revision of the useful life or residual value (a change in accounting estimate, applied from now on): after
     * approval the carrying amount less the new residual value is spread over the months left of the new life.
     */
    @Transactional
    public AdjustmentView reviseEstimate(EstimateInput in) {
        access.requireAny(Fa.MANAGE);
        var a = eligible(in.assetId());
        var date = date(in.date(), a);
        if (a.getUsefulLifeMonths() == null || a.getDepreciationStart() == null) {
            throw new Errors.RuleViolation("NOT_DEPRECIATED", a.getPropertyNo() + " is not depreciated; there is no estimate to revise");
        }
        var life = in.usefulLifeMonths();
        var used = (int) java.time.temporal.ChronoUnit.MONTHS.between(java.time.YearMonth.from(a.getDepreciationStart()), java.time.YearMonth.from(date));
        if (life == null || life <= used || life > 1200) {
            throw new Errors.RuleViolation("INVALID_LIFE", "The new total useful life must be longer than the " + used + " months already used (and at most 1,200)");
        }
        var residual = in.residualValue() == null ? a.getResidualValue() : in.residualValue();
        if (residual.signum() < 0 || residual.stripTrailingZeros().scale() > 2 || residual.compareTo(a.bookValue()) > 0) {
            throw new Errors.RuleViolation("INVALID_RESIDUAL", "The residual value must be between zero and the carrying amount " + a.bookValue().toPlainString());
        }
        if (in.reason() == null || in.reason().isBlank() || in.reason().length() > 1000) {
            throw new Errors.RuleViolation("REQUIRED", "Give the basis of the new estimate (e.g. an engineering assessment)");
        }
        requireDepreciatedBefore(a, date);
        var id = insert(a, "ESTIMATE", date, null, null, null, null, in.reason().trim(), null);
        jdbc.sql("UPDATE fa.asset_adjustment SET new_life_months = :l, new_residual = :r WHERE public_id = :id").param("l", life)
                .param("r", residual.setScale(2)).param("id", id).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Revised estimate of " + a.getPropertyNo() + " · " + life + " months, residual "
                + residual.setScale(2).toPlainString(), null, null, a.getFundCode(), a.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "adjustments", "ESTIMATE_REQUESTED").object("Asset", a.getPropertyNo())
                .after(Map.of("usefulLifeMonths", life, "residual", residual.toPlainString())).reason(in.reason().trim()).build());
        return get(id);
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("""
                SELECT id, asset_id, kind, adjustment_date, amount, added_life_months, from_class_id, to_class_id, description, status
                FROM fa.asset_adjustment WHERE public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3),
                rs.getObject(4, LocalDate.class), rs.getBigDecimal(5), rs.getObject(6), rs.getObject(7), rs.getObject(8), rs.getString(9), rs.getString(10)}).single();
        if (!"PENDING".equals(row[9])) {
            return;
        }
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            decide((long) row[0], e.outcome() == WorkflowEvents.Outcome.REJECTED ? "REJECTED" : "CANCELLED", null, e);
            audit.record(AuditEntry.of(Fa.MODULE, "adjustments", "ADJUSTMENT_" + e.outcome().name()).object("AssetAdjustment", id).reason(e.reason()).build());
            return;
        }
        if (runs.anyOpen()) {
            throw new Errors.Conflict("RUN_OPEN", "A depreciation run is being prepared or approved; finish it before approving this");
        }
        var a = assets.lockByIds(List.of((Long) row[1])).getFirst();
        if (Set.of(Asset.Status.DISPOSED, Asset.Status.PENDING, Asset.Status.REJECTED).contains(a.getStatus())) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus() + "; reject this");
        }
        var date = (LocalDate) row[3];
        requireDepreciatedBefore(a, date);
        var unit = org.unit(a.getOrgUnitId()).orElseThrow().publicId();
        var fund = a.getFundCode();
        var lines = new ArrayList<PostingApi.Line>();
        String text;
        if ("ESTIMATE".equals(row[2])) {
            var revised = jdbc.sql("SELECT new_life_months, new_residual FROM fa.asset_adjustment WHERE id = :id").param("id", row[0])
                    .query((rs, n) -> new Object[] {rs.getInt(1), rs.getBigDecimal(2)}).single();
            var before = a.getUsefulLifeMonths() + " months, residual " + a.getResidualValue().setScale(2).toPlainString();
            a.estimateRevised((int) revised[0], (BigDecimal) revised[1]);
            history.record(a, date, "UPDATED", "ESTIMATE", null, null, "Estimate revised from " + before + " to " + revised[0] + " months, residual "
                    + ((BigDecimal) revised[1]).setScale(2).toPlainString() + ": " + row[8], e.actorUserId());
            decide((long) row[0], "APPROVED", null, e);
            audit.record(AuditEntry.of(Fa.MODULE, "adjustments", "ESTIMATE_APPROVED").object("Asset", a.getPropertyNo()).severity(AuditEntry.Severity.HIGH)
                    .reason(e.reason()).build());
            return;
        }
        if ("IMPROVEMENT".equals(row[2])) {
            var amount = (BigDecimal) row[4];
            var cls = classes.findById(a.getClassId()).orElseThrow().getCode();
            text = "Capitalized improvement of " + a.getPropertyNo();
            lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ASSET", fund, cls, date), fund, unit, amount, null, text, null, null));
            lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "IMPROVEMENT_SOURCE", fund, cls, date), fund, unit, null, amount, text, null, null));
            var added = row[5] == null ? 0 : ((Number) row[5]).intValue();
            a.improved(amount, added);
            history.record(a, date, "IMPROVED", "IMPROVEMENT", null, amount, row[8] + (added > 0 ? " (life extended " + added + " months)" : ""), e.actorUserId());
        } else {
            var from = classes.findById(((Number) row[6]).longValue()).orElseThrow();
            var to = classes.findById(((Number) row[7]).longValue()).orElseThrow();
            if (a.getClassId() != from.getId()) {
                throw new Errors.Conflict("CLASS_CHANGED", a.getPropertyNo() + " is no longer in " + from.getCode() + "; reject this");
            }
            var ip = (from.getKind() == AssetClass.Kind.INVESTMENT_PROP) != (to.getKind() == AssetClass.Kind.INVESTMENT_PROP);
            text = (ip ? "Transfer on change in use (PAS 40 ¶57) of " : "Reclassification of ") + a.getPropertyNo() + " from " + from.getCode() + " to " + to.getCode();
            move(lines, "ASSET", fund, unit, from.getCode(), to.getCode(), a.getAcquisitionCost(), true, date, text);
            move(lines, "ACCUMULATED_DEPRECIATION", fund, unit, from.getCode(), to.getCode(), a.getAccumulatedDepreciation(), false, date, text);
            move(lines, "ACCUMULATED_IMPAIRMENT", fund, unit, from.getCode(), to.getCode(), a.getAccumulatedImpairment(), false, date, text);
            a.reclassified(to.getId());
            history.record(a, date, "RECLASSIFIED", "RECLASS", null, a.getAcquisitionCost(), from.getCode() + " → " + to.getCode() + ": " + row[8],
                    e.actorUserId());
        }
        var journal = posting.post(new PostingApi.PostingRequest(Fa.MODULE, "ASSET_ADJUSTMENT", id.toString(), "POSTED", "fa-adj:" + id, date, clock.today(),
                false, text, lines)
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now())).journalId();
        decide((long) row[0], "APPROVED", journal, e);
        audit.record(AuditEntry.of(Fa.MODULE, "adjustments", row[2] + "_APPROVED").object("Asset", a.getPropertyNo()).severity(AuditEntry.Severity.HIGH)
                .reason(e.reason()).build());
    }

    /** Moves a balance from the old class's account to the new one's: assets are debits, contra accounts credits. */
    private void move(List<PostingApi.Line> lines, String role, String fund, UUID unit, String fromClass, String toClass, BigDecimal amount, boolean debitBalance,
            LocalDate date, String text) {
        if (amount == null || amount.signum() == 0) {
            return;
        }
        var from = rules.account(Fa.EVENT, role, fund, fromClass, date);
        var to = rules.account(Fa.EVENT, role, fund, toClass, date);
        var a = amount.setScale(2, java.math.RoundingMode.HALF_UP);
        lines.add(new PostingApi.Line(to, fund, unit, debitBalance ? a : null, debitBalance ? null : a, text, null, null));
        lines.add(new PostingApi.Line(from, fund, unit, debitBalance ? null : a, debitBalance ? a : null, text, null, null));
    }

    @Transactional(readOnly = true)
    public List<AdjustmentView> list(UUID assetId) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "a.org_unit_id", "a.fund_code", "sc");
        var ids = assetId == null
                ? jdbc.sql("SELECT TOP 500 x.public_id FROM fa.asset_adjustment x JOIN fa.asset a ON a.id = x.asset_id WHERE " + f.sql() + " ORDER BY x.id DESC")
                        .params(f.params()).query(UUID.class).list()
                : jdbc.sql("SELECT x.public_id FROM fa.asset_adjustment x JOIN fa.asset a ON a.id = x.asset_id WHERE a.public_id = :a AND " + f.sql()
                        + " ORDER BY x.id DESC").param("a", assetId).params(f.params()).query(UUID.class).list();
        return ids.stream().map(this::get).toList();
    }

    @Transactional(readOnly = true)
    public AdjustmentView get(UUID id) {
        access.requireAny(Fa.READ);
        var owner = jdbc.sql("SELECT a.org_unit_id, a.fund_code FROM fa.asset_adjustment x JOIN fa.asset a ON a.id = x.asset_id WHERE x.public_id = :id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Asset adjustment " + id));
        access.requireRecord(Fa.READ, (Long) owner[0], (String) owner[1], "Asset adjustment");
        var me = currentUser.requireId();
        return jdbc.sql("""
                SELECT x.public_id, a.public_id, a.property_no, a.description, x.kind, x.adjustment_date, x.amount, x.added_life_months, f.code, t.code,
                       x.description, x.reference, x.status, x.prepared_by, x.journal_id, x.decision_reason, x.prepared_at
                FROM fa.asset_adjustment x JOIN fa.asset a ON a.id = x.asset_id
                LEFT JOIN fa.asset_class f ON f.id = x.from_class_id LEFT JOIN fa.asset_class t ON t.id = x.to_class_id
                WHERE x.public_id = :id""").param("id", id).query((rs, n) -> new AdjustmentView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getBigDecimal(7) == null ? null : rs.getBigDecimal(7).setScale(2),
                (Integer) rs.getObject(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13), rs.getLong(14) == me,
                rs.getObject(15, UUID.class), rs.getString(16), rs.getObject(17, LocalDateTime.class).toInstant(ZoneOffset.UTC))).optional()
                .orElseThrow(() -> new Errors.NotFound("Asset adjustment " + id));
    }

    // --- helpers ---

    private Asset eligible(UUID assetId) {
        var a = assets.findByPublicId(assetId == null ? new UUID(0, 0) : assetId).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        var cls = classes.findById(a.getClassId()).orElseThrow();
        if (!cls.ppe() || a.isExpensed()) {
            throw new Errors.RuleViolation("NOT_PPE", "Only PPE is improved or reclassified; semi-expendables are expensed when issued");
        }
        if (Set.of(Asset.Status.PENDING, Asset.Status.REJECTED, Asset.Status.DISPOSED).contains(a.getStatus())) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus());
        }
        if (a.isHeldForSale()) {
            throw new Errors.Conflict("HELD_FOR_SALE", a.getPropertyNo() + " is held for sale (PFRS 5); declassify it first");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM fa.asset_adjustment WHERE asset_id = :a AND status = 'PENDING'").param("a", a.getId()).query(Long.class).single() > 0) {
            throw new Errors.Conflict("ADJUSTMENT_PENDING", "An improvement or reclassification of " + a.getPropertyNo() + " is already waiting for approval");
        }
        return a;
    }

    private LocalDate date(LocalDate given, Asset a) {
        var d = given == null ? clock.today() : given;
        if (d.isAfter(clock.today()) || d.isBefore(a.getAcquisitionDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The date must be between the acquisition date and today");
        }
        return d;
    }

    /** The carrying amount must include depreciation up to the month before the adjustment. */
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

    private UUID insert(Asset a, String kind, LocalDate date, BigDecimal amount, Integer addedLife, Long fromClass, Long toClass, String description,
            String reference) {
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO fa.asset_adjustment (public_id, asset_id, kind, adjustment_date, amount, added_life_months, from_class_id, to_class_id, description,
                                                 reference, status, prepared_by, prepared_at)
                VALUES (:id, :a, :k, :d, :amt, :life, :from, :to, :desc, :ref, 'PENDING', :by, :at)""")
                .param("id", id).param("a", a.getId()).param("k", kind).param("d", date).param("amt", new SqlParameterValue(Types.DECIMAL, amount))
                .param("life", new SqlParameterValue(Types.INTEGER, addedLife)).param("from", new SqlParameterValue(Types.BIGINT, fromClass))
                .param("to", new SqlParameterValue(Types.BIGINT, toClass)).param("desc", description)
                .param("ref", new SqlParameterValue(Types.NVARCHAR, reference == null || reference.isBlank() ? null : reference.trim()))
                .param("by", currentUser.requireId()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
        return id;
    }

    private void decide(long id, String status, UUID journal, WorkflowEvents.InstanceCompleted e) {
        jdbc.sql("""
                UPDATE fa.asset_adjustment SET status = :s, journal_id = (SELECT public_id FROM acct.journal WHERE public_id = :j), decided_by = :by,
                       decided_at = :at, decision_reason = :why WHERE id = :id""")
                .param("s", status).param("j", journal == null ? new UUID(0, 0) : journal).param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId()))
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null : e.reason().length() > 500 ? e.reason().substring(0, 500) : e.reason()))
                .param("id", id).update();
    }
}
