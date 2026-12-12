package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Basis;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Kind;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Line;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * The four statements TOR 6.4 names for a government corporation (statement of financial position, of comprehensive
 * income, of changes in equity and of cash flows), laid out on the account groups of the Revised Chart of Accounts for
 * Government Corporations (COA Circular 2020-002). They need no approved layout: the lines are fixed here and computed
 * by the same engine as the approved statements, so the figures, comparatives, printing and spreadsheet export agree
 * with them. PCSO's own approved layouts stay on the financial statements page.
 *
 * <p>A fifth, the statement of profit or loss in the categories of PFRS 18 (effective 1 January 2027, replacing PAS 1),
 * shows operating profit and profit before financing and income taxes: the accounts of income and expenses PCSO
 * classifies in the investing and financing categories (PFRS 18 ¶47-65) are in setting {@value #PFRS18_KEY}; the rest,
 * except income tax, is operating.
 */
@Service
class CoaStatements {

    /**
     * Cash is the chart's cash and cash-equivalent group, the same accounts as the cash line of the statement of
     * financial position, so the cash flows end at that line (the approved layouts use fr.cash-accounts instead).
     */
    static final Set<String> COA_CASH = Set.of("101");
    static final LocalDate SINCE = LocalDate.of(2020, 1, 1);

    record Definition(String code, String name, String basis) {
    }

    private record Fixed(String code, String name, Statement.Basis basis, List<Line> lines, List<StatementLayout.Column> columns, List<String> checked) {
    }

    private static final String[] OTHER_EQUITY = {"302", "303", "305", "308", "309", "311", "312", "313", "314", "315"};

    static final String PFRS18_KEY = "fr.pfrs18-categories";

    /** The accounts of the investing and financing categories (PFRS 18 ¶53, ¶59). */
    record Pfrs18(List<String> investing, List<String> financing, String basis) {
    }

    private final StatementService statements;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final BusinessClock clock;

    CoaStatements(StatementService statements, ConfigLookup config, ObjectMapper json, BusinessClock clock) {
        this.statements = statements;
        this.config = config;
        this.json = json;
        this.clock = clock;
    }

    static Pfrs18 parsePfrs18(String value, ObjectMapper json) {
        Pfrs18 p;
        try {
            p = json.readValue(value, Pfrs18.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give JSON like {\"investing\": [\"40202210\"], \"financing\": [\"50301020\"], \"basis\": \"...\"}");
        }
        var investing = p.investing() == null ? List.<String>of() : p.investing();
        var financing = p.financing() == null ? List.<String>of() : p.financing();
        if (p.basis() == null || p.basis().isBlank()) {
            throw new IllegalArgumentException("Give the basis of the classification");
        }
        for (var c : concat(investing, financing)) {
            if (c == null || !c.matches("[45]\\d{2,7}")) {
                throw new IllegalArgumentException("Each code is an income (4...) or expense (5...) account or group of the chart");
            }
            if (c.equals(INCOME_TAX)) {
                throw new IllegalArgumentException("Income tax has its own category (PFRS 18 ¶67)");
            }
        }
        for (var c : investing) {
            if (financing.contains(c)) {
                throw new IllegalArgumentException(c + " is in one category only");
            }
        }
        return new Pfrs18(investing, financing, p.basis());
    }

    private static List<String> concat(List<String> a, List<String> b) {
        var out = new ArrayList<String>(a);
        out.addAll(b);
        return out;
    }

    List<Definition> list() {
        statements.requireRead();
        return all().stream().map(f -> new Definition(f.code(), f.name(), f.basis().name())).toList();
    }

    StatementService.Report run(String code, int yearNo, int periodNo, String fund, int compareYears) {
        return run(code, yearNo, periodNo, fund, compareYears, ph.gov.pcso.fas.organization.ReportingDimensions.By.ALL);
    }

    /** For the offices under a unit of a reporting dimension (TOR 1.2, 1.4); the heading names it ({@code coverage}). */
    StatementService.Report run(String code, int yearNo, int periodNo, String fund, int compareYears, ph.gov.pcso.fas.organization.ReportingDimensions.By dimension) {
        var f = all().stream().filter(x -> x.code().equals(code.toUpperCase(Locale.ROOT))).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Statement " + code));
        var r = statements.runFixed(f.code(), f.name(), f.basis(), f.lines(), f.columns(), SINCE, yearNo, periodNo, fund, compareYears, COA_CASH, dimension);
        return trim(r, f.checked());
    }

    /**
     * Leaves out account lines that are nothing in every year shown, and a component of equity that is nothing
     * throughout; reports only the accounts the statement is meant to hold that no line takes.
     */
    private static StatementService.Report trim(StatementService.Report r, List<String> checked) {
        var keep = new ArrayList<Integer>();
        for (int i = 0; i < r.lines().size(); i++) {
            var l = r.lines().get(i);
            var zero = l.kind() == Kind.ACCOUNTS && isZero(l.amount());
            for (var c : r.comparatives()) {
                zero &= isZero(c.amounts().get(i));
            }
            if (!r.columnAmounts().isEmpty() && r.columnAmounts().get(i) != null) {
                zero &= r.columnAmounts().get(i).stream().allMatch(CoaStatements::isZero);
            }
            if (!zero) {
                keep.add(i);
            }
        }
        var columns = new ArrayList<Integer>();
        for (int c = 0; c < r.columns().size(); c++) {
            final int k = c;
            if (r.columnAmounts().stream().anyMatch(row -> row != null && !isZero(row.get(k)))) {
                columns.add(c);
            }
        }
        var lines = keep.stream().map(i -> r.lines().get(i)).toList();
        var comparatives = r.comparatives().stream().map(c -> new StatementService.Comparative(c.yearNo(), c.periodName(), c.asOf(),
                keep.stream().map(i -> c.amounts().get(i)).toList())).toList();
        var byColumn = r.columnAmounts().isEmpty() ? List.<List<BigDecimal>>of()
                : keep.stream().map(i -> {
                    var row = r.columnAmounts().get(i);
                    return row == null ? null : columns.stream().map(row::get).toList();
                }).toList();
        var unmapped = r.unmappedAccounts().stream().filter(a -> checked.stream().anyMatch(a::startsWith)).toList();
        return new StatementService.Report(r.code(), r.name(), r.basis(), r.periodName(), r.asOf(), r.fundCode(), r.layoutEffectiveFrom(), lines, unmapped,
                comparatives, columns.stream().map(r.columns()::get).toList(), byColumn, r.coverage());
    }

    private static boolean isZero(BigDecimal v) {
        return v == null || v.signum() == 0;
    }

    /** The lines of one of these statements, for the date-driven reports (TOR 6.1, 6.3). */
    java.util.Optional<StatementService.LayoutDef> definition(String code) {
        return all().stream().filter(x -> x.code().equals(code.toUpperCase(Locale.ROOT))).findFirst()
                .map(f -> new StatementService.LayoutDef(f.code(), f.name(), f.basis(), f.lines(), SINCE, "COA"));
    }

    /** The component columns of one of these statements (the components of equity of COA_SCE); none for the others. */
    List<StatementLayout.Column> columnsOf(String code) {
        return all().stream().filter(x -> x.code().equals(code.toUpperCase(Locale.ROOT))).findFirst().map(Fixed::columns).orElse(List.of());
    }

    private List<Fixed> all() {
        var categories = config.effective(PFRS18_KEY, clock.today()).map(v -> parsePfrs18(v.value(), json))
                .orElse(new Pfrs18(List.of(), List.of(), ""));
        return List.of(position(), income(), equity(), cash(), pfrs18(categories));
    }

    // --- the layouts ---

    /** Income tax expense (current and deferred) of the COA chart: shown on its own line, not among operating expenses (PAS 1 ¶82(d)). */
    static final String INCOME_TAX = "50215040";

    private static Line header(int n, String label) {
        return new Line(n, label, Kind.HEADER, null, null, false);
    }

    private static Line accounts(int n, String label, boolean negate, String... codes) {
        return new Line(n, label, Kind.ACCOUNTS, List.of(codes), null, negate);
    }

    private static Line accounts(int n, String label, boolean negate, Basis basis, Integer column, String... codes) {
        return new Line(n, label, Kind.ACCOUNTS, List.of(codes), null, negate, basis, column);
    }

    private static Line total(int n, String label, Integer... lines) {
        return new Line(n, label, Kind.TOTAL, null, List.of(lines), false);
    }

    private static Fixed position() {
        var l = new ArrayList<Line>();
        l.add(header(1, "ASSETS"));
        l.add(header(2, "Current Assets"));
        l.add(accounts(10, "Cash and cash equivalents", false, "101"));
        l.add(accounts(11, "Investments", false, "102"));
        l.add(accounts(12, "Receivables, net", false, "103"));
        l.add(accounts(13, "Inventories", false, "104"));
        l.add(accounts(14, "Non-current assets held for sale", false, "111"));
        l.add(accounts(15, "Other current assets", false, "199"));
        l.add(total(19, "Total Current Assets", 10, 11, 12, 13, 14, 15));
        l.add(header(20, "Non-Current Assets"));
        l.add(accounts(21, "Investment property, net", false, "105"));
        l.add(accounts(22, "Property, plant and equipment, net", false, "106"));
        l.add(accounts(23, "Biological assets", false, "107"));
        l.add(accounts(24, "Intangible assets, net", false, "108"));
        l.add(accounts(25, "International reserves", false, "109"));
        l.add(accounts(26, "Non-international reserves foreign assets", false, "110"));
        l.add(accounts(27, "Deferred tax assets", false, "112"));
        l.add(total(29, "Total Non-Current Assets", 21, 22, 23, 24, 25, 26, 27));
        l.add(total(30, "TOTAL ASSETS", 19, 29));
        l.add(header(40, "LIABILITIES"));
        l.add(header(41, "Current Liabilities"));
        l.add(accounts(42, "Financial liabilities", true, "201"));
        l.add(accounts(43, "Inter-agency payables", true, "202"));
        l.add(accounts(44, "Intra-agency payables", true, "203"));
        l.add(accounts(45, "Trust liabilities", true, "204"));
        l.add(accounts(46, "Deferred credits/unearned income", true, "205"));
        l.add(accounts(47, "Other payables", true, "299"));
        l.add(total(49, "Total Current Liabilities", 42, 43, 44, 45, 46, 47));
        l.add(header(50, "Non-Current Liabilities"));
        l.add(accounts(51, "Provisions", true, "206"));
        l.add(accounts(52, "Currency issued", true, "207"));
        l.add(accounts(53, "Deposit liabilities", true, "208"));
        l.add(accounts(54, "Deferred tax liabilities", true, "209"));
        l.add(total(59, "Total Non-Current Liabilities", 51, 52, 53, 54));
        l.add(total(60, "TOTAL LIABILITIES", 49, 59));
        l.add(header(70, "EQUITY"));
        l.add(accounts(71, "Government equity", true, "301"));
        // income and expenses not yet closed belong to the retained earnings
        l.add(accounts(72, "Retained earnings/(deficit)", true, "307", "4", "5"));
        l.add(accounts(73, "Other components of equity", true, OTHER_EQUITY));
        l.add(total(79, "TOTAL EQUITY", 71, 72, 73));
        l.add(total(80, "TOTAL LIABILITIES AND EQUITY", 60, 79));
        return new Fixed("COA_SFP", "Statement of Financial Position", Statement.Basis.BALANCE, l, List.of(), List.of("1", "2", "3", "4", "5"));
    }

    private static Fixed income() {
        var l = new ArrayList<Line>();
        l.add(header(1, "Income"));
        l.add(accounts(10, "Tax revenue", true, "401"));
        l.add(accounts(11, "Service and business income", true, "402"));
        l.add(accounts(12, "Assistance and subsidy", true, "403"));
        l.add(accounts(13, "Shares, grants and donations", true, "404"));
        l.add(accounts(14, "Gains", true, "405"));
        l.add(accounts(15, "Other non-operating income", true, "406"));
        l.add(total(19, "Total Income", 10, 11, 12, 13, 14, 15));
        l.add(header(20, "Expenses"));
        l.add(accounts(21, "Personnel services", false, "501"));
        l.add(accounts(22, "Maintenance and other operating expenses", false, "502", "!" + INCOME_TAX));
        l.add(accounts(23, "Financial expenses", false, "503"));
        l.add(accounts(24, "Direct costs", false, "504"));
        l.add(accounts(25, "Non-cash expenses", false, "505"));
        l.add(total(29, "Total Expenses", 21, 22, 23, 24, 25));
        l.add(total(31, "INCOME/(LOSS) BEFORE INCOME TAX", 19, -29));
        l.add(accounts(32, "Income tax expense/(benefit)", false, INCOME_TAX));
        l.add(total(33, "NET INCOME/(LOSS)", 31, -32));
        // other comprehensive income (PAS 1 ¶82A): the revaluation surplus is never reclassified to profit or loss (PAS 16
        // ¶41); the fair value changes of debt investments at FVOCI are, on derecognition (PFRS 9 ¶5.7.10)
        l.add(header(34, "Other comprehensive income"));
        l.add(accounts(35, "Items that will not be reclassified to profit or loss: revaluation surplus", true, "302"));
        l.add(accounts(36, "Items that may be reclassified to profit or loss: fair value changes of investments at FVOCI", true, "305"));
        l.add(total(39, "Total other comprehensive income/(loss)", 35, 36));
        l.add(total(40, "TOTAL COMPREHENSIVE INCOME/(LOSS) FOR THE PERIOD", 33, 39));
        return new Fixed("COA_SCI", "Statement of Comprehensive Income", Statement.Basis.ACTIVITY, l, List.of(), List.of("4", "5"));
    }

    private static Fixed equity() {
        var columns = List.of(new StatementLayout.Column("Government Equity", List.of("301")),
                new StatementLayout.Column("Retained Earnings/(Deficit)", List.of("307", "4", "5")),
                new StatementLayout.Column("Other Components of Equity", List.of(OTHER_EQUITY)));
        var l = new ArrayList<Line>();
        l.add(accounts(10, "Balance at the start of the year", true, Basis.OPENING, null, "3", "4", "5"));
        l.add(header(20, "Changes in equity for the period"));
        l.add(accounts(21, "Net income/(loss) for the period", true, Basis.ACTIVITY, 1, "4", "5"));
        l.add(accounts(22, "Additional government equity, dividends and other changes", true, Basis.ACTIVITY, null, "3", "!302", "!305"));
        l.add(accounts(23, "Other comprehensive income for the period", true, Basis.ACTIVITY, null, "302", "305"));
        l.add(total(29, "Total changes in equity", 21, 22, 23));
        l.add(total(30, "Balance at the end of the period", 10, 29));
        return new Fixed("COA_SCE", "Statement of Changes in Equity", Statement.Basis.BALANCE, l, columns, List.of());
    }

    private static Fixed cash() {
        var l = new ArrayList<Line>();
        l.add(header(1, "CASH FLOWS FROM OPERATING ACTIVITIES"));
        l.add(accounts(10, "Collection of revenue/income", false, "4"));
        l.add(accounts(11, "Collection of receivables", false, "103"));
        l.add(accounts(12, "Trust receipts and remittances", false, "204"));
        l.add(accounts(13, "Receipt of deferred credits/unearned income", false, "205"));
        l.add(accounts(14, "Payment of expenses", false, "5"));
        l.add(accounts(15, "Payment of payables", false, "20101", "20104", "20105", "20106", "20107", "20109", "20199", "202", "203", "299"));
        l.add(accounts(16, "Purchase of inventories", false, "104"));
        l.add(accounts(17, "Advances, prepayments and deposits", false, "199"));
        l.add(accounts(18, "Other operating receipts/(payments)", false, "206", "207", "208", "209", "109", "110", "112"));
        l.add(total(19, "Net Cash Provided by/(Used in) Operating Activities", 10, 11, 12, 13, 14, 15, 16, 17, 18));
        l.add(header(20, "CASH FLOWS FROM INVESTING ACTIVITIES"));
        l.add(accounts(21, "Placement/(maturity) of investments", false, "102"));
        l.add(accounts(22, "Acquisition of investment property", false, "105"));
        l.add(accounts(23, "Acquisition of property, plant and equipment", false, "106"));
        l.add(accounts(24, "Acquisition of biological assets", false, "107"));
        l.add(accounts(25, "Acquisition of intangible assets", false, "108"));
        l.add(accounts(26, "Proceeds from sale of non-current assets held for sale", false, "111"));
        l.add(total(29, "Net Cash Provided by/(Used in) Investing Activities", 21, 22, 23, 24, 25, 26));
        l.add(header(30, "CASH FLOWS FROM FINANCING ACTIVITIES"));
        l.add(accounts(31, "Proceeds from/(repayment of) loans and borrowings", false, "20102", "20108"));
        l.add(accounts(32, "Capital contributions from the National Government", false, "301"));
        l.add(accounts(33, "Payment of dividends to the National Government", false, "307"));
        l.add(accounts(34, "Other equity transactions", false, OTHER_EQUITY));
        l.add(total(39, "Net Cash Provided by/(Used in) Financing Activities", 31, 32, 33, 34));
        l.add(total(40, "NET INCREASE/(DECREASE) IN CASH AND CASH EQUIVALENTS", 19, 29, 39));
        l.add(accounts(41, "Cash and cash equivalents, start of the year", false, Basis.OPENING, null, "101"));
        l.add(total(50, "CASH AND CASH EQUIVALENTS, END OF THE PERIOD", 40, 41));
        return new Fixed("COA_SCF", "Statement of Cash Flows", Statement.Basis.CASH_FLOW, l, List.of(), List.of("1", "2", "3", "4", "5"));
    }

    /**
     * Profit or loss in the PFRS 18 categories (¶47-68): operating (the rest), investing and financing (the accounts in
     * the setting), income tax; with the two required subtotals, operating profit and profit before financing and income
     * taxes (¶69).
     */
    private static Fixed pfrs18(Pfrs18 p) {
        var special = new ArrayList<String>();
        p.investing().forEach(c -> special.add("!" + c));
        p.financing().forEach(c -> special.add("!" + c));
        special.add("!" + INCOME_TAX);
        var l = new ArrayList<Line>();
        l.add(header(1, "Operating category"));
        l.add(accounts(10, "Revenue and other operating income", true, concat(List.of("4"), special).toArray(String[]::new)));
        l.add(accounts(11, "Operating expenses", false, concat(List.of("5"), special).toArray(String[]::new)));
        l.add(total(19, "OPERATING PROFIT/(LOSS)", 10, -11));
        l.add(header(20, "Investing category"));
        if (!p.investing().isEmpty()) {
            l.add(accounts(21, "Income and expenses from investments", true, p.investing().toArray(String[]::new)));
        }
        l.add(total(29, "PROFIT/(LOSS) BEFORE FINANCING AND INCOME TAXES", p.investing().isEmpty() ? new Integer[] {19} : new Integer[] {19, 21}));
        l.add(header(30, "Financing category"));
        if (!p.financing().isEmpty()) {
            l.add(accounts(31, "Income and expenses from financing", true, p.financing().toArray(String[]::new)));
        }
        l.add(total(39, "PROFIT/(LOSS) BEFORE INCOME TAX", p.financing().isEmpty() ? new Integer[] {29} : new Integer[] {29, 31}));
        l.add(accounts(40, "Income tax expense/(benefit)", false, INCOME_TAX));
        l.add(total(49, "PROFIT/(LOSS) FOR THE PERIOD", 39, -40));
        return new Fixed("PFRS18_SPL", "Statement of Profit or Loss (PFRS 18 categories)", Statement.Basis.ACTIVITY, l, List.of(), List.of("4", "5"));
    }
}

/** Checks the PFRS 18 categories when proposed and at approval. */
@Component
class Pfrs18CategoriesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    Pfrs18CategoriesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return CoaStatements.PFRS18_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            CoaStatements.parsePfrs18(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}

@RestController
class CoaStatementController {

    private final CoaStatements coa;

    CoaStatementController(CoaStatements coa) {
        this.coa = coa;
    }

    @GetMapping("/api/v1/reports/coa-statements")
    public List<CoaStatements.Definition> list() {
        return coa.list();
    }

    @GetMapping("/api/v1/reports/coa-statements/{code}")
    public StatementService.Report run(@PathVariable String code, @RequestParam int year, @RequestParam int period,
            @RequestParam(required = false) String fund, @RequestParam(defaultValue = "0") int compareYears,
            @RequestParam(required = false) java.util.UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return coa.run(code, year, period, fund, compareYears, new ph.gov.pcso.fas.organization.ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }
}
