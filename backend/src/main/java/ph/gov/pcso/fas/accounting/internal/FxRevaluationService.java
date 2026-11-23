package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Foreign-currency balances and their period-end revaluation (TOR 1.14, 2.1.14, 10.1.13). A balance is kept per account,
 * fund, org unit and currency from the posted lines in that currency: the foreign balance and its PHP carrying amount.
 * Revaluation translates the foreign balance at the closing rate (the approved rate in effect on the revaluation date)
 * and posts the difference against the accounts the posting rules name for {@value #EVENT} (roles {@value #GAIN} and
 * {@value #LOSS}; the currency is the rule subtype, so a currency can have its own accounts). Revaluation lines carry
 * the currency with zero foreign amounts, so the carrying amount includes earlier revaluations and running it again on
 * the same date finds nothing more to post. Accounts in {@value #EXCLUSIONS} (non-monetary items) are not revalued.
 */
@Service
class FxRevaluationService {

    static final String REVALUE = "acct:fx:revalue";
    static final String EVENT = "FX_REVALUATION";
    static final String GAIN = "UNREALIZED_GAIN";
    static final String LOSS = "UNREALIZED_LOSS";
    static final String EXCLUSIONS = "acct.fx-revaluation-exclusions";
    static final String SOURCE_TYPE = "FX_REVALUATION";

    private final JdbcClient jdbc;
    private final ExchangeRateService rates;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final AccountDetermination rules;
    private final PostingApi posting;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    FxRevaluationService(JdbcClient jdbc, ExchangeRateService rates, ChartApi chart, OrgDirectory org, AccountDetermination rules,
            PostingApi posting, ConfigLookup config, ObjectMapper json, AccessGuard access, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.rates = rates;
        this.chart = chart;
        this.org = org;
        this.rules = rules;
        this.posting = posting;
        this.config = config;
        this.json = json;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    /**
     * @param closingRate the approved rate in effect on the date (null if none)
     * @param revaluedPhp the foreign balance at the closing rate; {@code difference} = revalued − carrying
     */
    record Balance(String accountCode, String accountName, String fundCode, UUID orgUnitId, String orgUnitCode, String subledgerType,
            String subledgerRef, String currency, BigDecimal foreignBalance,
            BigDecimal carryingPhp, BigDecimal closingRate, LocalDate rateDate, BigDecimal revaluedPhp, BigDecimal difference, boolean excluded) {
    }

    record CurrencyTotal(String currency, BigDecimal foreignBalance, BigDecimal carryingPhp, BigDecimal revaluedPhp, BigDecimal difference) {
    }

    /** {@code missingRates}: currencies with a balance but no approved rate on or before the date (revaluation is blocked). */
    record Balances(LocalDate asOf, String fund, List<Balance> rows, List<CurrencyTotal> totals, List<String> missingRates,
            BigDecimal netGain, BigDecimal netLoss) {
    }

    record RevaluationInput(LocalDate asOf, String fundCode, String description) {
    }

    record Revaluation(UUID journalId, String journalNo, LocalDate asOf, int lines, BigDecimal netGain, BigDecimal netLoss) {
    }

    record Run(UUID journalId, String journalNo, LocalDate postingDate, String description, BigDecimal totalDebit, String status) {
    }

    private record Row(String accountCode, long accountId, String fund, long unitId, String subledgerType, String subledgerRef, String currency,
            BigDecimal fc, BigDecimal php) {
    }

    // --- balances ---

    public Balances balances(LocalDate asOf, String fund) {
        access.require(ExchangeRateService.READ);
        return compute(asOf == null ? clock.today() : asOf, blankToNull(fund));
    }

    private Balances compute(LocalDate d, String fund) {
        var excluded = exclusions(d);
        var raw = jdbc.sql("""
                SELECT a.code, l.account_id, l.fund_code, l.org_unit_id, l.subledger_type, l.subledger_ref, l.fc_currency,
                       SUM(l.fc_debit - l.fc_credit), SUM(l.debit - l.credit)
                FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE l.fc_currency IS NOT NULL AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d
                  AND (:fund IS NULL OR l.fund_code = :fund)
                GROUP BY a.code, l.account_id, l.fund_code, l.org_unit_id, l.subledger_type, l.subledger_ref, l.fc_currency
                HAVING SUM(l.fc_debit - l.fc_credit) <> 0 OR SUM(l.debit - l.credit) <> 0""")
                .param("d", d).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .query((rs, n) -> new Row(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getString(6),
                        rs.getString(7).trim(), rs.getBigDecimal(8), rs.getBigDecimal(9).setScale(2, RoundingMode.HALF_UP))).list();
        var rows = new ArrayList<Balance>();
        var missing = new TreeSet<String>();
        var gain = BigDecimal.ZERO;
        var loss = BigDecimal.ZERO;
        for (var r : raw) {
            var rate = rates.effective(r.currency(), d);
            var skip = excluded.contains(r.accountCode());
            if (rate.isEmpty() && !skip) {
                missing.add(r.currency());
            }
            var revalued = rate.map(x -> r.fc().multiply(x.rate()).setScale(2, RoundingMode.HALF_UP)).orElse(null);
            var diff = revalued == null || skip ? BigDecimal.ZERO.setScale(2) : revalued.subtract(r.php());
            // A gain raises an asset (debit) balance or lowers a liability (credit) balance: either way the difference is positive.
            if (diff.signum() > 0) {
                gain = gain.add(diff);
            } else {
                loss = loss.add(diff.negate());
            }
            var name = chart.account(r.accountId(), d).map(ChartApi.AccountRef::name).orElse(null);
            var unit = org.unit(r.unitId());
            rows.add(new Balance(r.accountCode(), name, r.fund(), unit.map(OrgDirectory.UnitRef::publicId).orElse(null),
                    unit.map(OrgDirectory.UnitRef::code).orElse(null), r.subledgerType(), r.subledgerRef(), r.currency(),
                    r.fc().stripTrailingZeros().setScale(Math.max(2, r.fc().stripTrailingZeros().scale())), r.php(),
                    rate.map(ExchangeRateService.Rate::rate).orElse(null), rate.map(ExchangeRateService.Rate::rateDate).orElse(null),
                    revalued, diff, skip));
        }
        rows.sort(Comparator.comparing(Balance::currency).thenComparing(Balance::accountCode).thenComparing(Balance::fundCode)
                .thenComparing(b -> b.orgUnitCode() == null ? "" : b.orgUnitCode()));
        var totals = new ArrayList<CurrencyTotal>();
        rows.stream().map(Balance::currency).distinct().forEach(c -> {
            var of = rows.stream().filter(b -> b.currency().equals(c)).toList();
            totals.add(new CurrencyTotal(c, of.stream().map(Balance::foreignBalance).reduce(BigDecimal.ZERO, BigDecimal::add),
                    of.stream().map(Balance::carryingPhp).reduce(BigDecimal.ZERO, BigDecimal::add),
                    of.stream().map(b -> b.revaluedPhp() == null ? BigDecimal.ZERO : b.revaluedPhp()).reduce(BigDecimal.ZERO, BigDecimal::add),
                    of.stream().map(Balance::difference).reduce(BigDecimal.ZERO, BigDecimal::add)));
        });
        return new Balances(d, fund, rows, totals, List.copyOf(missing), gain.setScale(2), loss.setScale(2));
    }

    // --- revaluation ---

    @Transactional
    public Revaluation revalue(RevaluationInput in) {
        access.require(REVALUE);
        var d = in.asOf() == null ? clock.today() : in.asOf();
        var fund = blankToNull(in.fundCode());
        var b = compute(d, fund);
        if (!b.missingRates().isEmpty()) {
            throw new Errors.RuleViolation("NO_EXCHANGE_RATE", "No approved closing rate on or before " + d + " for " + String.join(", ", b.missingRates()));
        }
        var text = in.description() == null || in.description().isBlank() ? "Revaluation of foreign-currency balances as of " + d
                : in.description().trim();
        if (text.length() > 500) {
            throw new Errors.RuleViolation("TOO_LONG", "The description is limited to 500 characters");
        }
        var lines = new ArrayList<PostingApi.Line>();
        for (var r : b.rows()) {
            if (r.excluded() || r.difference().signum() == 0) {
                continue;
            }
            var unit = r.orgUnitId();
            var amount = r.difference().abs();
            var gainSide = r.difference().signum() > 0;
            var offset = rules.account(EVENT, gainSide ? GAIN : LOSS, r.fundCode(), r.currency(), d);
            var foreign = new PostingApi.Foreign(r.currency(), BigDecimal.ZERO, BigDecimal.ZERO, r.closingRate());
            var memo = "Revaluation " + r.currency() + " " + r.foreignBalance().toPlainString() + " at " + r.closingRate().toPlainString();
            if (gainSide) {
                lines.add(new PostingApi.Line(r.accountCode(), r.fundCode(), unit, amount, null, memo, r.subledgerType(), r.subledgerRef(), foreign));
                lines.add(new PostingApi.Line(offset, r.fundCode(), unit, null, amount, memo, null, null));
            } else {
                lines.add(new PostingApi.Line(offset, r.fundCode(), unit, amount, null, memo, null, null));
                lines.add(new PostingApi.Line(r.accountCode(), r.fundCode(), unit, null, amount, memo, r.subledgerType(), r.subledgerRef(), foreign));
            }
        }
        if (lines.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_REVALUE", "The foreign-currency balances are already stated at the closing rates of " + d);
        }
        var ref = "FXREV-" + d + "-" + UUID.randomUUID().toString().substring(0, 8);
        var posted = posting.post(new PostingApi.PostingRequest(JournalService.MODULE, SOURCE_TYPE, ref, "REVALUATION", ref, d, d, false, text, lines));
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", "FX_REVALUATION_POSTED").object("Journal", posted.journalNo())
                .after(Map.of("asOf", d.toString(), "netGain", b.netGain().toPlainString(), "netLoss", b.netLoss().toPlainString(),
                        "lines", lines.size())).build());
        return new Revaluation(posted.journalId(), posted.journalNo(), d, lines.size(), b.netGain(), b.netLoss());
    }

    public List<Run> runs() {
        access.require(ExchangeRateService.READ);
        return jdbc.sql("""
                SELECT TOP 200 j.public_id, j.journal_no, j.posting_date, j.description, j.total_debit, j.status
                FROM acct.posting_link p JOIN acct.journal j ON j.id = p.journal_id
                WHERE p.source_type = :t ORDER BY j.posting_date DESC, j.id DESC""").param("t", SOURCE_TYPE)
                .query((rs, n) -> new Run(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getBigDecimal(5).setScale(2), rs.getString(6))).list();
    }

    private Set<String> exclusions(LocalDate d) {
        return config.effective(EXCLUSIONS, d).map(v -> Set.copyOf(parse(v.value(), json))).orElse(Set.of());
    }

    static List<String> parse(String value, ObjectMapper json) {
        List<String> codes;
        try {
            codes = json.readValue(value, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON array of account codes, e.g. [\"1-99\"]");
        }
        if (codes == null || codes.stream().anyMatch(c -> c == null || c.isBlank())) {
            throw new IllegalArgumentException("Give a JSON array of account codes, e.g. [\"1-99\"]");
        }
        return codes.stream().map(String::trim).distinct().toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(java.util.Locale.ROOT);
    }
}

/** Checks the revaluation exclusions when proposed and at approval: every code must be an existing detail account. */
@Component
class FxRevaluationExclusionsValidator implements ConfigValueValidator {

    private final ObjectMapper json;
    private final ChartApi chart;
    private final BusinessClock clock;

    FxRevaluationExclusionsValidator(ObjectMapper json, ChartApi chart, BusinessClock clock) {
        this.json = json;
        this.chart = chart;
        this.clock = clock;
    }

    @Override
    public boolean supports(String key) {
        return FxRevaluationService.EXCLUSIONS.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            return FxRevaluationService.parse(value, json).stream()
                    .filter(c -> chart.account(c, clock.today()).filter(ChartApi.AccountRef::postable).isEmpty())
                    .map(c -> "Account " + c + " is not an existing detail account").toList();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
