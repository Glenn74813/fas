package localportal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.integration.internal.PcsoFeedsTestSupport;
import ph.gov.pcso.fas.suppliers.internal.SupplierDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 100, the connectors to PCSO's own systems and the SMS budget (TOR 8.2, 9.1, 27.3.1-27.3.2; CL-033, CL-034,
 * CL-041, CL-047), all demo values that PCSO may replace:
 * <ul>
 * <li>the interface account "PCSO interfaces (demo)" that posts the feeds' records (revenue accountant, accountant and AP
 * clerk roles), four demo outlets (AG-0101 to AG-0104), three demo hospitals (HOSP-0001 to HOSP-0003) and the Charity
 * Fund budget for charity expenses at the head office;</li>
 * <li>the approved settings: the accounts the feeds post to, the largest amount of one guarantee letter, and the SMS budget
 * of 600 pesos a month (the provider, the 0.50 price per 160-character part, the quota and the 80% alert were set by
 * increment 83);</li>
 * <li>the three feeds switched on (daily pull) and pulled for the last four days (lottery sales, CSIS) and the last
 * payroll and remittance dates (HRIS): sales, prize and journal uploads approved for the earlier days and left waiting for
 * the latest, CSIS vouchers waiting for approval, the rejected queue with one record closed with a reason;</li>
 * <li>an SMS campaign two months ago that crossed 80% of that month's budget, with its alert.</li>
 * </ul>
 * Loaded once: skipped when the feeds have run.
 */
final class PcsoFeedsDemo implements DemoArea {

    static final String ACCOUNT = "PCSO interfaces (demo)";
    private static final String IRIS = "Iris Integration Admin";
    private static final List<String[]> HOSPITALS = List.of(
            new String[] {"HOSP-0001", "Demo General Hospital (demo)", "330000001-00000", "Taft Ave., Ermita, Manila"},
            new String[] {"HOSP-0002", "Demo Medical Center (demo)", "330000002-00000", "E. Rodriguez Sr. Ave., Quezon City"},
            new String[] {"HOSP-0003", "Demo Kidney and Dialysis Center (demo)", "330000003-00000", "Quezon Ave., Quezon City"});

