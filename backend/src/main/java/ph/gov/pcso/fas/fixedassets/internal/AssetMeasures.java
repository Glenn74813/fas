package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.reporting.MaturityProfile;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The PFRS measurements of property that go beyond cost less depreciation (TOR 1.1), each prepared by the accountant
 * ({@value #MANAGE}) and posted when another person approves it ({@value #APPROVE}):
 * <ul>
 * <li><b>Held for sale</b> (PFRS 5): classified when its sale is highly probable within a year (¶7-8); measured at the
 * lower of its carrying amount and fair value less costs to sell (¶15), the write-down an impairment loss (¶20); no
 * longer depreciated (¶25); carried in the held-for-sale accounts and shown on its own line of the statement of financial
 * position (¶38). Later write-downs and gains (up to the losses recognised, ¶21), declassification and the sale with
 * its gain or loss. On declassification (¶26-28) the property returns at the lower of its carrying amount before
 * classification less the depreciation it would have been charged meanwhile and its recoverable amount at the date of
 * the decision not to sell (¶27): the catch-up depreciation is posted (Dr {@code FA/DEPRECIATION_EXPENSE} / Cr
 * {@code FA/ACCUMULATED_DEPRECIATION}) and the rest of the adjustment to profit or loss (¶28: Dr {@code FA/IMPAIRMENT_LOSS}
 * or Cr {@code HFS/IMPAIRMENT_REVERSAL}); depreciation resumes from the month of the decision.
 * Journals: Dr {@code HFS/ASSET}, {@code FA/ACCUMULATED_*} / Cr {@code FA/ASSET}; Dr {@code HFS/IMPAIRMENT_LOSS} / Cr
 * {@code HFS/ACCUMULATED_IMPAIRMENT}; on sale Dr {@code HFS/PROCEEDS} / Cr {@code HFS/ASSET}, {@code HFS/GAIN} or Dr
 * {@code HFS/LOSS}.</li>
 * <li><b>Revaluation</b> (PAS 16 ¶31-42) of property in a class whose approved policy is the revaluation model: the
 * accumulated depreciation is eliminated against the gross carrying amount (¶35(b)); an increase goes to the revaluation
 * surplus ({@code REVALUATION/SURPLUS}) except as it reverses a decrease recognised in profit or loss before
 * ({@code REVALUATION/GAIN}); a decrease first uses the surplus of the asset, the rest is a loss
 * ({@code REVALUATION/LOSS}) (¶39-40). Depreciation then spreads the revalued amount over the remaining life.</li>
 * <li><b>Borrowing costs</b> (PAS 23 ¶8-14) capitalised on a qualifying asset under construction: the capitalisation
 * rate times the weighted average expenditure for the period, not more than the costs incurred: Dr {@code FA/ASSET} / Cr
 * {@code BORROWING/SOURCE}.</li>
 * <li><b>Fair value of investment property</b> (PAS 40 ¶79(e)) for the notes; investment property itself is carried at
 * cost and depreciated like PPE, and moves to or from PPE by reclassification on a change in use (PAS 40 ¶57).</li>
 * <li><b>Class policy</b>: a class of PPE changes between the cost and revaluation models (PAS 16 ¶29, ¶36).</li>
 * </ul>
 */
@Service
class AssetMeasures {

    static final String HFS = "HFS";
    static final String REVALUATION = "REVALUATION";
    static final String BORROWING = "BORROWING";
    static final String READ = "acct:report:read";
    static final String MANAGE = "rpt:statement:manage";
    static final String APPROVE = "rpt:statement:approve";
    static final Set<String> KINDS = Set.of("HFS_CLASSIFY", "HFS_REMEASURE", "HFS_DECLASSIFY", "HFS_SALE", "REVALUATION", "BORROWING_COST", "IP_FAIR_VALUE");

    /**
     * One input for every kind; only the fields the kind needs are read. {@code fairValue}: HFS, revaluation, investment
     * property; {@code costsToSell}: HFS; {@code amount}: sale proceeds or the borrowing costs incurred in the period;
     * {@code rate} (% a year), {@code periodFrom}, {@code periodTo}, {@code expenditure}, {@code borrowing}: borrowing costs.
     */
    record MeasureInput(String kind, UUID assetId, LocalDate date, BigDecimal fairValue, BigDecimal costsToSell, Integer fairValueLevel, BigDecimal amount,
            BigDecimal rate, LocalDate periodFrom, LocalDate periodTo, BigDecimal expenditure, String borrowing, String basis) {
    }

    record MeasureView(UUID id, UUID assetId, String propertyNo, String description, String className, String kind, LocalDate date, BigDecimal carryingAmount,
            BigDecimal fairValue, BigDecimal costsToSell, Integer fairValueLevel, BigDecimal amount, BigDecimal profitEffect, BigDecimal surplusChange,
            BigDecimal rate, LocalDate periodFrom, LocalDate periodTo, BigDecimal expenditure, String borrowing, String basis, String status, String journalNo,
            boolean mine, Instant preparedAt, Instant approvedAt, String decisionReason) {
    }

    /** Property the measurements apply to: PPE and investment property in the register. */
    record AssetRow(UUID id, String propertyNo, String description, String classCode, String className, String kind, String measurement, boolean depreciable,
            BigDecimal cost, BigDecimal bookValue, boolean heldForSale, BigDecimal revaluationSurplus, String status, BigDecimal fairValue, LocalDate fairValueOn,
            Integer fairValueLevel) {
    }

    record PolicyInput(String classCode, String measurement, String reason) {
    }

    record PolicyView(UUID id, String classCode, String className, String measurement, String reason, String status, boolean mine, Instant preparedAt) {
    }

    private final JdbcClient jdbc;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final DepreciationRunRepository runs;
    private final AssetHistory history;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    AssetMeasures(JdbcClient jdbc, AssetRepository assets, AssetClassRepository classes, DepreciationRunRepository runs, AssetHistory history,
            OrgDirectory org, PostingApi posting, AccountDetermination rules, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit) {
        this.jdbc = jdbc;
        this.assets = assets;
        this.classes = classes;
        this.runs = runs;
        this.history = history;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    // --- reading ---

    @Transactional(readOnly = true)
    public List<AssetRow> assets() {
        var f = OfficeFilter.of(access.requireAny(READ), "a.org_unit_id", "a.fund_code", "sc");
        return jdbc.sql("""
                SELECT a.public_id, a.property_no, a.description, c.code, c.name, c.kind, c.measurement, c.depreciable, a.acquisition_cost,
                       a.acquisition_cost - a.accumulated_depreciation - a.accumulated_impairment, a.held_for_sale, a.revaluation_surplus, a.status,
                       a.fair_value, a.fair_value_on, a.fair_value_level
                FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id
                WHERE c.kind IN ('PPE', 'INVESTMENT_PROP') AND a.expensed = 0 AND a.status NOT IN ('PENDING', 'REJECTED', 'DISPOSED') AND\s""" + f.sql()
                + " ORDER BY c.kind DESC, a.property_no").params(f.params()).query((rs, n) -> new AssetRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBoolean(8), rs.getBigDecimal(9).setScale(2, RoundingMode.HALF_UP),
                rs.getBigDecimal(10).setScale(2, RoundingMode.HALF_UP), rs.getBoolean(11), rs.getBigDecimal(12).setScale(2, RoundingMode.HALF_UP), rs.getString(13),
                rs.getBigDecimal(14), rs.getObject(15, LocalDate.class), rs.getObject(16, Integer.class))).list();
    }

    @Transactional(readOnly = true)
    public List<MeasureView> list(String kind) {
        var f = OfficeFilter.of(access.requireAny(READ), "a.org_unit_id", "a.fund_code", "sc");
        var k = kind == null || kind.isBlank() ? null : kind.trim().toUpperCase(Locale.ROOT);
        return jdbc.sql("SELECT TOP 500 m.public_id FROM fa.asset_measure m JOIN fa.asset a ON a.id = m.asset_id WHERE (:k IS NULL OR m.kind = :k) AND "
                + f.sql() + " ORDER BY m.id DESC").param("k", new SqlParameterValue(Types.NVARCHAR, k)).params(f.params()).query(UUID.class).list().stream().map(this::get).toList();
    }

    MeasureView get(UUID id) {
        var me = currentUser.requireId();
        return jdbc.sql("""
                SELECT m.public_id, a.public_id, a.property_no, a.description, c.name, m.kind, m.measure_date, m.carrying_amount, m.fair_value, m.costs_to_sell,
                       m.fair_value_level, m.amount, m.profit_effect, m.surplus_change, m.rate, m.period_from, m.period_to, m.expenditure, m.borrowing, m.basis,
                       m.status, m.journal_no, m.prepared_by, m.prepared_at, m.approved_at, m.decision_reason
                FROM fa.asset_measure m JOIN fa.asset a ON a.id = m.asset_id JOIN fa.asset_class c ON c.id = a.class_id WHERE m.public_id = :id""")
                .param("id", id).query((rs, n) -> new MeasureView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getBigDecimal(10),
                        rs.getObject(11, Integer.class), rs.getBigDecimal(12), rs.getBigDecimal(13), rs.getBigDecimal(14), rs.getBigDecimal(15),
                        rs.getObject(16, LocalDate.class), rs.getObject(17, LocalDate.class), rs.getBigDecimal(18), rs.getString(19), rs.getString(20),
                        rs.getString(21), rs.getString(22), rs.getLong(23) == me, rs.getTimestamp(24).toInstant(),
                        rs.getTimestamp(25) == null ? null : rs.getTimestamp(25).toInstant(), rs.getString(26))).optional()
                .orElseThrow(() -> new Errors.NotFound("Property measurement " + id));
    }

    // --- preparing ---

    @Transactional
    public MeasureView propose(MeasureInput in) {
        access.require(MANAGE);
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new Errors.RuleViolation("KIND_INVALID", "Choose what is measured: held for sale, its remeasurement, declassification or sale, a revaluation, "
                    + "borrowing costs or the fair value of investment property");
        }
        var a = assets.findByPublicId(in.assetId() == null ? new UUID(0, 0) : in.assetId()).orElseThrow(() -> new Errors.NotFound("Asset"));
        var cls = classes.findById(a.getClassId()).orElseThrow();
        if (!(cls.getKind() == AssetClass.Kind.PPE || cls.getKind() == AssetClass.Kind.INVESTMENT_PROP) || a.isExpensed()) {
            throw new Errors.RuleViolation("NOT_PROPERTY", "Only property, plant and equipment and investment property are measured here");
        }
        if (Set.of(Asset.Status.PENDING, Asset.Status.REJECTED, Asset.Status.DISPOSED).contains(a.getStatus())) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus());
        }
        if (jdbc.sql("SELECT COUNT(*) FROM fa.asset_measure WHERE asset_id = :a AND status = 'PENDING'").param("a", a.getId()).query(Integer.class).single() > 0) {
            throw new Errors.Conflict("MEASURE_PENDING", "A measurement of " + a.getPropertyNo() + " is already waiting for approval");
        }
        if (in.basis() == null || in.basis().isBlank() || in.basis().length() > 1000) {
            throw new Errors.RuleViolation("REQUIRED", basisHint(kind));
        }
        var date = in.date() == null ? clock.today() : in.date();
        if (!"BORROWING_COST".equals(kind) && (date.isAfter(clock.today()) || date.isBefore(a.getAcquisitionDate()))) {
            throw new Errors.RuleViolation("INVALID_DATE", "The date must be between the acquisition date and today");
        }
        BigDecimal fair = null;
        BigDecimal costs = null;
        Integer level = null;
        BigDecimal amount = null;
        BigDecimal rate = null;
        BigDecimal expenditure = null;
        LocalDate from = null;
        LocalDate to = null;
        String borrowing = null;
        var basis = in.basis().trim();
        switch (kind) {
            case "HFS_CLASSIFY", "HFS_REMEASURE" -> {
                if ("HFS_CLASSIFY".equals(kind) && a.isHeldForSale()) {
                    throw new Errors.Conflict("HELD_FOR_SALE", a.getPropertyNo() + " is already held for sale");
                }
                if ("HFS_REMEASURE".equals(kind) && !a.isHeldForSale()) {
                    throw new Errors.Conflict("NOT_HELD_FOR_SALE", a.getPropertyNo() + " is not held for sale");
                }
                fair = pesos(in.fairValue(), "fair value", true);
                costs = in.costsToSell() == null ? BigDecimal.ZERO.setScale(2) : pesos(in.costsToSell(), "costs to sell", true);
                level = level(in.fairValueLevel());
                if ("HFS_CLASSIFY".equals(kind)) {
                    requireDepreciatedBefore(a, date);
                }
            }
            case "HFS_DECLASSIFY" -> {
                if (!a.isHeldForSale()) {
                    throw new Errors.Conflict("NOT_HELD_FOR_SALE", a.getPropertyNo() + " is not held for sale");
                }
                // PFRS 5 ¶27(b): the recoverable amount at the date of the decision not to sell
                fair = pesos(in.fairValue(), "recoverable amount at the date of the decision not to sell (PFRS 5 ¶27(b))", true);
                level = in.fairValueLevel() == null ? null : level(in.fairValueLevel());
            }
            case "HFS_SALE" -> {
                if (!a.isHeldForSale()) {
                    throw new Errors.Conflict("NOT_HELD_FOR_SALE", a.getPropertyNo() + " is not held for sale; property not held for sale is disposed of through Disposal");
                }
                amount = pesos(in.amount(), "proceeds of the sale", true);
            }
            case "REVALUATION" -> {
                if (cls.getKind() != AssetClass.Kind.PPE || !"REVALUATION".equals(cls.getMeasurement())) {
                    throw new Errors.RuleViolation("COST_MODEL", "Class " + cls.getCode() + " is carried at cost; only a class whose approved policy is the "
                            + "revaluation model is revalued (PAS 16 ¶29, ¶36)");
                }
                if (a.isHeldForSale()) {
                    throw new Errors.Conflict("HELD_FOR_SALE", a.getPropertyNo() + " is held for sale");
                }
                fair = pesos(in.fairValue(), "revalued amount (fair value)", true);
                level = level(in.fairValueLevel());
                requireDepreciatedBefore(a, date);
            }
            case "BORROWING_COST" -> {
                if (cls.depreciable()) {
                    throw new Errors.RuleViolation("NOT_QUALIFYING", "Borrowing costs are capitalised on a qualifying asset still under construction "
                            + "(a construction-in-progress class, not yet depreciated) (PAS 23 ¶5, ¶8)");
                }
                rate = in.rate();
                if (rate == null || rate.signum() <= 0 || rate.compareTo(BigDecimal.valueOf(100)) >= 0) {
                    throw new Errors.RuleViolation("RATE_INVALID", "Give the capitalisation rate as a percentage a year (PAS 23 ¶14)");
                }
                from = in.periodFrom();
                to = in.periodTo();
                if (from == null || to == null || to.isBefore(from) || to.isAfter(clock.today()) || from.isBefore(a.getAcquisitionDate())) {
                    throw new Errors.RuleViolation("PERIOD_INVALID", "Give the capitalisation period: from the start of construction or later up to today (PAS 23 ¶17-25)");
                }
                expenditure = pesos(in.expenditure(), "weighted average expenditure on the asset in the period", false);
                var incurred = pesos(in.amount(), "borrowing costs incurred in the period", false);
                if (in.borrowing() == null || in.borrowing().isBlank()) {
                    throw new Errors.RuleViolation("REQUIRED", "Name the borrowing (loan agreement) the costs arise on");
                }
                borrowing = in.borrowing().trim();
                amount = borrowingCost(expenditure, rate, from, to).min(incurred);
                if (amount.signum() <= 0) {
                    throw new Errors.RuleViolation("NOTHING_TO_CAPITALISE", "Nothing to capitalise for that period");
                }
                basis = basis + " (borrowing costs incurred in the period " + DocumentFormat.amount(incurred) + ")";
                date = to;
            }
            case "IP_FAIR_VALUE" -> {
                if (cls.getKind() != AssetClass.Kind.INVESTMENT_PROP) {
                    throw new Errors.RuleViolation("NOT_INVESTMENT_PROPERTY", a.getPropertyNo() + " is not investment property");
                }
                fair = pesos(in.fairValue(), "fair value", true);
                level = level(in.fairValueLevel());
                if (level == null) {
                    throw new Errors.RuleViolation("LEVEL_REQUIRED", "Give the level of the fair value hierarchy (PFRS 13 ¶93(b))");
                }
            }
            default -> throw new IllegalStateException(kind);
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO fa.asset_measure (public_id, asset_id, kind, measure_date, carrying_amount, fair_value, costs_to_sell, fair_value_level, amount, rate,
                    period_from, period_to, expenditure, borrowing, basis, status, prepared_by, prepared_at)
                VALUES (:id, :a, :k, :d, :c, :fv, :cs, :lv, :amt, :r, :pf, :pt, :ex, :b, :basis, 'PENDING', :by, :at)""").param("id", id).param("a", a.getId())
                .param("k", kind).param("d", date).param("c", money(a.bookValue())).param("fv", dec(fair)).param("cs", dec(costs))
                .param("lv", new SqlParameterValue(Types.TINYINT, level)).param("amt", dec(amount)).param("r", dec(rate))
                .param("pf", new SqlParameterValue(Types.DATE, from)).param("pt", new SqlParameterValue(Types.DATE, to)).param("ex", dec(expenditure))
                .param("b", new SqlParameterValue(Types.NVARCHAR, borrowing)).param("basis", basis).param("by", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).update();
        audit.record(AuditEntry.of(Fa.MODULE, "pfrs", kind + "_PROPOSED").object("Asset", a.getPropertyNo()).reason(basis).build());
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Awaiting(label(kind) + " of property " + a.getPropertyNo(), APPROVE, ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY,
                currentUser.requireId(), "/pfrs"));
        return get(id);
    }

    private static String basisHint(String kind) {
        return switch (kind) {
            case "HFS_CLASSIFY" -> "Give the basis: the approved plan to sell, the active search for a buyer and the sale expected within a year (PFRS 5 ¶7-8)";
            case "HFS_REMEASURE", "REVALUATION", "IP_FAIR_VALUE" -> "Give the basis of the fair value: the appraiser and report, or the market evidence";
            case "HFS_DECLASSIFY" -> "Give why the sale is no longer highly probable (PFRS 5 ¶26)";
            case "HFS_SALE" -> "Give the deed of sale or the award, and the buyer";
            default -> "Give the basis: the loan agreement and the construction";
        };
    }

    /** Borrowing costs for the period: expenditure × rate × actual days / 365 (PAS 23 ¶14). */
    static BigDecimal borrowingCost(BigDecimal expenditure, BigDecimal ratePercent, LocalDate from, LocalDate to) {
        var days = ChronoUnit.DAYS.between(from, to) + 1;
        return expenditure.multiply(ratePercent).multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(36500), 2, RoundingMode.HALF_UP);
    }

    // --- approving ---

    /** Tells approvers and preparers (TOR 8.1). */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher noticeEvents;

    private void notice(Object event) {
        if (noticeEvents != null) {
            noticeEvents.publishEvent(event);
        }
    }


    @Transactional
    public MeasureView reject(UUID id, String reason) {
        var prepared = requireApprover(id);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for rejecting it");
        }
        jdbc.sql("UPDATE fa.asset_measure SET status = 'REJECTED', approved_by = :by, approved_at = :at, decision_reason = :r WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).param("r", reason.trim()).param("id", id).update();
        var rejected = get(id);
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided(label(rejected.kind()) + " of property " + rejected.propertyNo(), false, reason.trim(), (long) prepared[0], currentUser.requireId(), "/pfrs"));
        return rejected;
    }

    @Transactional
    public MeasureView approve(UUID id) {
        var prep = requireApprover(id);
        if (runs.anyOpen()) {
            throw new Errors.Conflict("RUN_OPEN", "A depreciation run is being prepared or approved; finish it before approving this");
        }
        var m = get(id);
        var a = assets.lockByIds(List.of(jdbc.sql("SELECT asset_id FROM fa.asset_measure WHERE public_id = :id").param("id", id).query(Long.class).single()))
                .getFirst();
        if (a.getStatus() == Asset.Status.DISPOSED) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " has been disposed of; reject this");
        }
        var cls = classes.findById(a.getClassId()).orElseThrow();
        var fund = a.getFundCode();
        var unit = org.unit(a.getOrgUnitId()).orElseThrow().publicId();
        var date = m.date();
        var lines = new ArrayList<PostingApi.Line>();
        var carrying = money(a.bookValue());
        BigDecimal profit = null;
        BigDecimal surplus = null;
        String text;
        String event;
        switch (m.kind()) {
            case "HFS_CLASSIFY" -> {
                if (a.isHeldForSale()) {
                    throw new Errors.Conflict("HELD_FOR_SALE", a.getPropertyNo() + " is already held for sale");
                }
                requireDepreciatedBefore(a, date);
                var recoverable = m.fairValue().subtract(m.costsToSell());
                var loss = carrying.subtract(recoverable).max(BigDecimal.ZERO);
                text = "Classified as held for sale: " + a.getPropertyNo() + " (PFRS 5)";
                debit(lines, account(HFS, "ASSET", fund, null, date), fund, unit, carrying, text);
                debit(lines, account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", fund, cls.getCode(), date), fund, unit, money(a.getAccumulatedDepreciation()), text);
                debit(lines, account(Fa.EVENT, "ACCUMULATED_IMPAIRMENT", fund, cls.getCode(), date), fund, unit, money(a.getAccumulatedImpairment()), text);
                credit(lines, account(Fa.EVENT, "ASSET", fund, cls.getCode(), date), fund, unit, money(a.getAcquisitionCost()), text);
                if (loss.signum() > 0) {
                    var t = "Written down to fair value less costs to sell (PFRS 5 ¶20)";
                    debit(lines, account(HFS, "IMPAIRMENT_LOSS", fund, null, date), fund, unit, loss, t);
                    credit(lines, account(HFS, "ACCUMULATED_IMPAIRMENT", fund, null, date), fund, unit, loss, t);
                    a.impaired(loss);
                }
                a.heldForSale(true);
                profit = loss.negate();
                event = "HELD_FOR_SALE";
            }
            case "HFS_REMEASURE" -> {
                requireHeld(a);
                var atClassification = hfsCarryingAtClassification(a.getId());
                var target = m.fairValue().subtract(m.costsToSell()).max(BigDecimal.ZERO).min(atClassification);
                var change = target.subtract(carrying);
                if (change.signum() == 0) {
                    throw new Errors.RuleViolation("NO_CHANGE", "The carrying amount already equals the lower of its amount at classification and fair value less costs to sell");
                }
                text = (change.signum() < 0 ? "Further write-down of " : "Gain on remeasurement of ") + a.getPropertyNo() + " held for sale (PFRS 5 ¶20-21)";
                if (change.signum() < 0) {
                    debit(lines, account(HFS, "IMPAIRMENT_LOSS", fund, null, date), fund, unit, change.negate(), text);
                    credit(lines, account(HFS, "ACCUMULATED_IMPAIRMENT", fund, null, date), fund, unit, change.negate(), text);
                } else {
                    debit(lines, account(HFS, "ACCUMULATED_IMPAIRMENT", fund, null, date), fund, unit, change, text);
                    credit(lines, account(HFS, "IMPAIRMENT_REVERSAL", fund, null, date), fund, unit, change, text);
                }
                a.impaired(change.negate());
                profit = change;
                event = "HELD_FOR_SALE";
            }
            case "HFS_DECLASSIFY" -> {
                requireHeld(a);
                var d = declassification(a, cls, date, hfsCarryingAtClassification(a.getId()), m.fairValue());
                text = "No longer held for sale: " + a.getPropertyNo() + " returned to " + cls.getName() + " (PFRS 5 ¶26-28)";
                // back to the property accounts, clearing the held-for-sale accounts
                debit(lines, account(Fa.EVENT, "ASSET", fund, cls.getCode(), date), fund, unit, money(a.getAcquisitionCost()), text);
                debit(lines, account(HFS, "ACCUMULATED_IMPAIRMENT", fund, null, date), fund, unit, d.hfsLoss(), text);
                credit(lines, account(HFS, "ASSET", fund, null, date), fund, unit, d.atClassification(), text);
                credit(lines, account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", fund, cls.getCode(), date), fund, unit, money(a.getAccumulatedDepreciation()), text);
                credit(lines, account(Fa.EVENT, "ACCUMULATED_IMPAIRMENT", fund, cls.getCode(), date), fund, unit, d.impairmentAfter(), text);
                // ¶27(a): the depreciation it would have been charged while held for sale
                var t1 = "Depreciation not charged while held for sale (PFRS 5 ¶27(a))";
                debit(lines, account(Fa.EVENT, "DEPRECIATION_EXPENSE", fund, cls.getCode(), date), fund, unit, d.catchUp(), t1);
                credit(lines, account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", fund, cls.getCode(), date), fund, unit, d.catchUp(), t1);
                // ¶28: the rest of the adjustment to the lower of that amount and the recoverable amount, in profit or loss
                var t2 = "Remeasured on ceasing to be held for sale (PFRS 5 ¶28)";
                if (d.rest().signum() > 0) {
                    credit(lines, account(HFS, "IMPAIRMENT_REVERSAL", fund, null, date), fund, unit, d.rest(), t2);
                } else {
                    debit(lines, account(Fa.EVENT, "IMPAIRMENT_LOSS", fund, cls.getCode(), date), fund, unit, d.rest().negate(), t2);
                }
                if (d.catchUp().signum() > 0) {
                    a.depreciated(d.catchUp(), d.through());
                }
                a.impaired(d.rest().negate());
                a.heldForSale(false);
                profit = d.target().subtract(carrying);
                event = "DECLASSIFIED";
            }
            case "HFS_SALE" -> {
                requireHeld(a);
                var atClassification = hfsCarryingAtClassification(a.getId());
                var hfsLoss = atClassification.subtract(carrying);
                var gain = m.amount().subtract(carrying);
                text = "Sale of " + a.getPropertyNo() + " held for sale";
                debit(lines, account(HFS, "PROCEEDS", fund, null, date), fund, unit, m.amount(), text);
                debit(lines, account(HFS, "ACCUMULATED_IMPAIRMENT", fund, null, date), fund, unit, hfsLoss, text);
                credit(lines, account(HFS, "ASSET", fund, null, date), fund, unit, atClassification, text);
                if (gain.signum() > 0) {
                    credit(lines, account(HFS, "GAIN", fund, null, date), fund, unit, gain, text);
                } else if (gain.signum() < 0) {
                    debit(lines, account(HFS, "LOSS", fund, null, date), fund, unit, gain.negate(), text);
                }
                a.disposed();
                profit = gain;
                event = "DISPOSED";
            }
            case "REVALUATION" -> {
                if (!"REVALUATION".equals(cls.getMeasurement())) {
                    throw new Errors.RuleViolation("COST_MODEL", "Class " + cls.getCode() + " is now carried at cost; reject this");
                }
                requireDepreciatedBefore(a, date);
                var revalued = m.fairValue();
                var change = revalued.subtract(carrying);
                // earlier decreases of this asset recognised in profit or loss, and its surplus
                var earlierLosses = jdbc.sql("""
                        SELECT COALESCE(-SUM(profit_effect), 0) FROM fa.asset_measure WHERE asset_id = :a AND kind = 'REVALUATION' AND status = 'APPROVED'""")
                        .param("a", a.getId()).query(BigDecimal.class).single().max(BigDecimal.ZERO);
                var held = money(a.getRevaluationSurplus());
                text = "Revaluation of " + a.getPropertyNo() + " to " + DocumentFormat.amount(revalued) + " (PAS 16 ¶31-42)";
                debit(lines, account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", fund, cls.getCode(), date), fund, unit, money(a.getAccumulatedDepreciation()), text);
                debit(lines, account(Fa.EVENT, "ACCUMULATED_IMPAIRMENT", fund, cls.getCode(), date), fund, unit, money(a.getAccumulatedImpairment()), text);
                var gross = revalued.subtract(money(a.getAcquisitionCost()));
                if (gross.signum() > 0) {
                    debit(lines, account(Fa.EVENT, "ASSET", fund, cls.getCode(), date), fund, unit, gross, text);
                } else {
                    credit(lines, account(Fa.EVENT, "ASSET", fund, cls.getCode(), date), fund, unit, gross.negate(), text);
                }
                if (change.signum() >= 0) {
                    var reversal = change.min(earlierLosses);
                    credit(lines, account(REVALUATION, "GAIN", fund, null, date), fund, unit, reversal, text);
                    credit(lines, account(REVALUATION, "SURPLUS", fund, null, date), fund, unit, change.subtract(reversal), text);
                    profit = reversal;
                    surplus = change.subtract(reversal);
                } else {
                    var used = change.negate().min(held);
                    debit(lines, account(REVALUATION, "SURPLUS", fund, null, date), fund, unit, used, text);
                    debit(lines, account(REVALUATION, "LOSS", fund, null, date), fund, unit, change.negate().subtract(used), text);
                    profit = change.negate().subtract(used).negate();
                    surplus = used.negate();
                }
                a.revalued(revalued, surplus);
                event = "REVALUED";
            }
            case "BORROWING_COST" -> {
                text = "Borrowing costs capitalised on " + a.getPropertyNo() + " at " + m.rate().stripTrailingZeros().toPlainString() + "% (PAS 23)";
                debit(lines, account(Fa.EVENT, "ASSET", fund, cls.getCode(), date), fund, unit, m.amount(), text);
                credit(lines, account(BORROWING, "SOURCE", fund, null, date), fund, unit, m.amount(), text);
                a.improved(m.amount(), 0);
                event = "CAPITALISED";
            }
            case "IP_FAIR_VALUE" -> {
                jdbc.sql("UPDATE fa.asset SET fair_value = :fv, fair_value_on = :d, fair_value_level = :l, fair_value_basis = :b WHERE id = :id")
                        .param("fv", m.fairValue()).param("d", date).param("l", m.fairValueLevel()).param("b", m.basis()).param("id", a.getId()).update();
                text = null;
                event = "FAIR_VALUE";
            }
            default -> throw new IllegalStateException(m.kind());
        }
        var now = clock.now();
        PostingApi.Posted journal = null;
        if (!lines.isEmpty()) {
            journal = posting.post(new PostingApi.PostingRequest(Fa.MODULE, "PFRS_" + m.kind(), a.getPropertyNo() + "/" + date, "APPROVED", "fa-pfrs:" + id, date,
                    clock.today(), false, text, lines).approvedBy((Long) prep[0], (Instant) prep[1], currentUser.requireId(), now));
        }
        jdbc.sql("""
                UPDATE fa.asset_measure SET status = 'APPROVED', carrying_amount = :c, profit_effect = :p, surplus_change = :s, approved_by = :by, approved_at = :at,
                    journal_id = :j, journal_no = :n WHERE public_id = :id""").param("c", carrying).param("p", dec(profit)).param("s", dec(surplus))
                .param("by", currentUser.requireId()).param("at", Timestamp.from(now))
                .param("j", journal == null ? null : journal.journalId())
                .param("n", new SqlParameterValue(Types.NVARCHAR, journal == null ? null : journal.journalNo())).param("id", id).update();
        history.record(a, date, event, "PFRS", null, "IP_FAIR_VALUE".equals(m.kind()) ? m.fairValue() : profit != null ? profit : m.amount(),
                label(m.kind()) + ": " + m.basis(), currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "pfrs", m.kind() + "_APPROVED").object("Asset", a.getPropertyNo()).severity(AuditEntry.Severity.HIGH).build());
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided(label(m.kind()) + " of property " + a.getPropertyNo(), true, null, (long) prep[0], currentUser.requireId(), "/pfrs"));
        return get(id);
    }

    static String label(String kind) {
        return switch (kind) {
            case "HFS_CLASSIFY" -> "Classified as held for sale (PFRS 5)";
            case "HFS_REMEASURE" -> "Held for sale remeasured (PFRS 5)";
            case "HFS_DECLASSIFY" -> "No longer held for sale (PFRS 5)";
            case "HFS_SALE" -> "Sold (PFRS 5)";
            case "REVALUATION" -> "Revalued (PAS 16)";
            case "BORROWING_COST" -> "Borrowing costs capitalised (PAS 23)";
            default -> "Fair value (PAS 40)";
        };
    }

    /**
     * The measurement on ceasing to be held for sale (PFRS 5 ¶27): {@code catchUp} the depreciation it would have been
     * charged up to the month before {@code date} on its carrying amount before classification, {@code target} the lower
     * of that carrying amount less {@code catchUp} and {@code recoverable}; {@code impairmentAfter} the accumulated
     * impairment that leaves it at {@code target}, and {@code rest} the gain (positive) or loss of ¶28 beyond the catch-up.
     */
    record Declassification(BigDecimal atClassification, BigDecimal hfsLoss, BigDecimal catchUp, LocalDate through, BigDecimal target,
            BigDecimal impairmentAfter, BigDecimal rest) {
    }

    static Declassification declassification(Asset a, AssetClass cls, LocalDate date, BigDecimal atClassification, BigDecimal recoverable) {
        var carrying = money(a.bookValue());
        var hfsLoss = atClassification.subtract(carrying);
        var impairmentBefore = money(a.getAccumulatedImpairment()).subtract(hfsLoss);
        var catchUp = BigDecimal.ZERO.setScale(2);
        LocalDate through = null;
        if (cls.depreciable() && a.getUsefulLifeMonths() != null && a.getDepreciationStart() != null) {
            var before = YearMonth.from(date).minusMonths(1);
            var due = Depreciation.through(a.getAcquisitionCost(), a.getResidualValue(), a.getUsefulLifeMonths(), YearMonth.from(a.getDepreciationStart()),
                    a.getDepreciatedThrough() == null ? null : YearMonth.from(a.getDepreciatedThrough()), a.getAccumulatedDepreciation(), impairmentBefore,
                    impairmentBefore.signum() > 0 || a.getImprovementCost().signum() > 0 || a.isEstimateRevised(), before);
            if (due.months() > 0) {
                catchUp = money(due.amount());
                through = before.atEndOfMonth();
            }
        }
        var target = money(atClassification.subtract(catchUp).min(recoverable).max(BigDecimal.ZERO));
        var impairmentAfter = money(a.getAcquisitionCost()).subtract(money(a.getAccumulatedDepreciation())).subtract(catchUp).subtract(target);
        var rest = money(a.getAccumulatedImpairment()).subtract(impairmentAfter);
        return new Declassification(atClassification, hfsLoss, catchUp, through, target, impairmentAfter, rest);
    }

    /** What the held-for-sale account holds for the asset: its carrying amount when it was classified. */
    private BigDecimal hfsCarryingAtClassification(long assetId) {
        return jdbc.sql("""
                SELECT TOP 1 carrying_amount FROM fa.asset_measure WHERE asset_id = :a AND kind = 'HFS_CLASSIFY' AND status = 'APPROVED' ORDER BY id DESC""")
                .param("a", assetId).query(BigDecimal.class).single();
    }

    private static void requireHeld(Asset a) {
        if (!a.isHeldForSale()) {
            throw new Errors.Conflict("NOT_HELD_FOR_SALE", a.getPropertyNo() + " is not held for sale; reject this");
        }
    }

    /** Checks the approver is another person; returns the preparer and when it was prepared. */
    private Object[] requireApprover(UUID id) {
        access.require(APPROVE);
        var row = jdbc.sql("SELECT prepared_by, prepared_at, status FROM fa.asset_measure WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getString(3)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Property measurement " + id));
        if ((long) row[0] == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-PFRS", "The measurement is approved by someone other than the person who prepared it");
        }
        if (!"PENDING".equals(row[2])) {
            throw new Errors.Conflict("ALREADY_DECIDED", "The measurement is already decided");
        }
        return row;
    }

    /** The carrying amount must include depreciation up to the month before the date. */
    static void requireDepreciatedBefore(Asset a, LocalDate date) {
        if (a.getUsefulLifeMonths() == null || a.getDepreciationStart() == null || a.isHeldForSale()) {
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

    // --- class policy (PAS 16 ¶29) ---

    @Transactional
    public PolicyView proposePolicy(PolicyInput in) {
        access.require(MANAGE);
        var cls = in.classCode() == null ? null : classes.findByCode(in.classCode().trim().toUpperCase(Locale.ROOT)).orElse(null);
        if (cls == null || cls.getStatus() != AssetClass.Status.ACTIVE) {
            throw new Errors.RuleViolation("UNKNOWN_CLASS", "Choose an active property class");
        }
        var model = in.measurement() == null ? "" : in.measurement().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("COST", "REVALUATION").contains(model)) {
            throw new Errors.RuleViolation("MODEL_INVALID", "The measurement model is the cost model or the revaluation model");
        }
        if ("REVALUATION".equals(model) && cls.getKind() != AssetClass.Kind.PPE) {
            throw new Errors.RuleViolation("COST_ONLY", "Only a class of property, plant and equipment may use the revaluation model; investment property and "
                    + "intangible assets stay at cost");
        }
        if (model.equals(cls.getMeasurement())) {
            throw new Errors.RuleViolation("SAME_MODEL", "Class " + cls.getCode() + " already uses that model");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reason and the authority (e.g. the Board resolution) for the change of policy");
        }
        var id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO fa.class_measurement_change (public_id, class_id, measurement, reason, status, prepared_by, prepared_at)
                    VALUES (:id, :c, :m, :r, 'PENDING', :by, :at)""").param("id", id).param("c", cls.getId()).param("m", model).param("r", in.reason().trim())
                    .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("POLICY_PENDING", "A change of policy of " + cls.getCode() + " is already waiting for approval");
        }
        audit.record(AuditEntry.of(Fa.MODULE, "pfrs", "CLASS_POLICY_PROPOSED").object("AssetClass", cls.getCode()).after(Map.of("measurement", model))
                .reason(in.reason().trim()).build());
        return policies().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public PolicyView approvePolicy(UUID id) {
        access.require(APPROVE);
        var row = jdbc.sql("SELECT class_id, measurement, prepared_by, status FROM fa.class_measurement_change WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Change of policy " + id));
        if ((long) row[2] == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-PFRS", "The change of policy is approved by someone other than the person who proposed it");
        }
        if (!"PENDING".equals(row[3])) {
            throw new Errors.Conflict("ALREADY_DECIDED", "The change of policy is already decided");
        }
        var cls = classes.findById((long) row[0]).orElseThrow();
        cls.measurement((String) row[1]);
        classes.save(cls);
        jdbc.sql("UPDATE fa.class_measurement_change SET status = 'APPROVED', approved_by = :by, approved_at = :at WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).param("id", id).update();
        audit.record(AuditEntry.of(Fa.MODULE, "pfrs", "CLASS_POLICY_APPROVED").object("AssetClass", cls.getCode()).severity(AuditEntry.Severity.HIGH).build());
        return policies().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<PolicyView> policies() {
        access.requireAny(READ); // class measurement models: shared reference data (Inc 166)
        var me = currentUser.requireId();
        return jdbc.sql("""
                SELECT x.public_id, c.code, c.name, x.measurement, x.reason, x.status, x.prepared_by, x.prepared_at FROM fa.class_measurement_change x
                JOIN fa.asset_class c ON c.id = x.class_id ORDER BY x.id DESC""").query((rs, n) -> new PolicyView(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getLong(7) == me, rs.getTimestamp(8).toInstant())).list();
    }

    // --- helpers ---

    private String account(String event, String role, String fund, String subtype, LocalDate date) {
        return rules.account(event, role, fund, subtype, date);
    }

    private static void debit(List<PostingApi.Line> lines, String account, String fund, UUID unit, BigDecimal amount, String text) {
        if (amount != null && amount.signum() > 0) {
            lines.add(new PostingApi.Line(account, fund, unit, amount.setScale(2, RoundingMode.HALF_UP), null, text, null, null));
        }
    }

    private static void credit(List<PostingApi.Line> lines, String account, String fund, UUID unit, BigDecimal amount, String text) {
        if (amount != null && amount.signum() > 0) {
            lines.add(new PostingApi.Line(account, fund, unit, null, amount.setScale(2, RoundingMode.HALF_UP), text, null, null));
        }
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, v);
    }

    private static BigDecimal pesos(BigDecimal v, String what, boolean zeroAllowed) {
        if (v == null || v.signum() < 0 || (!zeroAllowed && v.signum() == 0) || v.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("AMOUNT_INVALID", "Give the " + what + " in pesos and centavos");
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static Integer level(Integer level) {
        if (level != null && (level < 1 || level > 3)) {
            throw new Errors.RuleViolation("LEVEL_INVALID", "The fair value hierarchy has levels 1, 2 and 3 (PFRS 13 ¶72)");
        }
        return level;
    }
}

@RestController
@RequestMapping("/api/v1/property/pfrs")
class AssetMeasuresController {

    private final AssetMeasures measures;

    AssetMeasuresController(AssetMeasures measures) {
        this.measures = measures;
    }

    @GetMapping("/assets")
    public List<AssetMeasures.AssetRow> assets() {
        return measures.assets();
    }

    @GetMapping("/measures")
    public List<AssetMeasures.MeasureView> list(@RequestParam(required = false) String kind) {
        return measures.list(kind);
    }

    @PostMapping("/measures")
    @ResponseStatus(HttpStatus.CREATED)
    public AssetMeasures.MeasureView propose(@RequestBody AssetMeasures.MeasureInput in) {
        return measures.propose(in);
    }

    @PostMapping("/measures/{id}/approve")
    public AssetMeasures.MeasureView approve(@PathVariable UUID id) {
        return measures.approve(id);
    }

    @PostMapping("/measures/{id}/reject")
    public AssetMeasures.MeasureView reject(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return measures.reject(id, body.get("reason"));
    }

    @GetMapping("/class-policies")
    public List<AssetMeasures.PolicyView> policies() {
        return measures.policies();
    }

    @PostMapping("/class-policies")
    @ResponseStatus(HttpStatus.CREATED)
    public AssetMeasures.PolicyView proposePolicy(@RequestBody AssetMeasures.PolicyInput in) {
        return measures.proposePolicy(in);
    }

    @PostMapping("/class-policies/{id}/approve")
    public AssetMeasures.PolicyView approvePolicy(@PathVariable UUID id) {
        return measures.approvePolicy(id);
    }
}

/** Investment property under the cost model with its fair value and rental income (PAS 40 ¶75(f), ¶79(c)-(e)). */
@Component
class InvestmentPropertySchedule implements NoteSchedule {

    private final JdbcClient jdbc;

    InvestmentPropertySchedule(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PAS40_INVESTMENT_PROPERTY";
    }

    @Override
    public String title() {
        return "Investment property: carrying amount, fair value and rental income (PAS 40)";
    }

    @Override
    public String permission() {
        return AssetMeasures.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Property", "Cost", "Accumulated depreciation and impairment", "Carrying amount", "Fair value", "Fair value level and basis",
                "Rental income for the year");
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        var start = asOf.withDayOfYear(1);
        return jdbc.sql("""
                SELECT a.property_no, a.description, a.acquisition_cost, a.accumulated_depreciation + a.accumulated_impairment, a.fair_value, a.fair_value_level,
                       a.fair_value_basis, a.fair_value_on,
                       (SELECT COALESCE(SUM(l.monthly_rental * (DATEDIFF(MONTH,
                               CASE WHEN l.start_date > :s THEN l.start_date ELSE :s END,
                               CASE WHEN COALESCE(l.terminated_on, l.end_date) < :d THEN COALESCE(l.terminated_on, l.end_date) ELSE :d END) + 1)), 0)
                        FROM fa.lease l WHERE l.asset_id = a.id AND l.role = 'LESSOR' AND l.start_date <= :d AND COALESCE(l.terminated_on, l.end_date) >= :s)
                FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id
                WHERE c.kind = 'INVESTMENT_PROP' AND a.status NOT IN ('PENDING', 'REJECTED', 'DISPOSED') AND a.acquisition_date <= :d
                ORDER BY a.property_no""").param("s", start).param("d", asOf).query((rs, n) -> {
                    var cost = rs.getBigDecimal(3);
                    var acc = rs.getBigDecimal(4);
                    var fv = rs.getBigDecimal(5);
                    return List.of(rs.getString(1) + " " + rs.getString(2), DocumentFormat.amount(cost), DocumentFormat.amount(acc),
                            DocumentFormat.amount(cost.subtract(acc)), fv == null ? "Not yet determined" : DocumentFormat.amount(fv),
                            fv == null ? "" : "Level " + rs.getInt(6) + " as of " + rs.getObject(8, LocalDate.class) + ": " + rs.getString(7),
                            DocumentFormat.amount(rs.getBigDecimal(9)));
                }).list();
    }
}

