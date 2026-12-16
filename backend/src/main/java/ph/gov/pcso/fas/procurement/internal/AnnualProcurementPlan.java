package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The annual procurement plan (APP) and the comparative schedule of actual procurement against it (TOR 21.3). The APP
 * is uploaded per year, fund and office (item, estimated cost, quantity, mode and schedule) and approved by the budget
 * approver. Actual procurement is what approved purchase orders dated in the year order, matched to the plan by fund,
 * the office charged and the item code; ordered items not in the plan are listed as unplanned. Each item is compared in
 * its latest amendment. The PPMP and APP forms themselves (TOR 24.2.13, 24.3) are {@link ProcurementPlanForms}.
 */
@Service
class AnnualProcurementPlan {

    static final String MANAGE = "proc:app:manage";
    private static final List<String> ORDERED = List.of("APPROVED", "PARTIALLY_SERVED", "SERVED");

    private final JdbcClient jdbc;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;

    AnnualProcurementPlan(JdbcClient jdbc, OrgDirectory org, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.org = org;
        this.access = access;
        this.clock = clock;
    }

    record Row(String fundCode, String orgUnitCode, String itemCode, String description, String mode, String schedule, BigDecimal plannedQuantity,
            BigDecimal plannedCost, BigDecimal orderedQuantity, BigDecimal orderedAmount, int orders, BigDecimal variance, BigDecimal usedPercent,
            String status) {
    }

    record Comparison(int yearNo, String fundCode, List<Row> planned, List<Row> unplanned, BigDecimal plannedCost, BigDecimal orderedAgainstPlan,
            BigDecimal orderedUnplanned) {
    }

