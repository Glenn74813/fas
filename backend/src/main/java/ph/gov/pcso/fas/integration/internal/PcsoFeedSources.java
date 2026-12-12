package ph.gov.pcso.fas.integration.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Where a PCSO system feed is pulled from (increment 100). The connector asks the source for the message of one business
 * date in the feed's format and parses it the same way whichever source answers: the system's own HTTPS endpoint, or the
 * built-in simulator that stands in for it until PCSO supplies the interface (CL-033, CL-034, CL-047).
 */
interface PcsoFeedSource {

    /** SIMULATOR or HTTP. */
    String kind();

    /**
     * The message of {@code businessDate}, encoded in {@code format} (JSON or CSV).
     *
     * @param endpoint the system's address (HTTP source only)
     */
    String fetch(String feed, String format, String endpoint, LocalDate businessDate) throws Exception;
}

/**
 * The feed through the PCSO system's own HTTPS endpoint: {@code GET <endpoint>?businessDate=yyyy-mm-dd&format=json|csv},
 * with the key from the server's environment ({@code FAS_INTEGRATION_FEEDS_<FEED>_API_KEY}, sent as a bearer token; never
 * on a screen or in the database). A 2xx answer is the message; anything else fails the run, which is logged and retried
 * on the next schedule.
 */
@Component
class HttpPcsoFeedSource implements PcsoFeedSource {

    private final Environment env;
    private final boolean allowHttp;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    HttpPcsoFeedSource(Environment env, @Value("${fas.integration.feeds.allow-http:false}") boolean allowHttp) {
        this.env = env;
        this.allowHttp = allowHttp;
    }

    @Override
    public String kind() {
        return "HTTP";
    }

    @Override
    public String fetch(String feed, String format, String endpoint, LocalDate businessDate) throws Exception {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalStateException("No endpoint is set for the " + feed + " feed");
        }
        var base = URI.create(endpoint.trim());
        if (!"https".equalsIgnoreCase(base.getScheme()) && !(allowHttp && "http".equalsIgnoreCase(base.getScheme()))) {
            throw new IllegalStateException("The " + feed + " endpoint must use HTTPS");
        }
        var sep = endpoint.contains("?") ? "&" : "?";
        var uri = URI.create(endpoint.trim() + sep + "businessDate=" + businessDate + "&format="
                + URLEncoder.encode(format.toLowerCase(Locale.ROOT), StandardCharsets.UTF_8));
        var req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET()
                .header("Accept", "CSV".equals(format) ? "text/csv" : "application/json");
        var key = env.getProperty("fas.integration.feeds." + feed.toLowerCase(Locale.ROOT) + ".api-key", "");
        if (!key.isBlank()) {
            req.header("Authorization", "Bearer " + key.trim());
        }
        var res = http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() / 100 != 2) {
            throw new IllegalStateException("The " + feed + " endpoint answered HTTP " + res.statusCode());
        }
        return res.body();
    }
}

/**
 * SIMULATOR (demo): stands in for CSIS, the HRIS and the lottery sales system until PCSO supplies their interfaces. For each
 * business date it serves the same message every time (generated from the date), in the published format, with a few
 * records that are wrong on purpose (an unknown outlet or hospital, a letter above the limit, a payroll line that does not
 * add up) so the rejected-records queue can be shown. Refused unless {@code fas.integrations.allow-simulators=true} (never
 * in production). Every name and amount is "(demo)".
 */
@Component
@ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
class SimulatedPcsoSystems implements PcsoFeedSource {

    /** The master data the simulated systems refer to: outlets, game, branch, hospitals, office and employees. */
    record Profile(List<String> outlets, String game, String branch, List<String> hospitals, String office, List<String[]> employees) {
    }

