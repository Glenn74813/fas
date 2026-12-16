package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The Project Procurement Management Plan (PPMP) of each end-user office and fund, and the Annual Procurement Plan (APP)
 * that consolidates them for PCSO (TOR 24.2.13, 24.3), as of a given date: the plan rows uploaded and approved
 * ({@code APP_ITEMS}) on or before that date, each item in its latest amendment by then, with supplemental items added
 * during the year.
 *
 * <p>The columns follow the GPPB PPMP and APP forms under RA 12009 (New Government Procurement Act, 2024) and its 2025 IRR,
 * as far as FAS could determine them; the layout is a placeholder, labelled "{@value #LAYOUT}", printed through the
 * document templates ({@code PROC_PPMP}, {@code PROC_APP}) so PCSO's approved GPPB template replaces it with no code change
 * (TOR 1.22). Values the upload leaves blank are filled by placeholder rules: project type Goods; MOOE unless the account
 * charged is an asset account (code starting with 1, capital outlay); start and end of the activity from the schedule;
 * pre-procurement conference Yes for competitive bidding above PHP 2,000,000 for goods, 5,000,000 for infrastructure and
 * 1,000,000 for consulting (the thresholds of the 2016 IRR of RA 9184, Sec. 20.1, kept until PCSO sets its own);
 * the plan is INDICATIVE before 1 January of its year (prepared on the budget proposal) and FINAL from then on.
 */
@Service
class ProcurementPlanForms {

    static final String LAYOUT = "GPPB PPMP and APP forms (demo) — replace with the approved GPPB template";

    private static final BigDecimal GOODS_CONFERENCE = new BigDecimal("2000000");
    private static final BigDecimal INFRA_CONFERENCE = new BigDecimal("5000000");
    private static final BigDecimal CONSULTING_CONFERENCE = new BigDecimal("1000000");

    private final JdbcClient jdbc;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;

    ProcurementPlanForms(JdbcClient jdbc, OrgDirectory org, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.org = org;
        this.access = access;
        this.clock = clock;
    }

    /** One planned procurement project, with the columns of both forms. */
    record PlanRow(String fundCode, String fundName, String officeCode, String officeName, String papCode, String itemCode, String project,
            String projectType, String quantitySize, String mode, boolean preProcurementConference, String procurementStart, String procurementEnd,
            String deliveryPeriod, boolean earlyProcurement, String postingSchedule, String bidOpeningSchedule, String awardSchedule,
            String contractSchedule, String expenseClass, BigDecimal estimatedBudget, BigDecimal mooe, BigDecimal co, String supportingDocuments,
            String remarks, String planKind, int revisionNo, LocalDate approvedOn) {
    }

    /** The PPMP of one office and fund. */
    record Ppmp(String officeCode, String officeName, String fundCode, String fundName, List<PlanRow> rows, BigDecimal total) {
    }

    /** All PPMPs as of the date (one per office and fund the reader may see). */
    record PpmpReport(int yearNo, LocalDate asOf, String status, String layout, List<Ppmp> plans, BigDecimal total, int amendments,
            int supplementals) {
    }

    /** The APP's total per fund. */
    record FundTotal(String fundCode, String fundName, BigDecimal total, BigDecimal mooe, BigDecimal co) {
    }

    /** The consolidated APP as of the date. */
    record AppReport(int yearNo, LocalDate asOf, String status, String layout, List<PlanRow> rows, List<FundTotal> funds, BigDecimal total,
            BigDecimal mooe, BigDecimal co, int amendments, int supplementals) {
    }

    @Transactional(readOnly = true)
    public PpmpReport ppmp(int yearNo, LocalDate asOf, String officeCode, String fundCode) {
        var on = asOf == null ? clock.today() : asOf;
        var rows = rows(yearNo, on, officeCode, fundCode);
        var groups = new LinkedHashMap<String, List<PlanRow>>();
        rows.stream().sorted(Comparator.comparing(PlanRow::officeName).thenComparing(PlanRow::fundCode).thenComparing(PlanRow::itemCode))
                .forEach(r -> groups.computeIfAbsent(r.officeCode() + "|" + r.fundCode(), k -> new ArrayList<>()).add(r));
        var plans = groups.values().stream().map(g -> new Ppmp(g.get(0).officeCode(), g.get(0).officeName(), g.get(0).fundCode(), g.get(0).fundName(),
                List.copyOf(g), sum(g.stream().map(PlanRow::estimatedBudget).toList()))).toList();
        return new PpmpReport(yearNo, on, status(yearNo, on), LAYOUT, plans, sum(rows.stream().map(PlanRow::estimatedBudget).toList()),
                count(rows, "AMENDMENT"), count(rows, "SUPPLEMENTAL"));
    }