    @Transactional(readOnly = true)
    public Comparison compare(int yearNo, String fundCode) {
        var visible = access.scopeOf(Proc.READ);
        if (visible.isEmpty()) {
            visible = access.requireAny("bud:budget:read");
        }
        // rows of the offices charged that the user may see (Inc 166)
        var fo = OfficeFilter.of(visible, "prl.org_unit_id", "po.fund_code", "so");
        var fp = OfficeFilter.of(visible, "org_unit_id", "fund_code", "sp");
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var units = new HashMap<Long, String>();
        java.util.function.Function<Long, String> unit = id -> units.computeIfAbsent(id, u -> org.unit(u).map(OrgDirectory.UnitRef::code).orElse("?"));
        // ordered per fund, office charged and item: [quantity, amount, orders]
        var ordered = new HashMap<String, Object[]>();
        jdbc.sql("""
                SELECT po.fund_code, prl.org_unit_id, COALESCE(prl.item_code, 'ACCOUNT:' + prl.account_code), MIN(pol.description), MIN(pol.unit),
                    SUM(pol.quantity), SUM(pol.amount), COUNT(DISTINCT po.id)
                FROM procurement.po_line pol JOIN procurement.purchase_order po ON po.id = pol.po_id JOIN procurement.pr_line prl ON prl.id = pol.pr_line_id
                WHERE YEAR(po.po_date) = :y AND po.status IN (:st) AND (:fund IS NULL OR po.fund_code = :fund) AND\s""" + fo.sql()
                + " GROUP BY po.fund_code, prl.org_unit_id, COALESCE(prl.item_code, 'ACCOUNT:' + prl.account_code)").param("y", yearNo).param("st", ORDERED)
                .param("fund", fund).params(fo.params()).query((rs, n) -> {
                    ordered.put(rs.getString(1) + "|" + rs.getLong(2) + "|" + rs.getString(3), new Object[] {rs.getString(1), rs.getLong(2), rs.getString(3),
                            rs.getString(4), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getInt(8)});
                    return 1;
                }).list();
        var planned = new ArrayList<Row>();
        var matched = new HashSet<String>();
        jdbc.sql("""
                SELECT fund_code, org_unit_id, item_code, description, mode, schedule, quantity, estimated_cost FROM procurement.app_item a
                WHERE year_no = :y AND (:fund IS NULL OR fund_code = :fund) AND revision_no = (SELECT MAX(b.revision_no) FROM procurement.app_item b
                    WHERE b.year_no = a.year_no AND b.fund_code = a.fund_code AND b.org_unit_id = a.org_unit_id AND b.item_code = a.item_code) AND\s""" + fp.sql()).param("y", yearNo).param("fund", fund)
                .params(fp.params()).query((rs, n) -> {
                    var key = rs.getString(1) + "|" + rs.getLong(2) + "|" + rs.getString(3);
                    var o = ordered.get(key);
                    matched.add(key);
                    var cost = rs.getBigDecimal(8);
                    var amount = o == null ? BigDecimal.ZERO : (BigDecimal) o[5];
                    planned.add(new Row(rs.getString(1), unit.apply(rs.getLong(2)), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                            rs.getBigDecimal(7) == null ? null : rs.getBigDecimal(7).stripTrailingZeros(), s(cost),
                            o == null ? BigDecimal.ZERO : ((BigDecimal) o[4]).stripTrailingZeros(), s(amount), o == null ? 0 : (int) o[6],
                            s(amount.subtract(cost)), cost.signum() == 0 ? null : amount.multiply(BigDecimal.valueOf(100)).divide(cost, 2, RoundingMode.HALF_UP),
                            o == null ? "NOT_YET_PROCURED" : amount.compareTo(cost) > 0 ? "OVER_PLAN" : "WITHIN_PLAN"));
                    return 1;
                }).list();
        var unplanned = ordered.entrySet().stream().filter(e -> !matched.contains(e.getKey())).map(e -> {
            var o = e.getValue();
            return new Row((String) o[0], unit.apply((Long) o[1]), (String) o[2], (String) o[3], null, null, null, null,
                    ((BigDecimal) o[4]).stripTrailingZeros(), s((BigDecimal) o[5]), (int) o[6], s((BigDecimal) o[5]), null, "NOT_IN_PLAN");
        }).sorted(Comparator.comparing(Row::fundCode).thenComparing(Row::orgUnitCode).thenComparing(Row::itemCode)).toList();
        planned.sort(Comparator.comparing(Row::fundCode).thenComparing(Row::orgUnitCode).thenComparing(Row::itemCode));
        return new Comparison(yearNo, fund, planned, unplanned, s(planned.stream().map(Row::plannedCost).reduce(BigDecimal.ZERO, BigDecimal::add)),
                s(planned.stream().map(Row::orderedAmount).reduce(BigDecimal.ZERO, BigDecimal::add)),
                s(unplanned.stream().map(Row::orderedAmount).reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    // --- the upload (approved through IMPORT_APP_ITEMS) ---

    Optional<Long> unitId(String code, int year) {
        return org.unitByCodeOn(code == null ? "" : code.trim(), LocalDate.of(year, 12, 31)).map(OrgDirectory.UnitRef::id);
    }

    boolean exists(int year, String fund, long unitId, String item) {
        return jdbc.sql("SELECT COUNT(*) FROM procurement.app_item WHERE year_no = :y AND fund_code = :f AND org_unit_id = :u AND item_code = :i")
                .param("y", year).param("f", fund).param("u", unitId).param("i", item).query(Long.class).single() > 0;
    }

    /** The latest revision of a planned item, if it is in the plan. */
    Optional<Integer> latestRevision(int year, String fund, long unitId, String item) {
        return jdbc.sql("SELECT MAX(revision_no) FROM procurement.app_item WHERE year_no = :y AND fund_code = :f AND org_unit_id = :u AND item_code = :i")
                .param("y", year).param("f", fund).param("u", unitId).param("i", item).query(Integer.class).list().stream()
                .filter(java.util.Objects::nonNull).findFirst();
    }

    /** Whether an amendment with exactly these values was already committed (the same file uploaded twice). */
    boolean amendmentExists(int year, String fund, long unitId, String item, BigDecimal cost, String description) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM procurement.app_item WHERE year_no = :y AND fund_code = :f AND org_unit_id = :u AND item_code = :i
                    AND plan_kind = 'AMENDMENT' AND estimated_cost = :c AND description = :d""").param("y", year).param("f", fund).param("u", unitId)
                .param("i", item).param("c", cost).param("d", description).query(Long.class).single() > 0;
    }

    boolean fundIsActive(String fund) {
        return org.fundIsActive(fund);
    }

    /** Whether the uploader may plan for this office and fund (Inc 166). */
    boolean mayPlan(long unitId, String fund) {
        return access.can(MANAGE, AccessGuard.Scope.of(unitId, fund));
    }

    /** One plan row; an amendment takes the item's next revision number, other rows revision 0. */
    void insert(Map<String, String> r, long unitId, String jobId) {
        var year = Integer.parseInt(r.get("year"));
        var fund = r.get("fund_code").trim().toUpperCase(Locale.ROOT);
        var kind = planKind(r);
        var revision = kind.equals("AMENDMENT") ? latestRevision(year, fund, unitId, r.get("item_code").trim()).orElse(-1) + 1 : 0;
        jdbc.sql("""
                INSERT INTO procurement.app_item (year_no, fund_code, org_unit_id, item_code, description, account_code, unit, quantity, estimated_cost,
                    mode, schedule, import_job_id, created_at, revision_no, plan_kind, pap_code, project_type, expense_class, early_procurement,
                    pre_proc_conference, proc_start, proc_end, delivery_period, posting_schedule, bid_opening_schedule, award_schedule, contract_schedule,
                    supporting_docs, remarks)
                VALUES (:y, :f, :u, :i, :d, :a, :unit, :q, :c, :m, :s, :job, :at, :rev, :kind, :pap, :type, :class, :early, :ppc, :ps, :pe, :dp, :post,
                    :open, :award, :contract, :docs, :remarks)""").param("y", year)
                .param("rev", revision).param("kind", kind).param("pap", blank(r.get("pap_code"))).param("type", upper(r.get("project_type")))
                .param("class", upper(r.get("expense_class"))).param("early", yesNo(r.get("early_procurement")))
                .param("ppc", yesNo(r.get("pre_procurement_conference"))).param("ps", blank(r.get("procurement_start")))
                .param("pe", blank(r.get("procurement_end"))).param("dp", blank(r.get("delivery_period"))).param("post", blank(r.get("posting_schedule")))
                .param("open", blank(r.get("bid_opening_schedule"))).param("award", blank(r.get("award_schedule")))
                .param("contract", blank(r.get("contract_schedule"))).param("docs", blank(r.get("supporting_documents"))).param("remarks", blank(r.get("remarks")))
                .param("f", r.get("fund_code").trim().toUpperCase(Locale.ROOT)).param("u", unitId).param("i", r.get("item_code").trim())
                .param("d", r.get("description").trim()).param("a", blank(r.get("account_code"))).param("unit", blank(r.get("unit")))
                .param("q", blank(r.get("quantity")) == null ? null : new BigDecimal(r.get("quantity"))).param("c", new BigDecimal(r.get("estimated_cost")))
                .param("m", blank(r.get("mode"))).param("s", blank(r.get("schedule"))).param("job", UUID.fromString(jobId))
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    /** ORIGINAL when blank. */
    static String planKind(Map<String, String> r) {
        var k = upper(r.get("plan_kind"));
        return k == null ? "ORIGINAL" : k;
    }

    /** Yes/No, Y/N, true/false or 1/0; null when blank, and when not one of these (the upload's validation refuses it). */
    static Boolean yesNo(String s) {
        var v = upper(s);
        if (v == null) {
            return null;
        }
        return switch (v) {
            case "Y", "YES", "TRUE", "1" -> true;
            case "N", "NO", "FALSE", "0" -> false;
            default -> null;
        };
    }

    private static BigDecimal s(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}

/** Upload of the annual procurement plan: one row per year, fund, office and item. */
@Component
class AppItemImport implements ImportType {

    private ph.gov.pcso.fas.accounting.ChartApi chartNames;
    private ph.gov.pcso.fas.organization.OrgDirectory orgNames;

    @org.springframework.beans.factory.annotation.Autowired
    void setNameSources(ph.gov.pcso.fas.accounting.ChartApi chartNames, ph.gov.pcso.fas.organization.OrgDirectory orgNames) {
        this.chartNames = chartNames;
        this.orgNames = orgNames;
    }

    /** The names beside the codes in the preview (TOR 2.1.10). */
    @Override
    public List<Map<String, String>> describe(List<Map<String, String>> rows) {
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Manila"));
        var accounts = new java.util.HashMap<String, String>();
        var offices = new java.util.HashMap<String, String>();
        return ImportType.describeColumns(rows, Map.of("account_code", v -> accounts.computeIfAbsent(v.toUpperCase(java.util.Locale.ROOT), c -> chartNames.account(c, today).map(ph.gov.pcso.fas.accounting.ChartApi.AccountRef::name).orElse("")),
                "org_unit_code", v -> offices.computeIfAbsent(v, c -> orgNames.unitByCodeOn(c, today).map(ph.gov.pcso.fas.organization.OrgDirectory.UnitRef::name).orElse(""))));
    }

    private final AnnualProcurementPlan app;
    private final JdbcClient jdbc;

    AppItemImport(AnnualProcurementPlan app, JdbcClient jdbc) {
        this.app = app;
        this.jdbc = jdbc;
    }

    /** What the upload wrote, read back after commit (TOR 1.19). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(estimated_cost), 0) FROM procurement.app_item WHERE import_job_id = :j").param("j", java.util.UUID.fromString(jobId)).query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public String code() {
        return "APP_ITEMS";
    }

    @Override
    public String name() {
        return "Annual procurement plan";
    }

    @Override
    public String requiredPermission() {
        return AnnualProcurementPlan.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("year", true, ColumnType.INTEGER, 4, "Fiscal year"),
                new Column("fund_code", true, ColumnType.CODE, 30, "Fund, e.g. OPERATING"),
                new Column("org_unit_code", true, ColumnType.CODE, 30, "Office"),
                new Column("item_code", true, ColumnType.CODE, 50, "Item code (as on purchase requests)"),
                new Column("description", true, ColumnType.TEXT, 500, "Item or project"),
                new Column("account_code", false, ColumnType.TEXT, 50, "Account charged"),
                new Column("unit", false, ColumnType.TEXT, 30, "Unit of measure"),
                new Column("quantity", false, ColumnType.DECIMAL, 20, "Planned quantity"),
                new Column("estimated_cost", true, ColumnType.DECIMAL, 20, "Estimated cost (PHP)"),
                new Column("mode", false, ColumnType.TEXT, 100, "Mode of procurement"),
                new Column("schedule", false, ColumnType.TEXT, 50, "Schedule, e.g. Q2"),
                // the GPPB PPMP and APP columns (Increment 180); all optional, so earlier files stay valid
                new Column("plan_kind", false, ColumnType.CODE, 20, "ORIGINAL (blank), SUPPLEMENTAL (a new item later in the year) or AMENDMENT (a change to a planned item)"),
                new Column("pap_code", false, ColumnType.TEXT, 50, "Program, activity or project code (APP column Code (PAP))"),
                new Column("project_type", false, ColumnType.CODE, 20, "GOODS (blank), INFRASTRUCTURE or CONSULTING"),
                new Column("expense_class", false, ColumnType.CODE, 10, "MOOE or CO; from the account charged when blank"),
                new Column("early_procurement", false, ColumnType.TEXT, 5, "Early procurement activity, Yes or No"),
                new Column("pre_procurement_conference", false, ColumnType.TEXT, 5, "Pre-procurement conference, Yes or No; by the value and mode when blank"),
                new Column("procurement_start", false, ColumnType.TEXT, 30, "Start of the procurement activity, e.g. 2027-02"),
                new Column("procurement_end", false, ColumnType.TEXT, 30, "End of the procurement activity"),
                new Column("delivery_period", false, ColumnType.TEXT, 50, "Expected delivery or implementation period"),
                new Column("posting_schedule", false, ColumnType.TEXT, 30, "Advertisement or posting of the invitation"),
                new Column("bid_opening_schedule", false, ColumnType.TEXT, 30, "Submission and opening of bids"),
                new Column("award_schedule", false, ColumnType.TEXT, 30, "Notice of award"),
                new Column("contract_schedule", false, ColumnType.TEXT, 30, "Contract signing"),
                new Column("supporting_documents", false, ColumnType.TEXT, 500, "Supporting documents attached"),
                new Column("remarks", false, ColumnType.TEXT, 500, "Remarks; for an amendment, what changed and why"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        var year = Integer.parseInt(row.get("year"));
        if (year < 2000 || year > 2200) {
            errors.add("year is out of range");
        }
        if (!app.fundIsActive(row.get("fund_code").trim().toUpperCase(Locale.ROOT))) {
            errors.add("Unknown or inactive fund " + row.get("fund_code"));
        }
        var unitId = app.unitId(row.get("org_unit_code"), year);
        if (unitId.isEmpty()) {
            errors.add("Office " + row.get("org_unit_code") + " does not exist in FY " + year);
        } else if (!app.mayPlan(unitId.get(), row.get("fund_code").trim().toUpperCase(Locale.ROOT))) {
            errors.add("Office " + row.get("org_unit_code") + " is outside your access");
        }
        var cost = new BigDecimal(row.get("estimated_cost"));
        if (cost.signum() < 0 || cost.stripTrailingZeros().scale() > 2) {
            errors.add("estimated_cost is an amount in centavos, not negative");
        }
        var q = row.get("quantity");
        if (q != null && !q.isBlank() && new BigDecimal(q).signum() <= 0) {
            errors.add("quantity must be positive");
        }
        var kind = AnnualProcurementPlan.planKind(row);
        if (!List.of("ORIGINAL", "SUPPLEMENTAL", "AMENDMENT").contains(kind)) {
            errors.add("plan_kind must be ORIGINAL, SUPPLEMENTAL or AMENDMENT");
        } else if (kind.equals("AMENDMENT") && unitId.isPresent() && app.latestRevision(year, row.get("fund_code").trim().toUpperCase(Locale.ROOT),
                unitId.get(), row.get("item_code").trim()).isEmpty()) {
            errors.add("Item " + row.get("item_code").trim() + " is not in the plan yet: an AMENDMENT changes a planned item; add a new item as SUPPLEMENTAL");
        }
        var type = AnnualProcurementPlan.upper(row.get("project_type"));
        if (type != null && !List.of("GOODS", "INFRASTRUCTURE", "CONSULTING").contains(type)) {
            errors.add("project_type must be GOODS, INFRASTRUCTURE or CONSULTING");
        }
        var cls = AnnualProcurementPlan.upper(row.get("expense_class"));
        if (cls != null && !List.of("MOOE", "CO").contains(cls)) {
            errors.add("expense_class must be MOOE or CO");
        }
        for (var c : List.of("early_procurement", "pre_procurement_conference")) {
            var v = row.get(c);
            if (v != null && !v.isBlank() && AnnualProcurementPlan.yesNo(v) == null) {
                errors.add(c + " must be Yes or No");
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        var key = row.get("year") + "|" + row.get("fund_code").trim().toUpperCase(Locale.ROOT) + "|" + row.get("org_unit_code").trim() + "|"
                + row.get("item_code").trim();
        // an amendment is a new revision of a planned item: one per item per file, matched against earlier amendments by its values
        return AnnualProcurementPlan.planKind(row).equals("AMENDMENT")
                ? key + "|AMENDMENT|" + new BigDecimal(row.get("estimated_cost").trim()).toPlainString() + "|" + row.get("description").trim()
                : key;
    }

    @Override
    public boolean alreadyCommitted(String key) {
        var p = key.split("\\|", 7);
        var year = Integer.parseInt(p[0]);
        if (p.length > 4 && p[4].equals("AMENDMENT")) {
            return app.unitId(p[2], year).map(u -> app.amendmentExists(year, p[1], u, p[3], new BigDecimal(p[5]), p[6])).orElse(false);
        }
        return app.unitId(p[2], year).map(u -> app.exists(year, p[1], u, p[3])).orElse(false);
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("estimated_cost");
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var row : rows) {
            var year = Integer.parseInt(row.get("year"));
            var unit = app.unitId(row.get("org_unit_code"), year).orElseThrow(() -> new IllegalStateException("Office no longer exists"));
            app.insert(row, unit, ctx.jobId());
        }
    }
}

/** The comparative schedule of actual procurement against the APP (TOR 21.3). */
@RestController
@RequestMapping("/api/v1/procurement/app")
class AnnualProcurementPlanController {

    private final AnnualProcurementPlan app;

    AnnualProcurementPlanController(AnnualProcurementPlan app) {
        this.app = app;
    }

    @GetMapping("/comparison")
    public AnnualProcurementPlan.Comparison compare(@RequestParam int year, @RequestParam(required = false) String fund) {
        return app.compare(year, fund);
    }
}