    static final Profile DEMO = new Profile(List.of("AG-0101", "AG-0102", "AG-0103", "AG-0104"), "DEMO_LOTTO", "NCR-01",
            List.of("HOSP-0001", "HOSP-0002", "HOSP-0003"), "HO",
            List.of(new String[] {"EMP-0003", "Abel Field Auditor", "Field auditor"}, new String[] {"EMP-0004", "Bianca Events Officer", "Draw events officer"},
                    new String[] {"EMP-0005", "Carlo Outlet Inspector", "Outlet inspector"}, new String[] {"EMP-0006", "Diwa Marketing Officer", "Marketing officer"},
                    new String[] {"EMP-0007", "Edna Charity Nurse", "Charity program nurse"}, new String[] {"EMP-0008", "Fidel Agent Trainer", "Agent relations officer"}));

    private static final DateTimeFormatter COMPACT = DateTimeFormatter.BASIC_ISO_DATE;
    private static final List<String> ASSISTANCE = List.of("HOSPITAL_BILL", "MEDICINES", "DIALYSIS", "CHEMOTHERAPY", "LABORATORY", "IMPLANT");
    private static final List<String> INITIALS = List.of("J.D.", "M.S.", "R.C.", "A.L.", "E.B.", "T.G.", "L.V.");

    private final ObjectMapper json;
    private volatile Profile profile = DEMO;

    SimulatedPcsoSystems(ObjectMapper json) {
        this.json = json;
    }

    /** Test and demo hook: the master data the simulated messages refer to. */
    void profile(Profile p) {
        this.profile = p == null ? DEMO : p;
    }

    Profile profile() {
        return profile;
    }

    @Override
    public String kind() {
        return "SIMULATOR";
    }

    @Override
    public String fetch(String feed, String format, String endpoint, LocalDate businessDate) {
        var m = message(feed, businessDate);
        return "CSV".equals(format) ? PcsoFeedFormats.toCsv(m) : PcsoFeedFormats.toJson(json, m);
    }

    /** The message of the business date (the same every time). */
    PcsoFeedFormats.Message message(String feed, LocalDate d) {
        var p = profile;
        var records = switch (feed) {
            case "CSIS" -> csis(p, d);
            case "HRIS" -> hris(p, d);
            case "LOTTERY" -> lottery(p, d);
            default -> throw new IllegalArgumentException("No simulator for " + feed);
        };
        var total = BigDecimal.ZERO;
        for (var r : records) {
            var a = PcsoFeedFormats.amount(feed, r);
            total = total.add(a == null ? BigDecimal.ZERO : a);
        }
        var system = PcsoFeedFormats.format(feed).map(PcsoFeedFormats.FeedFormat::system).orElse(feed) + " (demo)";
        return new PcsoFeedFormats.Message(feed + "-" + d.format(COMPACT), system, d, d.plusDays(1).atTime(LocalTime.of(5, 30)).toInstant(ZoneOffset.ofHours(8)),
                records.size(), total.setScale(2, RoundingMode.HALF_UP), records);
    }

    private static Random random(String feed, LocalDate d) {
        return new Random(d.toEpochDay() * 31 + feed.hashCode());
    }

    private static String money(long centavos) {
        return BigDecimal.valueOf(centavos, 2).toPlainString();
    }

    private static Map<String, String> rec(String type, String id) {
        var m = new LinkedHashMap<String, String>();
        m.put("recordType", type);
        m.put("recordId", id);
        return m;
    }

