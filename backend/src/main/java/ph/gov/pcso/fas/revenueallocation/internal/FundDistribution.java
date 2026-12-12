package ph.gov.pcso.fas.revenueallocation.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * The approved further distribution of each fund ({@value #KEY}, TOR 19.9): a fund's allocation is split into the
 * parts the Board approved, e.g. the Charity Fund into the contributions the laws mandate and the charity programs.
 * Pure. Entry: {@code {"fund":"CHARITY","basis":"...","parts":[{"code":"PHILHEALTH","name":"...","rate":0.5}, ...]}};
 * the rates of a fund add up to exactly 1, and the rounding difference goes to the largest part.
 */
final class FundDistributionRules {

    static final String KEY = "rev.fund-distribution";
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_]{0,29}$");

    record Part(String code, String name, BigDecimal rate) {
    }

    record Entry(String fund, String basis, List<Part> parts) {
    }

    private FundDistributionRules() {
    }

    static List<Entry> parse(String json, ObjectMapper mapper, List<String> problems) {
        List<Entry> entries;
        try {
            entries = mapper.readValue(json, new TypeReference<List<Entry>>() {
            });
        } catch (Exception e) {
            problems.add(KEY + " must be a JSON list of {fund, basis, parts[{code, name, rate}]}");
            return List.of();
        }
        var funds = new HashSet<String>();
        for (var e : entries) {
            var f = e.fund() == null ? "" : e.fund().trim().toUpperCase(Locale.ROOT);
            if (f.isEmpty()) {
                problems.add("Every entry needs a fund");
                continue;
            }
            if (!funds.add(f)) {
                problems.add(f + ": the fund appears more than once");
            }
            if (e.parts() == null || e.parts().isEmpty()) {
                problems.add(f + ": at least one part is required");
                continue;
            }
            var codes = new HashSet<String>();
            var total = BigDecimal.ZERO;
            for (var p : e.parts()) {
                if (p.code() == null || !CODE.matcher(p.code()).matches()) {
                    problems.add(f + ": every part needs a code of capital letters, digits and '_' (up to 30)");
                    continue;
                }
                if (p.name() == null || p.name().isBlank()) {
                    problems.add(f + " " + p.code() + ": the part needs a name");
                }
                if (!codes.add(p.code())) {
                    problems.add(f + " " + p.code() + ": the part appears more than once");
                }
                if (p.rate() == null || p.rate().signum() <= 0) {
                    problems.add(f + " " + p.code() + ": the rate must be positive");
                    continue;
                }
                total = total.add(p.rate());
            }
            if (total.compareTo(BigDecimal.ONE) != 0) {
                problems.add(f + ": the rates add up to " + total.toPlainString() + ", not 1");
            }
        }
        return entries;
    }

    /** The amount split over the parts, to the centavo; the parts always add up to the amount. */
    static List<BigDecimal> split(BigDecimal amount, List<Part> parts) {
        var out = new ArrayList<BigDecimal>();
        var sum = BigDecimal.ZERO;
        int largest = 0;
        for (int i = 0; i < parts.size(); i++) {
            var v = amount.multiply(parts.get(i).rate()).setScale(2, RoundingMode.HALF_UP);
            out.add(v);
            sum = sum.add(v);
            if (parts.get(i).rate().compareTo(parts.get(largest).rate()) > 0) {
                largest = i;
            }
        }
        out.set(largest, out.get(largest).add(amount.setScale(2, RoundingMode.HALF_UP).subtract(sum)));
        return out;
    }
}

@Component
class FundDistributionValidator implements ConfigValueValidator {

    private final ObjectMapper mapper;
    private final OrgDirectory org;

    FundDistributionValidator(ObjectMapper mapper, OrgDirectory org) {
        this.mapper = mapper;
        this.org = org;
    }

    @Override
    public boolean supports(String key) {
        return FundDistributionRules.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        for (var e : FundDistributionRules.parse(value, mapper, problems)) {
            if (e.fund() != null && !e.fund().isBlank() && !org.fundIsActive(e.fund().trim().toUpperCase(Locale.ROOT))) {
                problems.add(e.fund() + " is not an active fund");
            }
        }
        return problems;
    }
}

/**
 * Further distribution of each fund's allocation (TOR 19.9): the funds' shares of the drawn sales, per period and
 * area, region or branch as in the allocation report (TOR 19.3), each split by the distribution approved for the
 * fund on the period's last day. A fund with no approved distribution is shown whole, as not distributed.
 */
@Service
class FundDistribution {

    private final SalesService sales;
    private final ConfigLookup config;
    private final ObjectMapper mapper;
    private final AuditTrail audit;

    FundDistribution(SalesService sales, ConfigLookup config, ObjectMapper mapper, AuditTrail audit) {
        this.sales = sales;
        this.config = config;
        this.mapper = mapper;
        this.audit = audit;
    }

    /** {@code partCode} null: the fund has no approved distribution on the period's last day. */
    record Row(String period, String areaCode, String regionCode, String branchCode, String fundCode, String partCode, String partName,
            BigDecimal rate, BigDecimal amount, String basis) {
    }

    record FundTotal(String fundCode, BigDecimal allocated, BigDecimal distributed, BigDecimal notDistributed) {
    }

    record Report(LocalDate from, LocalDate to, String level, String period, List<Row> rows, List<FundTotal> funds, boolean balanced) {
    }

    @Transactional(readOnly = true)
    public Report report(LocalDate from, LocalDate to, String level, String period) {
        var alloc = sales.allocation(from, to, level, null, ReportingDimensions.By.ALL, period);
        var groups = new TreeMap<String, BigDecimal>();
        var keys = new LinkedHashMap<String, String[]>();
        for (var r : alloc.rows()) {
            var k = r.period() + "|" + r.areaCode() + "|" + r.regionCode() + "|" + r.branchCode() + "|" + r.fundCode();
            keys.putIfAbsent(k, new String[] {r.period(), r.areaCode(), r.regionCode(), r.branchCode(), r.fundCode()});
            groups.merge(k, r.gross(), BigDecimal::add);
        }
        var cache = new LinkedHashMap<LocalDate, List<FundDistributionRules.Entry>>();
        var rows = new ArrayList<Row>();
        var allocated = new TreeMap<String, BigDecimal>();
        var distributed = new TreeMap<String, BigDecimal>();
        groups.forEach((k, amount) -> {
            var g = keys.get(k);
            var asOf = lastDay(g[0], alloc.to());
            var entry = cache.computeIfAbsent(asOf, this::entries).stream()
                    .filter(e -> e.fund().trim().equalsIgnoreCase(g[4])).findFirst();
            allocated.merge(g[4], amount, BigDecimal::add);
            if (entry.isEmpty()) {
                rows.add(new Row(g[0], g[1], g[2], g[3], g[4], null, null, null, amount, null));
                return;
            }
            var parts = entry.get().parts();
            var split = FundDistributionRules.split(amount, parts);
            for (int i = 0; i < parts.size(); i++) {
                rows.add(new Row(g[0], g[1], g[2], g[3], g[4], parts.get(i).code(), parts.get(i).name(), parts.get(i).rate(), split.get(i),
                        entry.get().basis()));
                distributed.merge(g[4], split.get(i), BigDecimal::add);
            }
        });
        var funds = allocated.entrySet().stream().map(e -> {
            var d = distributed.getOrDefault(e.getKey(), BigDecimal.ZERO);
            return new FundTotal(e.getKey(), e.getValue(), d, e.getValue().subtract(d));
        }).toList();
        var total = rows.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Report(alloc.from(), alloc.to(), alloc.level(), alloc.period(), rows, funds,
                total.compareTo(alloc.reconciliation().allocatedGross()) == 0);
    }

    /** The report as a CSV file (audited: it leaves the system). */
    @Transactional(readOnly = true)
    public byte[] csv(LocalDate from, LocalDate to, String level, String period) {
        var r = report(from, to, level, period);
        var sb = new StringBuilder("Period,Area,Region,Branch,Fund,Part,Part name,Rate,Amount,Basis\n");
        for (var x : r.rows()) {
            sb.append(String.join(",", RevCsv.cell(x.period() == null ? r.from() + " to " + r.to() : x.period()), RevCsv.cell(x.areaCode()),
                    RevCsv.cell(x.regionCode()), RevCsv.cell(x.branchCode()), RevCsv.cell(x.fundCode()),
                    RevCsv.cell(x.partCode() == null ? "NOT DISTRIBUTED" : x.partCode()), RevCsv.cell(x.partName()),
                    x.rate() == null ? "" : x.rate().toPlainString(), x.amount().setScale(2, RoundingMode.HALF_UP).toPlainString(), RevCsv.cell(x.basis())))
                    .append('\n');
        }
        audit.record(AuditEntry.of(GameService.MODULE, "reports", "FUND_DISTRIBUTION_DOWNLOADED").object("FundDistribution", r.from() + ".." + r.to())
                .after(Map.of("level", r.level(), "period", r.period(), "rows", r.rows().size())).build());
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private List<FundDistributionRules.Entry> entries(LocalDate date) {
        return config.effective(FundDistributionRules.KEY, date).map(v -> FundDistributionRules.parse(v.value(), mapper, new ArrayList<>()))
                .orElse(List.of());
    }

    /** The last day of the period, within the report's range: the date the distribution in force is read for. */
    static LocalDate lastDay(String period, LocalDate to) {
        if (period == null) {
            return to;
        }
        if (period.length() == 7) {
            var end = YearMonth.parse(period).atEndOfMonth();
            return end.isAfter(to) ? to : end;
        }
        return LocalDate.parse(period);
    }

    Optional<FundDistributionRules.Entry> inForce(String fund, LocalDate date) {
        return entries(date).stream().filter(e -> e.fund().trim().equalsIgnoreCase(fund)).findFirst();
    }
}

/** CSV cells for the revenue reports: quoted when needed, a leading = + - @ neutralised so no spreadsheet runs it. */
final class RevCsv {

    private RevCsv() {
    }

    static String cell(String v) {
        if (v == null) {
            return "";
        }
        var s = v;
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