    @Transactional(readOnly = true)
    public AppReport app(int yearNo, LocalDate asOf, String officeCode, String fundCode) {
        var on = asOf == null ? clock.today() : asOf;
        var rows = new ArrayList<>(rows(yearNo, on, officeCode, fundCode));
        rows.sort(Comparator.comparing(PlanRow::fundCode).thenComparing(r -> r.papCode() == null ? "" : r.papCode()).thenComparing(PlanRow::officeName)
                .thenComparing(PlanRow::itemCode));
        var funds = new LinkedHashMap<String, List<PlanRow>>();
        rows.forEach(r -> funds.computeIfAbsent(r.fundCode(), k -> new ArrayList<>()).add(r));
        var totals = funds.values().stream().map(g -> new FundTotal(g.get(0).fundCode(), g.get(0).fundName(), sum(g.stream().map(PlanRow::estimatedBudget).toList()),
                sum(g.stream().map(PlanRow::mooe).toList()), sum(g.stream().map(PlanRow::co).toList()))).toList();
        return new AppReport(yearNo, on, status(yearNo, on), LAYOUT, List.copyOf(rows), totals, sum(rows.stream().map(PlanRow::estimatedBudget).toList()),
                sum(rows.stream().map(PlanRow::mooe).toList()), sum(rows.stream().map(PlanRow::co).toList()), count(rows, "AMENDMENT"),
                count(rows, "SUPPLEMENTAL"));
    }

    /** INDICATIVE before the plan's year starts (prepared on the budget proposal), FINAL from 1 January (on the enacted budget). */
    static String status(int yearNo, LocalDate asOf) {
        return asOf.isBefore(LocalDate.of(yearNo, 1, 1)) ? "INDICATIVE" : "FINAL";
    }

    private static int count(List<PlanRow> rows, String kind) {
        return (int) rows.stream().filter(r -> r.planKind().equals(kind)).count();
    }

    /** Who may read the plan: procurement readers, else budget readers, each limited to the offices and funds of their grants (Inc 166). */
    private DataScope visible() {
        var visible = access.scopeOf(Proc.READ);
        return visible.isEmpty() ? access.requireAny("bud:budget:read") : visible;
    }