/** Non-current assets held for sale (PFRS 5 ¶38, ¶41). */
@Component
class HeldForSaleSchedule implements NoteSchedule {

    private final JdbcClient jdbc;

    HeldForSaleSchedule(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PFRS5_HELD_FOR_SALE";
    }

    @Override
    public String title() {
        return "Non-current assets held for sale (PFRS 5)";
    }

    @Override
    public String permission() {
        return AssetMeasures.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Property", "Classified on", "Carrying amount when classified", "Impairment losses (PFRS 5)", "Carrying amount",
                "Facts and circumstances of the expected sale");
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        return jdbc.sql("""
                SELECT a.property_no, a.description, m.measure_date, m.carrying_amount, a.acquisition_cost - a.accumulated_depreciation - a.accumulated_impairment, m.basis
                FROM fa.asset a CROSS APPLY (SELECT TOP 1 x.measure_date, x.carrying_amount, x.basis FROM fa.asset_measure x
                                             WHERE x.asset_id = a.id AND x.kind = 'HFS_CLASSIFY' AND x.status = 'APPROVED' ORDER BY x.id DESC) m
                WHERE a.held_for_sale = 1 AND a.status <> 'DISPOSED' AND m.measure_date <= :d ORDER BY a.property_no""").param("d", asOf)
                .query((rs, n) -> List.of(rs.getString(1) + " " + rs.getString(2), rs.getObject(3, LocalDate.class).toString(),
                        DocumentFormat.amount(rs.getBigDecimal(4)), DocumentFormat.amount(rs.getBigDecimal(4).subtract(rs.getBigDecimal(5))),
                        DocumentFormat.amount(rs.getBigDecimal(5)), rs.getString(6))).list();
    }
}