    private List<Map<String, String>> lottery(Profile p, LocalDate d) {
        var rnd = random("LOTTERY", d);
        var day = d.format(COMPACT);
        var out = new ArrayList<Map<String, String>>();
        boolean even = d.toEpochDay() % 2 == 0;
        for (int i = 0; i < p.outlets().size(); i++) {
            var outlet = p.outlets().get(i);
            long gross = (5_000 + 250L * rnd.nextInt(80)) * 100;
            long commission = gross / 10; // 10% commission (demo)
            var r = rec("SALES", "S-" + day + "-" + outlet + "-" + p.game());
            r.put("outletCode", outlet);
            r.put("gameCode", p.game());
            r.put("drawDate", d.toString());
            r.put("drawNo", "D" + day);
            r.put("grossSales", money(gross));
            r.put("commission", money(commission));
            // on odd days the second outlet's net is misstated (rejected: it must be gross less commission)
            r.put("netDue", money(gross - commission + (!even && i == 1 ? 10_000 : 0)));
            out.add(r);
        }
        if (!p.outlets().isEmpty()) {
            long gross = 3_000_00;
            var r = rec("SALES", "S-" + day + "-" + p.outlets().getFirst() + "-" + p.game() + "-ADV");
            r.put("outletCode", p.outlets().getFirst());
            r.put("gameCode", p.game());
            r.put("drawDate", d.plusDays(2).toString());
            r.put("drawNo", "D" + d.plusDays(2).format(COMPACT));
            r.put("grossSales", money(gross));
            r.put("commission", money(gross / 10));
            r.put("netDue", money(gross - gross / 10));
            out.add(r);
        }
        if (even) {
            // an outlet the FAS does not have (rejected by the sales upload's checks)
            var r = rec("SALES", "S-" + day + "-AG-0199-" + p.game());
            r.put("outletCode", "AG-0199");
            r.put("gameCode", p.game());
            r.put("drawDate", d.toString());
            r.put("drawNo", "D" + day);
            r.put("grossSales", "2500.00");
            r.put("commission", "250.00");
            r.put("netDue", "2250.00");
            out.add(r);
        }
        String[][] prizes = {{"second prize", "4500.00"}, {"third prize", "600.00"}};
        for (int i = 0; i < prizes.length; i++) {
            var ref = "PZ-" + day + "-" + p.branch() + "-" + p.game() + "-" + (i + 1);
            var r = rec("PRIZE", ref);
            r.put("prizeRef", ref);
            r.put("gameCode", p.game());
            r.put("drawDate", d.toString());
            r.put("tier", prizes[i][0]);
            r.put("branchCode", p.branch());
            r.put("amount", prizes[i][1]);
            out.add(r);
        }
        return out;
    }

    private List<Map<String, String>> csis(Profile p, LocalDate d) {
        var rnd = random("CSIS", d);
        var day = d.format(COMPACT);
        var out = new ArrayList<Map<String, String>>();
        int letters = 3 + (int) (d.toEpochDay() % 2);
        for (int i = 0; i < letters; i++) {
            var gl = "GL-" + day + "-" + String.format("%03d", i + 1);
            var r = rec("GUARANTEE_LETTER", gl);
            r.put("glNo", gl);
            r.put("approvedOn", d.toString());
            r.put("payeeCode", p.hospitals().get(i % p.hospitals().size()));
            r.put("beneficiary", INITIALS.get((int) ((d.toEpochDay() + i) % INITIALS.size())));
            r.put("assistanceType", ASSISTANCE.get((int) ((d.toEpochDay() + i) % ASSISTANCE.size())));
            r.put("officeCode", p.office());
            r.put("amount", money((5_000 + 500L * rnd.nextInt(140)) * 100));
            r.put("approvedBy", "Charity Assistance Department (demo)");
            out.add(r);
        }
        if (d.toEpochDay() % 2 == 0) {
            // a hospital that is not in the FAS supplier master
            var gl = "GL-" + day + "-901";
            var r = rec("GUARANTEE_LETTER", gl);
            r.put("glNo", gl);
            r.put("approvedOn", d.toString());
            r.put("payeeCode", "HOSP-0999");
            r.put("payeeName", "Demo Provincial Hospital (not yet accredited)");
            r.put("beneficiary", "P.Q.");
            r.put("assistanceType", "HOSPITAL_BILL");
            r.put("officeCode", p.office());
            r.put("amount", "18000.00");
            r.put("approvedBy", "Charity Assistance Department (demo)");
            out.add(r);
        }
        if (d.toEpochDay() % 3 == 0) {
            // above the largest amount one letter may carry
            var gl = "GL-" + day + "-902";
            var r = rec("GUARANTEE_LETTER", gl);
            r.put("glNo", gl);
            r.put("approvedOn", d.toString());
            r.put("payeeCode", p.hospitals().getFirst());
            r.put("beneficiary", "K.R.");
            r.put("assistanceType", "IMPLANT");
            r.put("officeCode", p.office());
            r.put("amount", "750000.00");
            r.put("approvedBy", "Charity Assistance Department (demo)");
            out.add(r);
        }
        return out;
    }