    /** The plan rows in force at the end of {@code asOf}: each item's latest revision approved by then. */
    List<PlanRow> rows(int yearNo, LocalDate asOf, String officeCode, String fundCode) {
        var f = OfficeFilter.of(visible(), "a.org_unit_id", "a.fund_code", "pf");
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        Long unit = null;
        if (officeCode != null && !officeCode.isBlank()) {
            unit = org.unitByCodeOn(officeCode.trim(), asOf).or(() -> org.unitByCodeOn(officeCode.trim(), LocalDate.of(yearNo, 12, 31)))
                    .map(OrgDirectory.UnitRef::id).orElseThrow(() -> new Errors.NotFound("Office " + officeCode));
        }
        var cut = LocalDateTime.ofInstant(asOf.plusDays(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant(), ZoneOffset.UTC);
        var units = new HashMap<Long, OrgDirectory.UnitRef>();
        return jdbc.sql("""
                SELECT a.fund_code, fd.name, a.org_unit_id, a.pap_code, a.item_code, a.description, a.project_type, a.quantity, a.unit, a.mode,
                    a.pre_proc_conference, a.proc_start, a.proc_end, a.delivery_period, a.early_procurement, a.posting_schedule, a.bid_opening_schedule,
                    a.award_schedule, a.contract_schedule, a.expense_class, a.account_code, a.estimated_cost, a.supporting_docs, a.remarks, a.plan_kind,
                    a.revision_no, a.created_at, a.schedule
                FROM procurement.app_item a JOIN org.fund fd ON fd.code = a.fund_code
                WHERE a.year_no = :y AND a.created_at < :cut AND (:fund IS NULL OR a.fund_code = :fund) AND (:unit IS NULL OR a.org_unit_id = :unit)
                  AND a.revision_no = (SELECT MAX(b.revision_no) FROM procurement.app_item b WHERE b.year_no = a.year_no AND b.fund_code = a.fund_code
                      AND b.org_unit_id = a.org_unit_id AND b.item_code = a.item_code AND b.created_at < :cut)
                  AND\s""" + f.sql()).param("y", yearNo).param("cut", cut).param("fund", fund).param("unit", unit).params(f.params()).query((rs, n) -> {
                    var u = units.computeIfAbsent(rs.getLong(3), id -> org.unit(id).orElse(new OrgDirectory.UnitRef(id, null, "?", "?")));
                    var type = rs.getString(7) == null ? "GOODS" : rs.getString(7);
                    var cost = rs.getBigDecimal(22).setScale(2, RoundingMode.HALF_UP);
                    var account = rs.getString(21);
                    var expenseClass = rs.getString(20) != null ? rs.getString(20) : account != null && account.trim().startsWith("1") ? "CO" : "MOOE";
                    var mode = rs.getString(10);
                    var schedule = rs.getString(28);
                    var quantity = rs.getBigDecimal(8);
                    var qty = quantity == null ? "1 lot" : quantity.stripTrailingZeros().toPlainString() + (rs.getString(9) == null ? "" : " " + rs.getString(9));
                    var conference = rs.getObject(11) != null ? rs.getBoolean(11) : conferenceRule(type, mode, cost);
                    var start = or(rs.getString(12), schedule);
                    var end = or(rs.getString(13), schedule);
                    return new PlanRow(rs.getString(1), rs.getString(2), u.code(), u.name(), rs.getString(4), rs.getString(5), rs.getString(6), type, qty, mode,
                            conference, start, end, rs.getString(14), rs.getObject(15) != null && rs.getBoolean(15), or(rs.getString(16), start),
                            rs.getString(17), rs.getString(18), or(rs.getString(19), end), expenseClass, cost, expenseClass.equals("MOOE") ? cost : zero(),
                            expenseClass.equals("CO") ? cost : zero(), rs.getString(23), rs.getString(24), rs.getString(25), rs.getInt(26),
                            rs.getTimestamp(27).toLocalDateTime().atOffset(ZoneOffset.UTC).atZoneSameInstant(BusinessClock.BUSINESS_ZONE).toLocalDate());
                }).list();
    }

    /** Placeholder: a pre-procurement conference for competitive bidding above the 2016 IRR of RA 9184 Sec. 20.1 thresholds. */
    static boolean conferenceRule(String type, String mode, BigDecimal cost) {
        if (mode == null || !mode.toLowerCase(Locale.ROOT).contains("bidding")) {
            return false;
        }
        var limit = switch (type) {
            case "INFRASTRUCTURE" -> INFRA_CONFERENCE;
            case "CONSULTING" -> CONSULTING_CONFERENCE;
            default -> GOODS_CONFERENCE;
        };
        return cost.compareTo(limit) > 0;
    }

    private static String or(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v;
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }
}

/** The PPMP and APP as of a date (TOR 24.2.13, 24.3). */
@RestController
@RequestMapping("/api/v1/procurement/app")
class ProcurementPlanFormsController {

    private final ProcurementPlanForms forms;

    ProcurementPlanFormsController(ProcurementPlanForms forms) {
        this.forms = forms;
    }

    @GetMapping("/ppmp")
    public ProcurementPlanForms.PpmpReport ppmp(@RequestParam int year, @RequestParam(required = false) LocalDate asOf,
            @RequestParam(required = false) String office, @RequestParam(required = false) String fund) {
        return forms.ppmp(year, asOf, office, fund);
    }

    @GetMapping("/plan")
    public ProcurementPlanForms.AppReport app(@RequestParam int year, @RequestParam(required = false) LocalDate asOf,
            @RequestParam(required = false) String office, @RequestParam(required = false) String fund) {
        return forms.app(year, asOf, office, fund);
    }
}