    @Override
    public void load(DemoContext d) {
        var jdbc = d.jdbc();
        if (jdbc.sql("""
                SELECT COUNT(*) FROM intg.pcso_feed_run r JOIN iam.fas_user u ON u.id = r.run_as_user_id WHERE u.display_name = :n""")
                .param("n", ACCOUNT).query(Integer.class).single() > 0) {
            return;
        }
        var today = d.today();
        long ivan = d.user("Ivan Config Maker");
        long joy = d.user("Joy Config Approver");
        var config = d.bean(ConfigLookup.class);
        var cfg = new ConfigTestSupport(d.ctx());
        var from = today.withDayOfMonth(1).minusMonths(6);
        for (var s : List.of(new String[] {"intg.feeds.csis-max-per-letter", "500000.00"},
                new String[] {"intg.feeds.accounts", """
                        {"csisFund":"CHARITY","csisCharge":"50214120","payrollFund":"OPERATING","salaries":"50101010","pera":"50102010","dueBir":"20201010",\
                        "dueGsis":"20201020","duePagibig":"20201030","duePhilhealth":"20201040","netPay":"20101020","cashInBank":"10102020"}"""},
                new String[] {"notifications.sms.monthly-budget", "600.00"})) {
            if (config.effective(s[0], today).isEmpty()) {
                cfg.approved(ivan, joy, s[0], s[1], from);
            }
        }

        // the interface account, the outlets, hospitals and budget the simulated systems refer to
        long account = jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", ACCOUNT).query(Long.class).optional().orElseGet(() -> {
            var ids = new IdentityFixtures(d.ctx());
            long id = ids.user(ACCOUNT);
            for (var role : List.of("REVENUE_ACCOUNTANT", "ACCOUNTANT", "AP_CLERK")) {
                ids.activeGrant(id, role);
            }
            return id;
        });
        var accountId = new IdentityFixtures(d.ctx()).publicId(account);
        if (jdbc.sql("SELECT COUNT(*) FROM ar.agent WHERE agency_code = 'AG-0101'").query(Integer.class).single() == 0) {
            var agents = new StringBuilder("agency_code,agency_name,branch_code,agent_type,bond_type,bond_amount,bond_expiry,agreement_expiry,address\n");
            String[] names = {"Sampaguita", "Narra", "Molave", "Anahaw"};
            for (int i = 0; i < names.length; i++) {
                agents.append(String.format("AG-%04d,Demo Lotto Outlet %s (feed demo),NCR-01,INDIVIDUAL,SURETY,50000.00,%s,%s,%d Feed Street Quezon City%n",
                        101 + i, names[i], today.plusYears(1), today.plusYears(2), 101 + i));
            }
            d.upload("Wes AR Accountant", "Xia AR Supervisor", "AGENT_MASTER", "IMPORT_AGENT_MASTER", "demo-feed-outlets.csv", agents.toString());
        }
        var sup = new SupplierDemoSupport(d.ctx());
        for (var h : HOSPITALS) {
            if (jdbc.sql("SELECT COUNT(*) FROM sup.supplier WHERE code = :c").param("c", h[0]).query(Integer.class).single() == 0) {
                sup.create(d.user("Gio Supplier Admin"), d.user("Hana Supplier Approver"), h[0], "REGULAR", h[1], "CORPORATION", h[2], "VAT",
                        h[3], "billing@" + h[0].toLowerCase() + ".example", "02-8700-" + h[0].substring(5), "Billing Section", 30, null, null,
                        "Accredited for guarantee letters of the charity medical assistance program (demo)");
            }
        }
        int year = today.getYear();
        boolean budgeted = jdbc.sql("""
                SELECT COUNT(*) FROM bud.budget_line b JOIN acct.account a ON a.id = b.account_id JOIN org.org_unit o ON o.id = b.org_unit_id
                WHERE b.year_no = :y AND b.fund_code = 'CHARITY' AND a.code = '50214120' AND o.code = 'HO'""").param("y", year).query(Integer.class).single() > 0;
        if (!budgeted) {
            var csv = "year,fund_code,org_unit_code,account_code,amount\n" + year + ",CHARITY,HO,50214120,25000000.00\n";
            var job = d.as("Ella Budget Officer", () -> ImportTestSupport.upload(d.ctx(), "BUDGET_LINES", "demo-feed-charity-budget.csv",
                    new java.io.ByteArrayInputStream(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            if ("VALIDATED".equals(job.status())) {
                d.as("Ella Budget Officer", () -> ImportTestSupport.submit(d.ctx(), job.id()));
                new WorkflowFixtures(d.ctx()).approve("IMPORT_BUDGET_LINES", job.id(), d.user("Fe Budget Approver"));
            }
        }

        // the feeds: posted as the interface account, pulled daily, lottery and CSIS in JSON, the HRIS in CSV
        long iris = d.user(IRIS);
        PcsoFeedsTestSupport.profile(d.ctx(), null, null, null, null, null, null);
        for (var f : List.of("LOTTERY", "CSIS", "HRIS")) {
            PcsoFeedsTestSupport.configure(d.ctx(), iris, f, accountId, true, "HRIS".equals(f) ? "CSV" : "JSON",
                    "Demo connector switched on until PCSO supplies the interface specification (demo)");
        }
        var yesterday = today.minusDays(1);
        PcsoFeedsTestSupport.pull(d.ctx(), iris, "LOTTERY", today.minusDays(4), yesterday);
        PcsoFeedsTestSupport.pull(d.ctx(), iris, "CSIS", today.minusDays(4), yesterday);
        var hrisDates = new LinkedHashSet<LocalDate>();
        hrisDates.add(lastPayroll(yesterday));
        hrisDates.add(lastTenth(yesterday));
        hrisDates.add(yesterday);
        for (var day : hrisDates.stream().sorted().toList()) {
            PcsoFeedsTestSupport.pull(d.ctx(), iris, "HRIS", day, day);
        }

        // the approvers: every upload but the latest day's is approved; the CSIS vouchers wait in Payables
        var wf = new WorkflowFixtures(d.ctx());
        approve(d, wf, "LOTTERY", yesterday, Map.of("Sales upload", new String[] {"IMPORT_SALES", "Xia AR Supervisor"},
                "Prize upload", new String[] {"IMPORT_PRIZES", "Xia AR Supervisor"}));
        approve(d, wf, "HRIS", today.plusDays(1), Map.of("Journal upload", new String[] {"IMPORT_JOURNALS", "Carla Chief Accountant"}));

        // the rejected queue: a letter for a hospital PCSO has not accredited is closed with the reason; the rest wait
        var rejected = PcsoFeedsTestSupport.records(d.ctx(), iris, "CSIS", "REJECTED");
        rejected.stream().filter(r -> r.errors() != null && r.errors().contains("HOSP-0999")).findFirst().ifPresent(r -> PcsoFeedsTestSupport.resolve(
                d.ctx(), iris, r.id(), "Hospital not accredited; the Charity Sector cancelled the letter in CSIS and reissued it to an accredited hospital (demo)"));

        smsCampaign(d);
    }

    /** Approves the feed's uploads of business dates before {@code before}, each with its own approver. */
    private static void approve(DemoContext d, WorkflowFixtures wf, String feed, LocalDate before, Map<String, String[]> byLabel) {
        var jobs = d.jdbc().sql("""
                SELECT DISTINCT x.target_id, x.target_ref FROM intg.pcso_feed_record x
                WHERE x.feed_code = :f AND x.status = 'POSTED' AND x.target_kind = 'UPLOAD' AND x.business_date < :d""")
                .param("f", feed).param("d", before).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        var done = new ArrayList<String>();
        for (var j : jobs) {
            if (done.contains(j[0])) {
                continue;
            }
            done.add(j[0]);
            for (var e : byLabel.entrySet()) {
                if (j[1] != null && j[1].startsWith(e.getKey())) {
                    try {
                        wf.approve(e.getValue()[0], UUID.fromString(j[0]), d.user(e.getValue()[1]));
                    } catch (RuntimeException ex) {
                        org.slf4j.LoggerFactory.getLogger(PcsoFeedsDemo.class).warn("Feed upload {} left for approval: {}", j[1], ex.getMessage());
                    }
                }
            }
        }
    }

    static LocalDate lastPayroll(LocalDate onOrBefore) {
        var monthEnd = onOrBefore.withDayOfMonth(onOrBefore.lengthOfMonth());
        if (onOrBefore.equals(monthEnd)) {
            return onOrBefore;
        }
        if (onOrBefore.getDayOfMonth() >= 15) {
            return onOrBefore.withDayOfMonth(15);
        }
        var prev = onOrBefore.minusMonths(1);
        return prev.withDayOfMonth(prev.lengthOfMonth());
    }

    static LocalDate lastTenth(LocalDate onOrBefore) {
        return onOrBefore.getDayOfMonth() >= 10 ? onOrBefore.withDayOfMonth(10) : onOrBefore.minusMonths(1).withDayOfMonth(10);
    }

    /**
     * Two months ago: an SMS reminder campaign to the outlets' contact officers (500 two-part messages through the
     * simulator, 1,000 parts at 0.50 = 500 pesos), which crossed 80% of the 600-peso budget; the alert raised then.
     */
    private static void smsCampaign(DemoContext d) {
        var jdbc = d.jdbc();
        var zone = ph.gov.pcso.fas.shared.time.BusinessClock.BUSINESS_ZONE;
        var month = java.time.YearMonth.now(zone).minusMonths(2);
        var start = month.atDay(12).atTime(9, 0).atZone(zone).toInstant();
        if (jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE provider = 'Simulator (demo SMS gateway)' AND subject LIKE 'Remittance reminder%'")
                .query(Integer.class).single() > 0) {
            return;
        }
        var unit = jdbc.sql("SELECT TOP 1 id FROM org.org_unit WHERE code IN ('HO-OPS', 'HO') ORDER BY CASE code WHEN 'HO-OPS' THEN 0 ELSE 1 END")
                .query(Long.class).optional().orElse(null);
        jdbc.sql("""
                INSERT INTO ntf.notification (public_id, recipient_user_id, channel, category, subject, body, link, address, status, attempts, next_attempt_at,
                    last_error, created_at, sent_at, row_version, org_unit_id, provider, provider_message_id, segments, unit_cost, delivery_status,
                    delivery_detail, delivered_at)
                SELECT NEWID(), :u, 'SMS', 'TASK_PENDING', 'Remittance reminder to outlets (demo)',
                       'Remittance of yesterday''s sales is due today. Please remit before 3 PM to avoid penalties (demo).', NULL, '09170000101', 'SENT', 1, NULL,
                       NULL, DATEADD(SECOND, n.k * 30 - 20, :at), DATEADD(SECOND, n.k * 30, :at), 0, :unit, 'Simulator (demo SMS gateway)',
                       CONCAT('SIM-DEMO-', n.k), 2, 0.5000, CASE WHEN n.k % 37 = 0 THEN 'UNDELIVERED' ELSE 'DELIVERED' END,
                       CASE WHEN n.k % 37 = 0 THEN 'Handset unreachable (simulator)' ELSE 'DELIVRD (simulator)' END, DATEADD(SECOND, n.k * 30 + 5, :at)
                FROM (SELECT TOP 500 ROW_NUMBER() OVER (ORDER BY a.object_id, b.object_id) AS k FROM sys.all_objects a CROSS JOIN sys.all_objects b) n""")
                .param("u", d.user("Carla Chief Accountant")).param("at", java.time.LocalDateTime.ofInstant(start, java.time.ZoneOffset.UTC)).param("unit", unit)
                .update();
        var from = java.time.LocalDateTime.ofInstant(month.atDay(1).atStartOfDay(zone).toInstant(), java.time.ZoneOffset.UTC);
        var to = java.time.LocalDateTime.ofInstant(month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant(), java.time.ZoneOffset.UTC);
        var totals = jdbc.sql("""
                SELECT COALESCE(SUM(COALESCE(segments, 1)), 0), COALESCE(SUM(COALESCE(segments, 1) * COALESCE(unit_cost, 0.5)), 0) FROM ntf.notification
                WHERE channel = 'SMS' AND status = 'SENT' AND sent_at >= :f AND sent_at < :t""").param("f", from).param("t", to)
                .query((rs, n) -> new Object[] {rs.getInt(1), rs.getBigDecimal(2)}).single();
        jdbc.sql("""
                INSERT INTO ntf.sms_quota_alert (month_start, alert_level, sms_count, quota, raised_at, cost, budget)
                SELECT :m, 'BUDGET_PCT', :c, 0, :at, :cost, 600.00 WHERE NOT EXISTS (SELECT 1 FROM ntf.sms_quota_alert WHERE month_start = :m AND alert_level = 'BUDGET_PCT')""")
                .param("m", month.atDay(1)).param("c", totals[0]).param("at", java.time.LocalDateTime.ofInstant(start.plusSeconds(13_000), java.time.ZoneOffset.UTC))
                .param("cost", ((java.math.BigDecimal) totals[1]).setScale(2, java.math.RoundingMode.HALF_UP)).update();
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("intg.pcso_feed WHERE enabled = 1 AND run_as_user_id IS NOT NULL", 3,
                "intg.pcso_feed_run WHERE status IN ('COMPLETED', 'REJECTIONS')", 9,
                "intg.pcso_feed_record WHERE feed_code = 'LOTTERY' AND status = 'POSTED'", 16,
                "intg.pcso_feed_record WHERE feed_code = 'CSIS' AND status = 'POSTED' AND target_kind = 'VOUCHER'", 10,
                "intg.pcso_feed_record WHERE feed_code = 'HRIS' AND status IN ('POSTED', 'RECORDED')", 8,
                "intg.pcso_feed_record WHERE status = 'REJECTED'", 3,
                "intg.pcso_feed_record WHERE status = 'RESOLVED'", 1,
                "ntf.sms_quota_alert WHERE alert_level = 'BUDGET_PCT'", 1);
    }
}