    private List<Map<String, String>> hris(Profile p, LocalDate d) {
        var day = d.format(COMPACT);
        var out = new ArrayList<Map<String, String>>();
        // the day's employee master change, and on some days a new hire the FAS does not know yet
        if (!p.employees().isEmpty()) {
            var e = p.employees().get((int) (d.toEpochDay() % p.employees().size()));
            var r = rec("EMPLOYEE", "E-" + day + "-" + e[0]);
            r.put("employeeNo", e[0]);
            r.put("name", e[1]);
            r.put("officeCode", p.office());
            r.put("position", e[2]);
            r.put("employmentType", "PLANTILLA");
            r.put("status", "ACTIVE");
            out.add(r);
        }
        if (d.toEpochDay() % 5 == 0) {
            var no = "EMP-9" + d.format(DateTimeFormatter.ofPattern("MMdd"));
            var r = rec("EMPLOYEE", "E-" + day + "-" + no);
            r.put("employeeNo", no);
            r.put("name", "New Hire " + d.format(DateTimeFormatter.ofPattern("MMdd")) + " (demo)");
            r.put("officeCode", p.office());
            r.put("position", "Administrative aide (demo)");
            r.put("employmentType", "CONTRACT_OF_SERVICE");
            r.put("status", "ACTIVE");
            out.add(r);
        }
        boolean monthEnd = d.equals(d.withDayOfMonth(d.lengthOfMonth()));
        if (d.getDayOfMonth() == 15 || monthEnd) {
            var period = d.getYear() + "-" + String.format("%02d", d.getMonthValue()) + (d.getDayOfMonth() == 15 ? "-A" : "-B");
            for (int i = 0; i < p.employees().size(); i++) {
                var e = p.employees().get(i);
                long basic = (15_000L + 2_500L * i) * 100;
                long pera = 1_000_00;
                long gross = basic + pera;
                long tax = basic * 8 / 100;           // demo rates, not the BIR table
                long gsis = basic * 9 / 100;          // GSIS personal share 9% (RA 8291)
                long philhealth = basic * 25 / 1000;  // demo: half of 5%
                long pagibig = 100_00;                // demo: half of 200
                long net = gross - tax - gsis - philhealth - pagibig;
                var r = rec("PAYROLL", "P-" + period + "-" + e[0]);
                r.put("employeeNo", e[0]);
                r.put("payPeriod", period);
                r.put("officeCode", p.office());
                r.put("basicPay", money(basic));
                r.put("pera", money(pera));
                r.put("grossPay", money(gross));
                r.put("withholdingTax", money(tax));
                r.put("gsis", money(gsis));
                r.put("philhealth", money(philhealth));
                r.put("pagibig", money(pagibig));
                // the last line's net pay does not add up (rejected)
                r.put("netPay", money(net + (i == p.employees().size() - 1 ? 50_00 : 0)));
                out.add(r);
            }
        }
        if (d.getDayOfMonth() == 10) {
            var month = d.minusMonths(1);
            var forMonth = month.getYear() + "-" + String.format("%02d", month.getMonthValue());
            String[][] agencies = {{"BIR", "38400.00"}, {"GSIS", "43200.00"}, {"PHILHEALTH", "12000.00"}, {"PAGIBIG", "2400.00"}};
            for (var a : agencies) {
                var r = rec("REMITTANCE", "R-" + forMonth + "-" + a[0]);
                r.put("agency", a[0]);
                r.put("forMonth", forMonth);
                r.put("officeCode", p.office());
                r.put("reference", "ADA-" + day + "-" + a[0]);
                r.put("amount", a[1]);
                out.add(r);
            }
        }
        return out;
    }
}
