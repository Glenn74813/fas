package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Statement of sources and application of funds (TOR 15.2), for each fund (operating, charity, prize) and any period:
 * the fund's cash at the start; where its cash came from (sources: the accounts credited against cash, e.g. sales and
 * collections, interest, transfers from other funds) and what it was applied to (applications: the accounts debited
 * against cash, e.g. prizes, charity assistance, suppliers, salaries, transfers to other funds); and its cash at the end.
 * Read from the posted journals (direct method): cash is what the approved setting {@value FundSourcesCashAccounts#KEY}
 * names (placeholder until PCSO's list is approved: every account under Cash and Cash Equivalents, UACS 101, and the cash
 * accounts of PCSO's bank accounts), and the statement names the setting in force; movements between cash accounts of the same fund (deposits, transfers
 * between banks) are not sources or applications. Report by limits it to the lines posted to the offices under a unit.
 */
@Service
class FundSourcesApplication {

    private final LedgerApi ledger;
    private final ChartApi chart;
    private final BankAccountDirectory banks;
    private final ReportingDimensions dimensions;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final FundSourcesCashAccounts cashSetting;

    FundSourcesApplication(LedgerApi ledger, ChartApi chart, BankAccountDirectory banks, ReportingDimensions dimensions, AccessGuard access,
            BusinessClock clock, FundSourcesCashAccounts cashSetting) {
        this.cashSetting = cashSetting;
        this.ledger = ledger;
        this.chart = chart;
        this.banks = banks;
        this.dimensions = dimensions;
        this.access = access;
        this.clock = clock;
    }

    /** {@code nature}: the kind of account (income, liability, expense …) the source or application is posted to. */
    record Line(String accountCode, String accountName, String nature, BigDecimal amount) {
    }

    /** {@code unexplained}: what the sources and applications leave between the beginning and ending cash (zero when it ties). */
    record FundStatement(String fundCode, String fundName, BigDecimal beginning, List<Line> sources, BigDecimal totalSources, List<Line> applications,
            BigDecimal totalApplications, BigDecimal netChange, BigDecimal ending, BigDecimal unexplained) {
    }

    /**
     * {@code cashBasis}: the setting in force for which accounts count as cash ({@code placeholder} when none is approved,
     * then {@code effectiveFrom} and {@code versionId} are null).
     */
    record CashBasis(String key, List<String> accounts, boolean includeBankAccounts, boolean placeholder, LocalDate effectiveFrom, java.util.UUID versionId) {
    }

    record Statement(LocalDate from, LocalDate to, String coverage, List<String> cashAccounts, List<FundStatement> funds, CashBasis cashBasis) {
    }

    @Transactional(readOnly = true)
    public Statement statement(LocalDate from, LocalDate to, String fundCode, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        var end = to == null ? clock.today() : to;
        var start = from == null ? end.withDayOfMonth(1) : from;
        if (end.isBefore(start)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        var by = dimensions.filter(dimension == null ? ReportingDimensions.By.ALL : dimension, end);
        // Inc 164: narrowed to the user's offices and fund
        var narrowed = visible.narrow(by.all() ? null : by.unitIds(), fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT));
        var units = narrowed.orgUnitIds() == null ? null : narrowed.orgUnitIds().isEmpty() ? List.of(-1L) : List.copyOf(narrowed.orgUnitIds());
        var fund = narrowed.fundCode();
        var accounts = chart.chartOn(end);
        var names = new HashMap<Long, ChartApi.AccountRef>();
        accounts.forEach(a -> names.put(a.id(), a));
        var setting = cashSetting.inForce(end);
        var choice = cashSetting.choice(setting);
        var cash = FundSourcesCashAccounts.resolve(choice, accounts, banks.all().stream().map(BankAccountDirectory.BankAccountRef::glAccountCode).toList());
        var placeholder = setting.versionId() == null;
        var basis = new CashBasis(FundSourcesCashAccounts.KEY, choice.accounts(), choice.includeBankAccounts(), placeholder,
                placeholder ? null : setting.effectiveFrom(), setting.versionId());
        var cashCodes = accounts.stream().filter(a -> cash.contains(a.id())).map(ChartApi.AccountRef::code).sorted().toList();
        var funds = new ArrayList<String>();
        if (fund != null) {
            funds.add(fund);
        } else {
            funds.addAll(List.of("OPERATING", "CHARITY", "PRIZE"));
            banks.all().stream().map(BankAccountDirectory.BankAccountRef::fundCode).filter(f -> !funds.contains(f)).distinct().sorted().forEach(funds::add);
        }
        // cash at the start and end, per fund, from the dated balances of the cash accounts
        var balances = ledger.balancesBetween(start, end, null, units, false);
        var out = new ArrayList<FundStatement>();
        for (var f : funds) {
            var beginning = BigDecimal.ZERO;
            var ending = BigDecimal.ZERO;
            for (var b : balances) {
                if (f.equals(b.fundCode()) && cash.contains(b.accountId())) {
                    beginning = beginning.add(b.before());
                    ending = ending.add(b.before()).add(b.debit()).subtract(b.credit());
                }
            }
            var sources = new ArrayList<Line>();
            var applications = new ArrayList<Line>();
            for (var flow : ledger.cashFlowsBetween(start, end, f, cash, units)) {
                var a = names.get(flow.accountId());
                var amount = flow.ytdActivity();
                var line = new Line(flow.code(), a == null ? flow.code() : a.name(), nature(flow.type()), amount.abs());
                if (amount.signum() > 0) {
                    sources.add(line);
                } else if (amount.signum() < 0) {
                    applications.add(line);
                }
            }
            sources.sort(Comparator.comparing(Line::amount).reversed());
            applications.sort(Comparator.comparing(Line::amount).reversed());
            var in = sources.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            var outs = applications.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            var net = in.subtract(outs);
            out.add(new FundStatement(f, fundName(f), beginning, sources, in, applications, outs, net, ending, ending.subtract(beginning).subtract(net)));
        }
        return new Statement(start, end, by.label(), cashCodes, out, basis);
    }

    private static String nature(String type) {
        return switch (type == null ? "" : type) {
            case "INCOME" -> "Revenue and other income";
            case "EXPENSE" -> "Expenses";
            case "LIABILITY" -> "Liabilities (payables, inter-fund, withholding …)";
            case "ASSET" -> "Other assets (receivables, investments, property …)";
            case "EQUITY" -> "Equity";
            default -> "Other";
        };
    }

    private static String fundName(String fund) {
        return switch (fund) {
            case "OPERATING" -> "Operating Fund";
            case "CHARITY" -> "Charity Fund";
            case "PRIZE" -> "Prize Fund";
            default -> fund;
        };
    }
}