/** Revaluations (PAS 16 ¶77) and borrowing costs capitalised (PAS 23 ¶26) in the year. */
@Component
class RevaluationAndBorrowingSchedule implements NoteSchedule {

    private final JdbcClient jdbc;

    RevaluationAndBorrowingSchedule(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PAS16_PAS23_MEASUREMENTS";
    }

    @Override
    public String title() {
        return "Revaluations of property and borrowing costs capitalised (PAS 16, PAS 23)";
    }

    @Override
    public String permission() {
        return AssetMeasures.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Property", "Date", "What", "Amount", "Revaluation surplus change", "Basis");
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        return jdbc.sql("""
                SELECT a.property_no, a.description, m.measure_date, m.kind, m.fair_value, m.amount, m.rate, m.surplus_change, m.basis, m.period_from, m.period_to
                FROM fa.asset_measure m JOIN fa.asset a ON a.id = m.asset_id
                WHERE m.kind IN ('REVALUATION', 'BORROWING_COST') AND m.status = 'APPROVED' AND m.measure_date BETWEEN :s AND :d ORDER BY m.measure_date, m.id""")
                .param("s", asOf.withDayOfYear(1)).param("d", asOf).query((rs, n) -> {
                    var reval = "REVALUATION".equals(rs.getString(4));
                    return List.of(rs.getString(1) + " " + rs.getString(2), rs.getObject(3, LocalDate.class).toString(),
                            reval ? "Revalued amount" : "Borrowing costs at " + rs.getBigDecimal(7).stripTrailingZeros().toPlainString() + "% a year, "
                                    + rs.getObject(10, LocalDate.class) + " to " + rs.getObject(11, LocalDate.class),
                            DocumentFormat.amount(reval ? rs.getBigDecimal(5) : rs.getBigDecimal(6)),
                            rs.getBigDecimal(8) == null ? "" : DocumentFormat.amount(rs.getBigDecimal(8)), rs.getString(9));
                }).list();
    }
}

/** The rentals still to be paid on leases measured under PFRS 16, for the maturity analysis of financial liabilities. */
@Component
class LeaseMaturities implements MaturityProfile {

    private final JdbcClient jdbc;

    LeaseMaturities(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Flow> flows(LocalDate asOf) {
        var out = new ArrayList<Flow>();
        jdbc.sql("""
                SELECT l.contract_no, m.commencement, m.term_months, m.monthly_payment FROM fa.lease_measurement m JOIN fa.lease l ON l.id = m.lease_id
                WHERE m.status = 'APPROVED' AND l.status = 'ACTIVE'""").query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, LocalDate.class),
                rs.getInt(3), rs.getBigDecimal(4)}).list().forEach(r -> {
                    var start = (LocalDate) r[1];
                    for (int i = 0; i < (int) r[2]; i++) {
                        var due = start.plusMonths(i + 1L).minusDays(1);
                        if (due.isAfter(asOf)) {
                            out.add(new Flow(false, "Lease liabilities", due, ((BigDecimal) r[3]).setScale(2, RoundingMode.HALF_UP)));
                        }
                    }
                });
        return out;
    }
}
