package localportal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ph.gov.pcso.fas.accounting.internal.AccountingDemoSupport;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.budget.internal.BudgetDemoSupport;
import ph.gov.pcso.fas.budget.internal.BudgetDemoSupport.Line;
import ph.gov.pcso.fas.financialreporting.internal.ReportingDemoSupport;
import ph.gov.pcso.fas.identity.internal.IdentityDemoSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.notifications.internal.NotificationsDemoSupport;
import ph.gov.pcso.fas.operations.internal.OperationsDemoSupport;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.ErrorRecorder;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowDemoSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo records for: Accounting, budget, reports, administration and the overview pages (approvals and alerts of the
 * all-roles account). Documents are prepared by the demo users of each role and approved by another; a share of them
 * is left waiting for approval, so the all-roles account (which prepares none of them) has them in its Approvals. All
 * names, amounts and references are synthetic. Records stay clear of what the browser tests check: no cash postings,
 * nothing on the head office's rent account or the MOOE budget accounts, no second RENT, IT-SVC or JPY row, and no
 * error coded DEMO_ERROR.
 */
final class AccountingAdminDemo implements DemoArea {

    private static final Logger log = LoggerFactory.getLogger(AccountingAdminDemo.class);

    /** Accrued expenses are credited here (never cash, so the cash flow and bank figures stay as the tests expect). */
    private static final String ACCRUED = "29999990";

    private DemoContext d;
    private long ben, carla, ella, fe, ana, sid, all;
    private final Map<String, UUID> units = new HashMap<>();
    private final List<UUID> postedJournals = new ArrayList<>();

    @Override
    public void load(DemoContext demo) {
        this.d = demo;
        ben = d.user("Ben Accountant");
        carla = d.user("Carla Chief Accountant");
        ella = d.user("Ella Budget Officer");
        fe = d.user("Fe Budget Approver");
        ana = d.user("Ana Administrator");
        sid = d.user("Sid System Admin");
        all = d.user(DemoContext.ALL_ROLES_USER);
        loadOrgUnits();
        loadJournals();
        loadRecurringJournals();
        loadCostAllocation();
        loadForeignCurrency();
        loadBudget();
        loadReports();
        loadDelegations();
        loadApiClients();
        loadOperations();
        loadValidationRules();
        loadAlerts();
        loadPeriods();
        log.info("Approvals open for {}: {}", DemoContext.ALL_ROLES_USER, new WorkflowDemoSupport(d.ctx()).tasksOf(all));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.ofEntries(Map.entry("acct.journal", 60), Map.entry("acct.recurring_journal", 10), Map.entry("acct.allocation_rule", 10),
                Map.entry("acct.allocation_run", 10), Map.entry("acct.currency", 7), Map.entry("acct.exchange_rate", 12),
                Map.entry("bud.budget_proposal", 10), Map.entry("bud.budget_amendment", 10), Map.entry("bud.budget_override", 10),
                Map.entry("bud.budget_line", 10), Map.entry("rpt.adhoc_report", 10), Map.entry("org.org_unit", 14), Map.entry("wf.delegation", 10),
                Map.entry("iam.api_key", 7), Map.entry("ops.error_log", 10), Map.entry("ops.legal_hold", 5), Map.entry("ntf.alert_subscription", 12));
    }

    // --- dates ---

    private LocalDate yearStart() {
        return d.today().withDayOfYear(1);
    }

    /** {@code n} days before today, but not before the first day of the year. */
    private LocalDate daysAgo(int n) {
        var date = d.today().minusDays(n);
        return date.isBefore(yearStart()) ? yearStart() : date;
    }

    /** Two consecutive, finished periods of this year for the allocation runs: the two months before this one (or the year so far, halved). */
    private List<LocalDate[]> allocationPeriods() {
        var today = d.today();
        if (today.getMonthValue() >= 3) {
            var m2 = today.withDayOfMonth(1).minusMonths(2);
            var m1 = today.withDayOfMonth(1).minusMonths(1);
            return List.of(new LocalDate[] {m2, m1.minusDays(1)}, new LocalDate[] {m1, today.withDayOfMonth(1).minusDays(1)});
        }
        var mid = yearStart().plusDays((today.getDayOfYear() - 1) / 2);
        return List.of(new LocalDate[] {yearStart(), mid.minusDays(1)}, new LocalDate[] {mid, today.minusDays(1)});
    }

    private UUID unit(String code) {
        return units.computeIfAbsent(code, c -> d.bean(OrgDirectory.class).unitByCodeOn(c, d.today()).orElseThrow().publicId());
    }

    // --- administration: organization ---

