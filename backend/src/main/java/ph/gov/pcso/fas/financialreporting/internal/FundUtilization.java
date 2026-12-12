package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Basis;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Kind;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Line;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * The fund utilization reports of TOR 6.4(6)-(8): the Prize, Charity and Operating Funds, each for a date range,
 * showing the fund balance at the start, its allocation (its share of the net receipts and its other income), its
 * utilization by purpose, the fund balance at the end, and its share of the net receipts against the share the law
 * sets.
 *
 * <p>PCSO's charter, RA 1169 Sec. 6 as amended by BP 42 (1979), divides the net receipts from sweepstakes and lotteries
 * into a Prize Fund (55%), a Charity Fund (30%) and the operating expenses and capital expenditures (15%); prizes
 * unclaimed within one year revert to the Charity Fund. The Charity Fund bears the contributions special laws mandate,
 * e.g. the share for PhilHealth under the Universal Health Care Act (RA 11223 Sec. 37 and its IRR). PCSO has not given
 * its own format (CL-017), so the lines below are a default built on the account groups of the Revised Chart of
 * Accounts for Government Corporations (COA Circular 2020-002); an approved statement layout with the code
 * {@code FUND_UTIL_PRIZE}, {@code FUND_UTIL_CHARITY} or {@code FUND_UTIL_OPERATING} replaces it from its effective
 * date, through the same proposal and approval as every statement layout. The legal shares and the accounts holding the
 * allocation are the approved setting {@value #KEY}; without one, the charter's shares and Income from Gaming
 * Operations are used.
 */
final class FundUtilization {

    static final String KEY = "fr.fund-utilization";
    static final String PREFIX = "FUND_UTIL_";
    static final String DEFAULT_BASIS = "RA 1169 Sec. 6 as amended by BP 42: net receipts to the Prize Fund 55%, the Charity Fund 30%, "
            + "operating expenses and capital expenditures 15%";
    /** Income from Gaming Operations (COA Circular 2020-002). */
    static final String GAMING_INCOME = "40202300";

    /** One fund: its legal share of the net receipts; {@code ceiling} when the share is a limit (the operating fund). */
    record FundRule(String fund, BigDecimal legalShare, Boolean ceiling) {
    }

    record Settings(String basis, List<String> allocationAccounts, List<FundRule> funds) {
    }

    static final Settings DEFAULT = new Settings(DEFAULT_BASIS, List.of(GAMING_INCOME), List.of(
            new FundRule("PRIZE", new BigDecimal("0.55"), false), new FundRule("CHARITY", new BigDecimal("0.30"), false),
            new FundRule("OPERATING", new BigDecimal("0.15"), true)));

    private FundUtilization() {
    }

    static Settings parse(String value, ObjectMapper json) {
        Settings s;
        try {
            s = json.readValue(value, Settings.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give JSON like {\"basis\": \"RA 1169 Sec. 6 ...\", \"allocationAccounts\": [\"40202300\"], "
                    + "\"funds\": [{\"fund\": \"PRIZE\", \"legalShare\": 0.55}, ...]}");
        }
        if (s.basis() == null || s.basis().isBlank()) {
            throw new IllegalArgumentException("Give the legal basis of the shares");
        }
        if (s.allocationAccounts() == null || s.allocationAccounts().isEmpty()
                || s.allocationAccounts().stream().anyMatch(c -> c == null || !c.trim().matches("4[0-9A-Z\\-]{0,29}"))) {
            throw new IllegalArgumentException("Name the income accounts (codes starting with 4) that hold each fund's share of the net receipts");
        }
        if (s.funds() == null || s.funds().isEmpty()) {
            throw new IllegalArgumentException("Give at least one fund and its legal share");
        }
        var seen = new HashSet<String>();
        var total = BigDecimal.ZERO;
        var funds = new ArrayList<FundRule>();
        for (var f : s.funds()) {
            if (f.fund() == null || f.fund().isBlank() || !seen.add(f.fund().trim().toUpperCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Each fund appears once, with its code");
            }
            if (f.legalShare() == null || f.legalShare().signum() <= 0 || f.legalShare().compareTo(BigDecimal.ONE) > 0) {
                throw new IllegalArgumentException(f.fund() + ": the legal share is a fraction above 0 and up to 1 (0.55 for 55%)");
            }
            total = total.add(f.legalShare());
            funds.add(new FundRule(f.fund().trim().toUpperCase(Locale.ROOT), f.legalShare(), Boolean.TRUE.equals(f.ceiling())));
        }
        if (total.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("The legal shares add up to more than 100%");
        }
        return new Settings(s.basis().trim(), s.allocationAccounts().stream().map(String::trim).toList(), funds);
    }

    static String code(String fund) {
        return PREFIX + fund.trim().toUpperCase(Locale.ROOT);
    }

    static String name(String fund) {
        return switch (fund) {
            case "PRIZE" -> "Statement of Prize Fund Utilization";
            case "CHARITY" -> "Statement of Charity Fund Utilization";
            case "OPERATING" -> "Statement of Operating Fund Utilization";
            default -> "Statement of Fund Utilization";
        };
    }

    private static Line header(int n, String label) {
        return new Line(n, label, Kind.HEADER, null, null, false);
    }

    private static Line accounts(int n, String label, boolean negate, Basis basis, String... codes) {
        return new Line(n, label, Kind.ACCOUNTS, List.of(codes), null, negate, basis);
    }

    private static Line total(int n, String label, Integer... lines) {
        return new Line(n, label, Kind.TOTAL, null, List.of(lines), false);
    }

    /** The default lines for {@code fund} (PRIZE, CHARITY or OPERATING). */
    static List<Line> defaultLines(String fund, BigDecimal legalShare) {
        var pct = legalShare.movePointRight(2).stripTrailingZeros().toPlainString() + "%";
        var l = new ArrayList<Line>();
        l.add(accounts(5, "Fund balance at the start of the period", true, Basis.OPENING, "3", "4", "5"));
        l.add(header(10, "Allocation"));
        switch (fund) {
            case "PRIZE" -> {
                l.add(accounts(11, "Share of the net receipts from sweepstakes and lotto sales (" + pct + ")", true, Basis.ACTIVITY, GAMING_INCOME));
                l.add(accounts(12, "Interest and other income of the fund", true, Basis.ACTIVITY, "4", "!" + GAMING_INCOME));
                l.add(total(19, "Total allocation", 11, 12));
                l.add(header(20, "Utilization"));
                l.add(accounts(21, "Prizes won by holders of winning tickets", false, Basis.ACTIVITY, "50206020"));
                l.add(accounts(22, "Documentary stamp tax", false, Basis.ACTIVITY, "50299140"));
                l.add(accounts(23, "Unclaimed prizes reverted to the Charity Fund", false, Basis.ACTIVITY, "50214090"));
                l.add(accounts(24, "Other charges to the fund", false, Basis.ACTIVITY, "5", "!50206020", "!50299140", "!50214090"));
                l.add(total(29, "Total utilization", 21, 22, 23, 24));
            }
            case "CHARITY" -> {
                l.add(accounts(11, "Share of the net receipts from sweepstakes and lotto sales (" + pct + ")", true, Basis.ACTIVITY, GAMING_INCOME));
                l.add(accounts(12, "Forfeited prizes", true, Basis.ACTIVITY, "40202310"));
                l.add(accounts(13, "Unclaimed prizes and unused operating fund received from the other funds", true, Basis.ACTIVITY, "40301050"));
                l.add(accounts(14, "Interest and other income of the fund", true, Basis.ACTIVITY, "4", "!" + GAMING_INCOME, "!40202310", "!40301050"));
                l.add(total(19, "Total allocation", 11, 12, 13, 14));
                l.add(header(20, "Utilization"));
                l.add(accounts(21, "Medical assistance and other charity programs", false, Basis.ACTIVITY, "50214120"));
                l.add(accounts(22, "Contributions to other agencies mandated by law (e.g. PhilHealth, RA 11223)", false, Basis.ACTIVITY, "50214990"));
                l.add(accounts(23, "Donations (ambulances, medical equipment and others)", false, Basis.ACTIVITY, "50299080"));
                l.add(accounts(24, "Documentary stamp tax", false, Basis.ACTIVITY, "50299140"));
                l.add(accounts(25, "Other charges to the fund", false, Basis.ACTIVITY, "5", "!50214120", "!50214990", "!50299080", "!50299140"));
                l.add(total(29, "Total utilization", 21, 22, 23, 24, 25));
            }
            default -> {
                l.add(accounts(11, "Share of the net receipts from sweepstakes and lotto sales (" + pct + ", printing costs included)", true,
                        Basis.ACTIVITY, GAMING_INCOME));
                l.add(accounts(12, "Interest and other income of the fund", true, Basis.ACTIVITY, "4", "!" + GAMING_INCOME));
                l.add(total(19, "Total allocation", 11, 12));
                l.add(header(20, "Utilization"));
                l.add(accounts(21, "Personnel services", false, Basis.ACTIVITY, "501"));
                l.add(accounts(22, "Maintenance and other operating expenses", false, Basis.ACTIVITY, "502", "!50214090"));
                l.add(accounts(23, "Financial expenses", false, Basis.ACTIVITY, "503"));
                l.add(accounts(24, "Direct costs", false, Basis.ACTIVITY, "504"));
                l.add(accounts(25, "Non-cash expenses (depreciation and others)", false, Basis.ACTIVITY, "505"));
                l.add(accounts(26, "Unused operating fund transferred to the Charity Fund", false, Basis.ACTIVITY, "50214090"));
                l.add(total(29, "Total utilization", 21, 22, 23, 24, 25, 26));
            }
        }
        l.add(total(30, "Excess/(deficiency) of allocation over utilization", 19, -29));
        l.add(accounts(31, "Other changes in the fund's equity", true, Basis.ACTIVITY, "3"));
        l.add(total(40, "Fund balance at the end of the period", 5, 30, 31));
        if ("OPERATING".equals(fund)) {
            l.add(header(50, "Memorandum: capital expenditures"));
            l.add(accounts(51, "Net additions to property, plant and equipment", false, Basis.ACTIVITY, "106"));
            l.add(accounts(52, "Net additions to intangible assets", false, Basis.ACTIVITY, "108"));
        }
        return l;
    }
}

/** Checks {@value FundUtilization#KEY} when proposed and at approval. */
@Component
class FundUtilizationSettingValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    FundUtilizationSettingValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return FundUtilization.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            FundUtilization.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