    /**
     * Departments and divisions of the head office, uploaded by the org structure administrator and approved by a second
     * person; a second upload (two more departments) waits for approval.
     */
    private void loadOrgUnits() {
        var from = yearStart();
        var header = "code,name,unit_type,parent_code,effective_from,reason\n";
        var rows = new StringBuilder(header);
        for (var u : List.of(new String[] {"HO-ADM", "Administrative Services Department (demo)", "DEPARTMENT", "HO"},
                new String[] {"HO-ADM-HR", "Human Resources Division (demo)", "DIVISION", "HO-ADM"},
                new String[] {"HO-ADM-GS", "General Services Division (demo)", "DIVISION", "HO-ADM"},
                new String[] {"HO-ITD", "Information Technology Department (demo)", "DEPARTMENT", "HO"},
                new String[] {"HO-LGL", "Legal Department (demo)", "DEPARTMENT", "HO"},
                new String[] {"HO-IAD", "Internal Audit Office (demo)", "DEPARTMENT", "HO"},
                new String[] {"HO-FIN-ACC", "Accounting Division (demo)", "DIVISION", "HO-FIN"},
                new String[] {"HO-FIN-BUD", "Budget Division (demo)", "DIVISION", "HO-FIN"})) {
            rows.append(String.join(",", u)).append(',').append(from).append(",Board resolution no. 2026-014 (demo)\n");
        }
        d.upload("Ana Administrator", DemoContext.ALL_ROLES_USER, "ORG_UNITS", "IMPORT_ORG_UNITS", "demo-org-units.csv", rows.toString());
        var pending = header + "HO-CSR,Charity Assistance Department (demo),DEPARTMENT,HO," + d.today() + ",Board resolution no. 2026-031 (demo)\n"
                + "HO-MKT,Marketing Department (demo),DEPARTMENT,HO," + d.today() + ",Board resolution no. 2026-031 (demo)\n";
        var job = d.as("Ana Administrator", () -> ImportTestSupport.upload(d.ctx(), "ORG_UNITS", "demo-org-units-2.csv",
                new java.io.ByteArrayInputStream(pending.getBytes(StandardCharsets.UTF_8))));
        d.as("Ana Administrator", () -> ImportTestSupport.submit(d.ctx(), job.id()));
    }

    // --- accounting: journals ---

    /**
     * Manual journals prepared by the accountant: accruals and a reclassification approved by the chief accountant and
     * posted (one later reversed, one with a reversal waiting, one reversing itself next month), six waiting for
     * approval, two drafts, one rejected and one withdrawn. None is dated in the periods closed below.
     */
    private void loadJournals() {
        var acct = new AccountingDemoSupport(d.ctx());
        var nextMonth = d.today().withDayOfMonth(1).plusMonths(1);
        // posted: {days ago, text, office, debit, credit, amount}
        for (var j : List.of(new String[] {"40", "Accrual of electricity for the month (demo)", "HO-ADM-GS", "50204020", ACCRUED, "186450.75"},
                new String[] {"35", "Accrual of security services (demo)", "HO-ADM-GS", "50212030", ACCRUED, "245000.00"},
                new String[] {"30", "Accrual of janitorial services (demo)", "HO-ADM-GS", "50212020", ACCRUED, "98500.00"},
                new String[] {"25", "Training charged to local travel, reclassified (demo)", "HO-ADM-HR", "50202010", "50201010", "12800.00"},
                new String[] {"20", "Accrual of internet subscription (demo)", "HO-ITD", "50205030", ACCRUED, "35999.00"},
                new String[] {"15", "Legal fees for the month (demo)", "HO-LGL", "50211010", ACCRUED, "60000.00"},
                new String[] {"12", "Accrual of telephone charges (demo)", "HO-ADM-GS", "50205020", ACCRUED, "18240.60"})) {
            var id = acct.draft(ben, daysAgo(Integer.parseInt(j[0])), j[1], unit(j[2]), j[3], j[4], j[5], null);
            acct.submit(ben, id);
            acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, id, carla);
            postedJournals.add(id);
        }
        // an accrual that reverses itself on the first day of next month
        var consultancy = acct.draft(ben, daysAgo(10), "Accrual of the internal audit consultant's fee (demo)", unit("HO-IAD"), "50211030", ACCRUED,
                "150000.00", nextMonth);
        acct.submit(ben, consultancy);
        acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, consultancy, carla);
        postedJournals.add(consultancy);
        // the telephone accrual was booked twice: reversed (approved); the legal fees went to the wrong office: reversal waiting
        var telephone = acct.requestReversal(ben, postedJournals.get(6), daysAgo(8), "Accrued twice; the bill was already booked (demo)");
        acct.approve(AccountingDemoSupport.REVERSAL_WORKFLOW, telephone, carla);
        acct.requestReversal(ben, postedJournals.get(5), daysAgo(1), "Charged to the wrong office; to be re-entered under HO-IAD (demo)");

        // waiting for approval (the all-roles account may approve them; Ben prepared them)
        for (var j : List.of(new String[] {"5", "Accrual of water for the month (demo)", "HO-ADM-GS", "50204010", "22310.40"},
                new String[] {"4", "Repairs of the head office building (demo)", "HO-ADM-GS", "50213040", "87600.00"},
                new String[] {"3", "Courier charges for the month (demo)", "HO-ADM-GS", "50205010", "9450.00"},
                new String[] {"2", "Membership dues to professional bodies (demo)", "HO-FIN-ACC", "50299060", "15000.00"},
                new String[] {"1", "Printing of the annual report (demo)", "HO-ADM", "50299020", "48750.00"},
                new String[] {"0", "Representation at the board's planning session (demo)", "HO-ADM", "50299030", "32400.00"})) {
            var id = acct.draft(ben, daysAgo(Integer.parseInt(j[0])), j[1], unit(j[2]), j[3], ACCRUED, j[4], null);
            acct.submit(ben, id);
        }
        // drafts still being prepared
        acct.draft(ben, d.today(), "Repairs of service vehicles (demo)", unit("HO-ADM-GS"), "50213060", ACCRUED, "14200.00", null);
        acct.draft(ben, d.today(), "Newspaper and magazine subscriptions (demo)", unit("HO-ADM"), "50299070", ACCRUED, "6840.00", null);
        // rejected by the chief accountant, and one withdrawn by the accountant
        var donation = acct.draft(ben, daysAgo(6), "Donation to a partner charity (demo)", unit("HO-ADM"), "50299080", ACCRUED, "25000.00", null);
        acct.submit(ben, donation);
        acct.reject(AccountingDemoSupport.JOURNAL_WORKFLOW, donation, carla, "Attach the board resolution approving the donation (demo)");
        var stamps = acct.draft(ben, daysAgo(7), "Documentary stamps on the lease contract (demo)", unit("HO-LGL"), "50299140", ACCRUED, "1500.00", null);
        acct.submit(ben, stamps);
        acct.cancel(ben, stamps, "Entered twice; see the earlier journal (demo)");
    }

    /** Recurring journal templates, monthly, quarterly and yearly, starting next month (so none has run yet); one stopped. */
    private void loadRecurringJournals() {
        var acct = new AccountingDemoSupport(d.ctx());
        var next = d.today().withDayOfMonth(1).plusMonths(1);
        // {owner, name, text, frequency, day of month, office, debit, amount}
        var templates = List.of(new String[] {"Ben Accountant", "Monthly electricity accrual", "Accrual of electricity for the month (demo)", "MONTHLY", "25",
                        "HO-ADM-GS", "50204020", "185000.00"},
                new String[] {"Ben Accountant", "Monthly water accrual", "Accrual of water for the month (demo)", "MONTHLY", "25", "HO-ADM-GS", "50204010",
                        "22000.00"},
                new String[] {"Ben Accountant", "Monthly security services", "Accrual of security services (demo)", "MONTHLY", "28", "HO-ADM-GS", "50212030",
                        "245000.00"},
                new String[] {"Ben Accountant", "Monthly janitorial services", "Accrual of janitorial services (demo)", "MONTHLY", "28", "HO-ADM-GS", "50212020",
                        "98500.00"},
                new String[] {"Ben Accountant", "Monthly internet subscription", "Accrual of internet subscription (demo)", "MONTHLY", "5", "HO-ITD", "50205030",
                        "35999.00"},
                new String[] {"Ben Accountant", "Monthly telephone charges", "Accrual of telephone charges (demo)", "MONTHLY", "10", "HO-ADM-GS", "50205020",
                        "18000.00"},
                new String[] {"Ben Accountant", "Quarterly elevator maintenance", "Elevator maintenance for the quarter (demo)", "QUARTERLY", "15", "HO-ADM-GS",
                        "50213040", "54000.00"},
                new String[] {"Ben Accountant", "Quarterly audit consultant", "Internal audit consultant for the quarter (demo)", "QUARTERLY", "20", "HO-IAD",
                        "50211030", "150000.00"},
                new String[] {DemoContext.ALL_ROLES_USER, "Annual membership dues", "Membership dues for the year (demo)", "ANNUALLY", "15", "HO-FIN-ACC",
                        "50299060", "60000.00"},
                new String[] {DemoContext.ALL_ROLES_USER, "Annual newspaper subscriptions", "Newspaper subscriptions for the year (demo)", "ANNUALLY", "10",
                        "HO-ADM", "50299070", "27360.00"},
                new String[] {"Ben Accountant", "Monthly courier services", "Courier charges for the month (demo)", "MONTHLY", "20", "HO-ADM-GS", "50205010",
                        "9500.00"});
        UUID last = null;
        for (var t : templates) {
            var first = next.withDayOfMonth(Integer.parseInt(t[4]));
            last = acct.recurring(d.user(t[0]), t[1] + " (demo)", t[2], t[3], first, null, unit(t[5]), t[6], ACCRUED, t[7]);
        }
        acct.deactivateRecurring(ben, last, "Courier services now billed per delivery (demo)");
    }

    // --- accounting: cost allocation ---

    /**
     * More cost pools of the head office shared among its departments: seven approved rules (by ratio or by a figure
     * entered per run) and one waiting for approval. Each pool's cost is posted in the two months before this one and
     * allocated month by month: most runs posted, three waiting for approval, one rejected.
     */
    private void loadCostAllocation() {
        var fx = new AccountingFixtures(d.ctx());
        var acct = new AccountingDemoSupport(d.ctx());
        var targets = List.of(unit("HO-FIN"), unit("HO-OPS"), unit("HO-ADM"));
        // {code, name, pool account, basis, label or ratios, pool amount of the first month, of the second}
        var rules = List.of(new String[] {"ELEC", "Head office electricity by floor area (demo)", "50204020", "RATIO", "30,45,25", "184200.00", "191350.40"},
                new String[] {"WATER", "Head office water by headcount (demo)", "50204010", "VARIABLE", "Headcount", "21480.00", "22975.60"},
                new String[] {"SECURITY", "Security services by floor area (demo)", "50212030", "RATIO", "30,45,25", "245000.00", "245000.00"},
                new String[] {"JANITOR", "Janitorial services by floor area (demo)", "50212020", "RATIO", "30,45,25", "98500.00", "98500.00"},
                new String[] {"INTERNET", "Internet subscription by connected users (demo)", "50205030", "VARIABLE", "Connected users", "35999.00", "35999.00"},
                new String[] {"PHONE", "Telephone lines by extensions (demo)", "50205020", "VARIABLE", "Extensions", "17890.25", "18412.80"},
                new String[] {"COURIER", "Courier services by parcels sent (demo)", "50205010", "VARIABLE", "Parcels sent", "8740.00", "9615.00"});
        var figures = List.of(List.of("42", "118", "35"), List.of("40", "112", "30"));
        var periods = allocationPeriods();
        int n = 0;
        for (var r : rules) {
            var ratio = r[3].equals("RATIO");
            var id = fx.allocationRule(ben, carla, r[0], r[1], r[2], d.ho(), r[3], ratio ? null : r[4], r[2], targets,
                    ratio ? List.of(r[4].split(",")) : null);
            for (int p = 0; p < 2; p++) {
                var from = periods.get(p)[0];
                var to = periods.get(p)[1];
                d.post("Carla Chief Accountant", "DEMO-POOL-" + r[0] + "-" + (p + 1), from.plusDays(Math.min(4, to.getDayOfYear() - from.getDayOfYear())),
                        r[1].replace(" (demo)", "") + ": the month's bill (demo)", r[2], ACCRUED, r[5 + p]);
                var run = acct.allocationRun(ben, id, from, to, ratio ? null : figures.get(p));
                n++;
                if (n == 3) {
                    acct.reject(AccountingDemoSupport.RUN_WORKFLOW, run, carla, "Use the updated headcount from HR (demo)");
                } else if (p == 0 || n < 10) {
                    acct.approve(AccountingDemoSupport.RUN_WORKFLOW, run, carla);
                } // the last three runs wait for approval
            }
        }
        fx.allocationRule(ben, null, "BLDG-RM", "Building repairs by floor area (demo)", "50213040", d.ho(), "RATIO", null, "50213040", targets,
                List.of("30", "45", "25"));
    }

    // --- accounting: foreign currency ---

    /** Four more currencies and month-start and today's rates (one waiting for approval); earlier US dollar rates. */
    private void loadForeignCurrency() {
        var fx = new AccountingFixtures(d.ctx());
        for (var c : List.of(new String[] {"EUR", "Euro"}, new String[] {"GBP", "Pound sterling"}, new String[] {"SGD", "Singapore dollar"},
                new String[] {"CNY", "Chinese yuan renminbi"})) {
            fx.currency(ben, c[0], c[1], 2);
        }
        var month = d.today().withDayOfMonth(1);
        var source = "Reference rate adopted for the day (demo)";
        // {currency, date, rate, approved}
        for (var r : List.of(new Object[] {"USD", month.minusMonths(1), "56.45", true}, new Object[] {"USD", month.minusMonths(2), "55.90", true},
                new Object[] {"USD", month.minusMonths(3), "56.20", true}, new Object[] {"EUR", month.minusMonths(1), "61.20", true},
                new Object[] {"EUR", d.today(), "61.85", false}, new Object[] {"GBP", month.minusMonths(1), "72.40", true},
                new Object[] {"GBP", d.today(), "72.95", true}, new Object[] {"SGD", d.today(), "42.30", true},
                new Object[] {"CNY", d.today(), "7.86", true})) {
            fx.rate(ben, (Boolean) r[3] ? carla : null, (String) r[0], (LocalDate) r[1], (String) r[2], source);
        }
    }

    // --- budget ---

    /**
     * Budgets of the new offices (on accounts outside the demo's PS / MOOE / CO classes, so the registry's figures stay):
     * proposals approved, waiting, drafted, rejected and cancelled; amendments of the approved lines; and requests to
     * exceed them for particular documents.
     */
    private void loadBudget() {
        var bud = new BudgetDemoSupport(d.ctx());
        var wf = new WorkflowFixtures(d.ctx());
        int year = d.today().getYear();
        var gs = unit("HO-ADM-GS");
        var hr = unit("HO-ADM-HR");
        var itd = unit("HO-ITD");
        var lgl = unit("HO-LGL");
        var iad = unit("HO-IAD");
        var adm = unit("HO-ADM");
        // approved
        for (var p : List.of(
                proposal("General services operating budget (demo)", new Line("EXPENSE", gs, "50204020", "2400000.00"),
                        new Line("EXPENSE", gs, "50212030", "3000000.00"), new Line("EXPENSE", gs, "50212020", "1200000.00")),
                proposal("Information technology services (demo)", new Line("EXPENSE", itd, "50205030", "480000.00"),
                        new Line("EXPENSE", itd, "50211030", "900000.00")),
                proposal("Legal and internal audit services (demo)", new Line("EXPENSE", lgl, "50211010", "720000.00"),
                        new Line("EXPENSE", iad, "50201010", "150000.00")),
                proposal("Training and travel of personnel (demo)", new Line("EXPENSE", hr, "50202010", "600000.00"),
                        new Line("EXPENSE", hr, "50201010", "240000.00"), new Line("REVENUE", gs, "40201990", "180000.00")))) {
            var id = bud.proposal(ella, year, p.getKey(), "Prior-year actuals and the approved work plan (demo)", p.getValue());
            bud.submitProposal(ella, id);
            wf.approve(BudgetDemoSupport.PROPOSAL_WORKFLOW, id, fe);
        }
        // waiting for approval
        for (var p : List.of(
                proposal("Repairs and maintenance programme (demo)", new Line("EXPENSE", gs, "50213040", "1500000.00"),
                        new Line("EXPENSE", gs, "50213060", "360000.00")),
                proposal("Communication services (demo)", new Line("EXPENSE", gs, "50205020", "216000.00"), new Line("EXPENSE", gs, "50205010", "96000.00")),
                proposal("Board and corporate affairs (demo)", new Line("EXPENSE", adm, "50299030", "300000.00"),
                        new Line("EXPENSE", adm, "50299060", "60000.00")))) {
            bud.submitProposal(ella, bud.proposal(ella, year, p.getKey(), "Work plan of the office (demo)", p.getValue()));
        }
        // drafts, one rejected and one cancelled
        bud.proposal(ella, year, "Marketing and promotions (demo)", "Draft for the marketing plan (demo)", List.of(new Line("EXPENSE", adm, "50299010", "1800000.00")));
        bud.proposal(ella, year, "Subscriptions and publications (demo)", null, List.of(new Line("EXPENSE", adm, "50299070", "120000.00"),
                new Line("EXPENSE", adm, "50299020", "450000.00")));
        var donations = bud.proposal(ella, year, "Donations to partner institutions (demo)", null, List.of(new Line("EXPENSE", adm, "50299080", "500000.00")));
        bud.submitProposal(ella, donations);
        wf.reject(BudgetDemoSupport.PROPOSAL_WORKFLOW, donations, fe, "Charity grants are budgeted in the charity fund (demo)");
        var water = bud.proposal(ella, year, "Water for the branch offices (demo)", null, List.of(new Line("EXPENSE", gs, "50204010", "264000.00")));
        bud.cancelProposal(ella, water, "Merged into the general services budget (demo)");

        // amendments: {kind, reference, reason, approve | reject | wait} and their lines
        var amendments = List.of(
                amendment("SUPPLEMENTAL", "BR-2026-041", "Higher electricity rates from the distribution utility (demo)", "approve",
                        new Line(null, gs, "50204020", "300000.00")),
                amendment("REALIGNMENT", "BR-2026-042", "Fewer guard posts, more cleaning of the new annex (demo)", "approve",
                        new Line(null, gs, "50212030", "-200000.00"), new Line(null, gs, "50212020", "200000.00")),
                amendment("REDUCTION", "BR-2026-043", "Consultancy deferred to next year (demo)", "approve", new Line(null, itd, "50211030", "-150000.00")),
                amendment("SUPPLEMENTAL", "BR-2026-044", "Additional cases filed by the corporation (demo)", "approve", new Line(null, lgl, "50211010", "180000.00")),
                amendment("REALIGNMENT", "BR-2026-045", "Training held online instead of travel (demo)", "approve",
                        new Line(null, hr, "50202010", "-50000.00"), new Line(null, hr, "50201010", "50000.00")),
                amendment("SUPPLEMENTAL", "BR-2026-051", "Bandwidth upgrade for the new systems (demo)", "wait", new Line(null, itd, "50205030", "120000.00")),
                amendment("REALIGNMENT", "BR-2026-052", "Electricity of the annex (demo)", "wait", new Line(null, gs, "50212020", "-100000.00"),
                        new Line(null, gs, "50204020", "100000.00")),
                amendment("REDUCTION", "BR-2026-053", "Fewer field audits this year (demo)", "wait", new Line(null, iad, "50201010", "-30000.00")),
                amendment("SUPPLEMENTAL", "BR-2026-054", "Leadership course for new supervisors (demo)", "wait", new Line(null, hr, "50202010", "80000.00")),
                amendment("SUPPLEMENTAL", "BR-2026-055", "Retainer for an outside law firm (demo)", "reject", new Line(null, lgl, "50211010", "500000.00")));
        for (var a : amendments) {
            var p = a.getKey();
            var id = bud.amendment(ella, year, p[0], p[1] + " (demo)", p[2], a.getValue());
            if (p[3].equals("approve")) {
                wf.approve(BudgetDemoSupport.AMENDMENT_WORKFLOW, id, fe);
            } else if (p[3].equals("reject")) {
                wf.reject(BudgetDemoSupport.AMENDMENT_WORKFLOW, id, fe, "Not supported by a board resolution (demo)");
            }
        }

        // overrides requested by the accountant for one document each: {source type, reference, office, account, amount, reason, outcome}
        var api = d.bean(BudgetApi.class);
        for (var o : List.of(new String[] {"PURCHASE_REQUEST", "PR-DEMO-0101", "HO-ADM-GS", "50212030", "45000.00", "Additional guards for the year-end draws",
                        "approve"},
                new String[] {"PURCHASE_REQUEST", "PR-DEMO-0102", "HO-ADM-GS", "50212020", "12500.00", "Deep cleaning after the office flooding", "approve"},
                new String[] {"DISBURSEMENT_VOUCHER", "DV-DEMO-0201", "HO-ITD", "50205030", "8000.00", "Temporary line during the fibre repair", "approve"},
                new String[] {"DISBURSEMENT_VOUCHER", "DV-DEMO-0202", "HO-LGL", "50211010", "35000.00", "Court-ordered expert witness fee", "approve"},
                new String[] {"PURCHASE_ORDER", "PO-DEMO-0301", "HO-ADM-HR", "50202010", "22000.00", "Mandatory safety training", "approve"},
                new String[] {"PURCHASE_ORDER", "PO-DEMO-0302", "HO-ADM-GS", "50204020", "60000.00", "Generator fuel during the power outage", "wait"},
                new String[] {"DISBURSEMENT_VOUCHER", "DV-DEMO-0203", "HO-IAD", "50201010", "18000.00", "Audit of the provincial branches", "wait"},
                new String[] {"PURCHASE_REQUEST", "PR-DEMO-0103", "HO-ITD", "50211030", "75000.00", "Security assessment of the network", "wait"},
                new String[] {"PURCHASE_REQUEST", "PR-DEMO-0104", "HO-ADM-HR", "50201010", "40000.00", "Study tour abroad", "reject"},
                new String[] {"DISBURSEMENT_VOUCHER", "DV-DEMO-0204", "HO-LGL", "50211010", "90000.00", "Advance retainer for next year", "reject"})) {
            var id = d.as("Ben Accountant", () -> api.requestOverride(o[0], o[1], "OPERATING", unit(o[2]), o[3], d.today(), new BigDecimal(o[4]),
                    o[5] + " (demo)"));
            if (o[6].equals("approve")) {
                wf.approve(BudgetDemoSupport.OVERRIDE_WORKFLOW, id, fe);
            } else if (o[6].equals("reject")) {
                wf.reject(BudgetDemoSupport.OVERRIDE_WORKFLOW, id, fe, "Charge it to next year's budget (demo)");
            }
        }
    }

    private static Map.Entry<String, List<Line>> proposal(String title, Line... lines) {
        return Map.entry(title, List.of(lines));
    }

    private static Map.Entry<String[], List<Line>> amendment(String kind, String reference, String reason, String outcome, Line... lines) {
        return Map.entry(new String[] {kind, reference, reason, outcome}, List.of(lines));
    }

    // --- budget and reports: saved ad hoc reports ---

    /** Saved ad hoc reports of the accountant (own), the chief accountant (shared) and the all-roles account. */
    private void loadReports() {
        var rpt = new ReportingDemoSupport(d.ctx());
        rpt.save(ben, "Expenses by office, year to date (demo)", false, "GL_LINES", List.of("officeCode", "debit:SUM", "credit:SUM"),
                List.of("accountType|EQ|EXPENSE"), List.of());
        rpt.save(ben, "Accruals in other payables (demo)", false, "GL_LINES", List.of("postingDate", "journalNo", "journalDescription", "officeCode", "credit"),
                List.of("accountCode|EQ|" + ACCRUED), List.of("0|DESC"));
        rpt.save(ben, "Cash in bank by month (demo)", false, "GL_LINES", List.of("postingDate::MONTH", "net:SUM"), List.of("accountCode|IN|10102020"),
                List.of("0|ASC"));
        rpt.save(carla, "Journals by type and month (demo)", true, "GL_LINES", List.of("postingDate::MONTH", "journalType", ":COUNT"), List.of(),
                List.of("0|ASC"));
        rpt.save(carla, "Cost allocation postings (demo)", true, "GL_LINES", List.of("postingDate", "journalNo", "officeCode", "accountCode", "debit", "credit"),
                List.of("journalDescription|CONTAINS|Cost allocation"), List.of("0|DESC"));
        rpt.save(carla, "Balances by account (demo)", true, "GL_LINES", List.of("accountCode", "accountName", "debit:SUM", "credit:SUM", "net:SUM"), List.of(),
                List.of("0|ASC"));
        rpt.save(all, "Disbursement vouchers by status (demo)", false, "AP_VOUCHERS", List.of("status", ":COUNT", "gross:SUM"), List.of(), List.of());
        rpt.save(all, "Property register by class (demo)", false, "FA_ASSETS", List.of("className", ":COUNT", "cost:SUM", "bookValue:SUM"), List.of(), List.of());
        rpt.save(all, "Agents' open receivables (demo)", false, "AR_RECEIVABLES", List.of("agentCode", "agentName", "open:SUM"), List.of("status|EQ|OPEN"),
                List.of());
        rpt.save(all, "Income by fund and month (demo)", true, "GL_LINES", List.of("fund", "postingDate::MONTH", "credit:SUM"), List.of("accountType|EQ|INCOME"),
                List.of("1|ASC"));
    }

    // --- administration: delegations ---

    /**
     * Delegations of approval authority: approvers on leave now hand their tasks to the all-roles account; it delegates
     * its own for a planned leave next month; two delegations were revoked.
     */
    private void loadDelegations() {
        var wf = new WorkflowDemoSupport(d.ctx());
        var ids = new IdentityFixtures(d.ctx());
        var me = ids.publicId(all);
        var leave = d.today().withDayOfMonth(1).plusMonths(1);
        // to the all-roles account, in force now: {delegator, document type or "" for all, days, reason}
        for (var g : List.of(new String[] {"Carla Chief Accountant", "ACCT_JOURNAL", "14", "Vacation leave (demo)"},
                new String[] {"Fe Budget Approver", "BUDGET_PROPOSAL", "10", "Attending the budget hearings (demo)"},
                new String[] {"Dante Controller", "ACCT_PERIOD_REOPEN", "7", "Official travel (demo)"},
                new String[] {"Noel Treasurer", "", "5", "Sick leave (demo)"},
                new String[] {"Hana Supplier Approver", "", "21", "Maternity leave (demo)"})) {
            wf.delegate(d.user(g[0]), me, g[1].isEmpty() ? null : g[1], d.today(), d.today().plusDays(Integer.parseInt(g[2])), g[3]);
        }
        // from the all-roles account, for next month's leave
        for (var g : List.of(new String[] {"Carla Chief Accountant", "ACCT_JOURNAL"}, new String[] {"Fe Budget Approver", "BUDGET_AMENDMENT"},
                new String[] {"Fe Budget Approver", "BUDGET_OVERRIDE"}, new String[] {"Dante Controller", "ACCT_PERIOD_REOPEN"})) {
            wf.delegate(all, ids.publicId(d.user(g[0])), g[1], leave, leave.plusDays(13), "Planned vacation leave (demo)");
        }
        var early = wf.delegate(ana, me, null, d.today(), d.today().plusDays(10), "Training course (demo)");
        wf.revoke(ana, early, "Course moved to next quarter (demo)");
        var joy = wf.delegate(d.user("Joy Config Approver"), me, null, d.today(), d.today().plusDays(3), "Seminar (demo)");
        wf.revoke(d.user("Joy Config Approver"), joy, "Back from the seminar early (demo)");
    }

    // --- administration: system clients ---

    /** A few system clients with their API keys (the keys are not kept); two old keys revoked. */
    private void loadApiClients() {
        var iam = new IdentityDemoSupport(d.ctx());
        var in180 = d.today().plusDays(180);
        var draw = iam.client(ana, "Lottery draw results interface (demo)");
        iam.key(ana, draw, "draw results server", in180);
        iam.key(ana, draw, "standby server", null);
        var bank = iam.client(ana, "Bank statement feed (demo)");
        iam.revoke(ana, iam.key(ana, bank, "old SFTP gateway", null), "Gateway replaced (demo)");
        iam.key(ana, bank, "SFTP gateway", in180);
        var payroll = iam.client(ana, "Payroll system interface (demo)");
        iam.key(ana, payroll, "payroll host", null);
        var dw = iam.client(ana, "Data warehouse extract (demo)");
        iam.revoke(ana, iam.key(ana, dw, "test extract", null), "Testing finished (demo)");
        iam.key(ana, dw, "nightly extract", in180);
    }

    // --- administration: operations ---

    /** Errors as the system logs them (some acknowledged or resolved by the system administrator), and legal holds on records. */
    private void loadOperations() {
        var ops = new OperationsDemoSupport(d.ctx());
        var recorder = d.bean(ErrorRecorder.class);
        // {severity, code, message, source, resource, action taken, handling}
        for (var e : List.of(
                new String[] {"WARNING", "BANK_FEED_DELAYED", "The bank statement file for HO-OPR-01 arrived after the cut-off", "bank-statement-feed",
                        "cash.bank_statement", "Loaded at the next interval", "resolve"},
                new String[] {"ERROR", "EIS_TIMEOUT", "The BIR EIS simulator did not answer within 30 seconds", "billing-eis", "bill.e_invoice",
                        "Queued for the next attempt", "resolve"},
                new String[] {"ERROR", "MAIL_SERVER_UNAVAILABLE", "The mail server refused the connection", "notification-dispatch", "ntf.notification",
                        "Notices kept in the bell; e-mail retried", "acknowledge"},
                new String[] {"ERROR", "IMPORT_FILE_UNREADABLE", "The uploaded file is not a valid CSV (line 1)", "imports", "imp.import_job",
                        "Upload refused; the user was told", "resolve"},
                new String[] {"WARNING", "REPORT_SLOW", "The trial balance took 48 seconds to prepare", "financial-reports", "rpt.trial_balance",
                        "Completed", "acknowledge"},
                new String[] {"CRITICAL", "DISK_SPACE_LOW", "The document store volume is 92% full", "document-store", "documents volume",
                        "Administrators alerted", "acknowledge"},
                new String[] {"ERROR", "SIGN_IN_PROVIDER_UNREACHABLE", "The sign-in provider did not answer for 2 minutes", "identity", "Entra ID",
                        "Users asked to sign in again", "open"},
                new String[] {"WARNING", "SCHEDULED_JOB_LATE", "The recurring journals job started 20 minutes late", "recurring-journals", "acct.recurring_journal",
                        "Ran when the node was free", "open"},
                new String[] {"ERROR", "CHECK_PRINTER_OFFLINE", "The check printer did not respond", "check-printing", "chk.check",
                        "Print job kept for reprinting", "open"})) {
            recorder.record(new ErrorRecorder.Failure(ErrorRecorder.Severity.valueOf(e[0]), e[1], e[2] + " (demo)", e[3], e[4], e[5],
                    e[0].equals("WARNING") ? null : new IllegalStateException(e[2] + " (synthetic error for the demo portal)")));
            var id = ops.error(e[1]);
            if (!e[6].equals("open")) {
                ops.acknowledge(sid, id);
            }
            if (e[6].equals("resolve")) {
                ops.resolve(sid, id, "Cause found and fixed; no data affected (demo)");
            }
        }
        var acct = new AccountingDemoSupport(d.ctx());
        var authority = "COA Audit Observation Memorandum no. 2026-007 (demo)";
        ops.hold(carla, "JOURNALS", acct.journalNo(carla, postedJournals.get(0)), "Accruals under audit by the resident auditor (demo)", authority);
        ops.hold(sid, "JOURNALS", acct.journalNo(carla, postedJournals.get(1)), "Accruals under audit by the resident auditor (demo)", authority);
        ops.hold(sid, "VOUCHERS", null, "Case pending before the Ombudsman on disbursements (demo)", "Ombudsman order no. 2026-112 (demo)");
        ops.hold(sid, "AUDIT", null, "Request of the Internal Audit Office (demo)", "IAO memorandum no. 2026-019 (demo)");
        var bills = ops.hold(carla, "BILLS", null, "Dispute with a lessee over billed rentals (demo)", "Legal Department memorandum no. 2026-022 (demo)");
        ops.release(sid, bills, "The dispute was settled (demo)");
    }

    // --- administration: validation rules ---

    /**
     * Rules for suppliers in force (lenient), for manual journals from next year, and for vouchers from next year
     * waiting for the configuration approver. Manual journals get no pending version, so their rules can be changed.
     */
    private void loadValidationRules() {
        long maker = d.user("Ivan Config Maker");
        long checker = d.user("Joy Config Approver");
        var cfg = new ConfigTestSupport(d.ctx());
        cfg.validationRules(maker, checker, "SUPPLIER", """
                {"rules":[{"id":"R1","name":"Name says enough","field":"name","check":"MIN_LENGTH","number":3,
                  "message":"The registered name needs at least 3 characters"}]}""", d.today());
        var nextYear = d.today().withDayOfYear(1).plusYears(1);
        cfg.validationRules(maker, checker, "JOURNAL", """
                {"rules":[{"id":"R1","name":"Descriptions say enough","field":"description","check":"MIN_LENGTH","number":10,
                  "message":"Describe the journal in at least 10 characters"}]}""", nextYear);
        new ConfigDemoSupport(d.ctx()).proposeRules(maker, "AP_VOUCHER", List.of(
                new ConfigDemoSupport.Rule("Particulars say enough", "particulars", "MIN_LENGTH", "15", "Describe what is paid in at least 15 characters"),
                new ConfigDemoSupport.Rule("Gross amount within the delegated limit", "grossAmount", "MAX", "5000000", null)), nextYear,
                "Disbursement policy memorandum no. 2026-08 (demo)");
    }

    // --- overview: my alerts ---

    /** Scheduled alerts of the all-roles account (daily ones run today, so their notices are in its bell) and of the property officer. */
    private void loadAlerts() {
        var ntf = new NotificationsDemoSupport(d.ctx());
        // {source, days ahead, frequency, weekday, day of month}
        for (var a : List.of(new Object[] {"INV_REORDER", null, "DAILY", null, null}, new Object[] {"INV_REORDER", null, "WEEKLY", 1, null},
                new Object[] {"INV_EXPIRY", 90, "DAILY", null, null}, new Object[] {"INV_EXPIRY", 30, "MONTHLY", null, 1},
                new Object[] {"FA_WARRANTY", 60, "DAILY", null, null}, new Object[] {"FA_WARRANTY", 30, "WEEKLY", 5, null},
                new Object[] {"FA_INSURANCE", 60, "DAILY", null, null}, new Object[] {"FA_INSURANCE", 90, "MONTHLY", null, 15},
                new Object[] {"FA_LEASE", 90, "DAILY", null, null}, new Object[] {"FA_LEASE", 60, "WEEKLY", 1, null})) {
            ntf.subscribe(all, (String) a[0], (Integer) a[1], (String) a[2], (Integer) a[3], (Integer) a[4]);
        }
        long pat = d.user("Pat Property Officer");
        ntf.subscribe(pat, "FA_WARRANTY", 45, "WEEKLY", 1, null);
        ntf.subscribe(pat, "FA_LEASE", 60, "MONTHLY", null, 1);
        log.info("Scheduled alerts sent to {} today: {}", DemoContext.ALL_ROLES_USER, ntf.runDue(all));
    }

    // --- accounting: fiscal periods ---

    /**
     * January hard-closed with a reopening request waiting for the controller, February soft-closed (only when this is
     * May or later, so nothing the demo or the browser tests date recently is in a closed period).
     */
    private void loadPeriods() {
        if (d.today().getMonthValue() < 5) {
            return;
        }
        var acct = new AccountingDemoSupport(d.ctx());
        var january = acct.closePeriod(carla, yearStart(), "HARD_CLOSED", "Books of January closed after review (demo)");
        acct.closePeriod(carla, yearStart().plusMonths(1), "SOFT_CLOSED", "February closed for regular postings (demo)");
        acct.requestReopen(carla, january, "A supplier's January invoice was received late (demo)");
    }
}
