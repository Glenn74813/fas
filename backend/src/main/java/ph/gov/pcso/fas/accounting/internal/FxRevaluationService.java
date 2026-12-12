package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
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
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;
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
 *
 * <p>A revaluation is previewed, prepared as a run that waits for someone else's approval ({@value #WORKFLOW}), and
 * posted only on that approval (TOR 2.1.14, 2.1.16). With the approved setting {@value FxSettings#AUTO_REVERSE} on, the
 * posted revaluation is reversed on the first day of the next period.
 */
@Service
class FxRevaluationService {

    static final String REVALUE = "acct:fx:revalue";
    static final String EVENT = "FX_REVALUATION";
    static final String GAIN = "UNREALIZED_GAIN";
    static final String LOSS = "UNREALIZED_LOSS";
    static final String EXCLUSIONS = "acct.fx-revaluation-exclusions";
    static final String SOURCE_TYPE = "FX_REVALUATION";
    static final String WORKFLOW = "ACCT_FX_REVALUATION";

    private final JdbcClient jdbc;
    private final ExchangeRateService rates;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final AccountDetermination rules;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ChartService chartService;
    private final PostingService posting;
    private final JournalRepository journals;
    private final FxSettings settings;
    private final WorkflowApi workflow;
    private final CurrentUser currentUser;
    private final UserDirectory users;

    FxRevaluationService(JdbcClient jdbc, ExchangeRateService rates, ChartApi chart, OrgDirectory org, AccountDetermination rules,
            PostingService posting, ConfigLookup config, ObjectMapper json, AccessGuard access, BusinessClock clock, AuditTrail audit,
            ChartService chartService, JournalRepository journals, FxSettings settings, WorkflowApi workflow, CurrentUser currentUser,
            UserDirectory users) {
        this.chartService = chartService;
        this.journals = journals;
        this.settings = settings;
        this.workflow = workflow;
        this.currentUser = currentUser;
        this.users = users;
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
            var rate = rates.effective(r.currency(), d, FxSettings.REVALUATION); // the rate type the settings name (PAS 21 ¶23)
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

    // --- revaluation: preview, prepared run, approval by another person, posting ---

    /** One line the revaluation posts; the revalued account's line carries the currency and the closing rate. */
    record PlannedLine(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit, String memo,
            String subledgerType, String subledgerRef, String currency, BigDecimal rate) {
    }

    /**
     * What a revaluation would post as of a date: the balances, the lines, and the auto-reversal date when the approved
     * setting reverses revaluations on the first day of the next period.
     */
    record Preview(LocalDate asOf, String fund, Balances balances, List<PlannedLine> lines, BigDecimal netGain, BigDecimal netLoss,
            LocalDate autoReverseOn) {
    }

    record Run(UUID id, LocalDate asOf, String fundCode, String description, String status, BigDecimal netGain, BigDecimal netLoss, int lines,
            UUID journalId, String journalNo, LocalDate autoReverseOn, String reversalJournalNo, String preparedBy, Instant preparedAt,
            String decidedBy, Instant decidedAt, String decisionReason, boolean preparedByMe) {
    }

    /** The first day of the period after {@code d} (periods are calendar months). */
    static LocalDate nextPeriodStart(LocalDate d) {
        return d.withDayOfMonth(1).plusMonths(1);
    }

    public Preview preview(RevaluationInput in) {
        access.require(ExchangeRateService.READ);
        var d = in == null || in.asOf() == null ? clock.today() : in.asOf();
        var fund = in == null ? null : blankToNull(in.fundCode());
        var b = compute(d, fund);
        var lines = plan(b, d);
        return new Preview(d, fund, b, lines, b.netGain(), b.netLoss(), settings.autoReverse(d) ? nextPeriodStart(d) : null);
    }

    private List<PlannedLine> plan(Balances b, LocalDate d) {
        var lines = new ArrayList<PlannedLine>();
        for (var r : b.rows()) {
            if (r.excluded() || r.difference().signum() == 0 || r.closingRate() == null) {
                continue;
            }
            var amount = r.difference().abs();
            var gainSide = r.difference().signum() > 0;
            var offset = rules.account(EVENT, gainSide ? GAIN : LOSS, r.fundCode(), r.currency(), d);
            var memo = "Revaluation " + r.currency() + " " + r.foreignBalance().toPlainString() + " at " + r.closingRate().toPlainString();
            var revalued = new PlannedLine(r.accountCode(), r.fundCode(), r.orgUnitId(), gainSide ? amount : null, gainSide ? null : amount, memo,
                    r.subledgerType(), r.subledgerRef(), r.currency(), r.closingRate());
            var other = new PlannedLine(offset, r.fundCode(), r.orgUnitId(), gainSide ? null : amount, gainSide ? amount : null, memo, null, null, null, null);
            if (gainSide) {
                lines.add(revalued);
                lines.add(other);
            } else {
                lines.add(other);
                lines.add(revalued);
            }
        }
        return lines;
    }

    /**
     * Prepares the revaluation as of a date (TOR 2.1.14, 2.1.16): the lines are computed and kept, and the run waits for
     * someone else's approval ({@value #WORKFLOW}); nothing is posted until then.
     */
    @Transactional
    public Run prepare(RevaluationInput in) {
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
        var lines = plan(b, d);
        if (lines.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_REVALUE", "The foreign-currency balances are already stated at the closing rates of " + d);
        }
        if (jdbc.sql("SELECT COUNT(*) FROM acct.fx_revaluation_run WHERE as_of = :d AND status = 'PENDING' AND (fund_code = :f OR (fund_code IS NULL AND :f IS NULL))")
                .param("d", d).param("f", new SqlParameterValue(Types.NVARCHAR, fund)).query(Long.class).single() > 0) {
            throw new Errors.Conflict("REVALUATION_PENDING", "A revaluation as of " + d + " is already waiting for approval");
        }
        String linesJson;
        try {
            linesJson = json.writeValueAsString(lines);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot keep the revaluation lines", e);
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO acct.fx_revaluation_run (public_id, as_of, fund_code, description, status, net_gain, net_loss, line_count, lines_json,
                                                     prepared_by, prepared_at)
                VALUES (:id, :d, :f, :t, 'PENDING', :g, :l, :n, :json, :by, :at)""")
                .param("id", id).param("d", d).param("f", new SqlParameterValue(Types.NVARCHAR, fund)).param("t", text)
                .param("g", b.netGain()).param("l", b.netLoss()).param("n", lines.size()).param("json", linesJson)
                .param("by", currentUser.requireId()).param("at", ExchangeRateService.utc(clock.now())).update();
        var net = b.netGain().subtract(b.netLoss());
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Revaluation of foreign-currency balances as of " + d
                + (fund == null ? "" : " · " + fund) + " · net " + (net.signum() >= 0 ? "gain ₱" : "loss ₱") + net.abs().toPlainString(),
                b.netGain().max(b.netLoss()), "PHP", fund, null, Set.of()));
        jdbc.sql("UPDATE acct.fx_revaluation_run SET workflow_instance_id = :wf WHERE public_id = :id").param("wf", instance).param("id", id).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", "FX_REVALUATION_PREPARED").object("FxRevaluation", id)
                .after(Map.of("asOf", d.toString(), "netGain", b.netGain().toPlainString(), "netLoss", b.netLoss().toPlainString(),
                        "lines", lines.size())).build());
        return run(id);
    }

    /**
     * The approval posts the run (in the approver's transaction): the balances are read again and must still give the
     * same lines, else the approval is refused and the run is to be rejected and prepared again. The journal names the
     * preparer and the approver; with the auto-reversal setting on, it is reversed on the first day of the next period.
     */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("""
                SELECT id, as_of, fund_code, description, status, lines_json, prepared_by, prepared_at FROM acct.fx_revaluation_run
                WHERE public_id = :id""").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getObject(7) == null ? null : rs.getLong(7), rs.getObject(8, LocalDateTime.class)}).single();
        if (!"PENDING".equals(row[4])) {
            return;
        }
        var runId = (long) row[0];
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            decide(runId, e.outcome() == WorkflowEvents.Outcome.CANCELLED ? "CANCELLED" : "REJECTED", e, null, null);
            audit.record(AuditEntry.of(JournalService.MODULE, "fx", "FX_REVALUATION_" + e.outcome().name()).object("FxRevaluation", id)
                    .reason(e.reason()).build());
            return;
        }
        var d = (LocalDate) row[1];
        var fund = (String) row[2];
        List<PlannedLine> kept;
        try {
            kept = json.readValue((String) row[5], new TypeReference<List<PlannedLine>>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException("Revaluation " + id + " cannot be read", ex);
        }
        var now = plan(compute(d, fund), d);
        if (!same(kept, now)) {
            throw new Errors.Conflict("BALANCES_CHANGED", "The foreign-currency balances or rates as of " + d
                    + " have changed since the revaluation was prepared; reject it and prepare it again");
        }
        var preparedBy = (Long) row[6];
        var preparedAt = ((LocalDateTime) row[7]).toInstant(java.time.ZoneOffset.UTC);
        var ref = "FXREV-" + d + "-" + id.toString().substring(0, 8);
        var j = new Journal(Journal.Type.SYSTEM, JournalService.MODULE, ref, d, d, false, (String) row[3], preparedBy, preparedAt, "fxrev:" + id);
        var journalLines = new ArrayList<JournalLine>();
        int no = 1;
        for (var l : kept) {
            var account = chartService.resolve(l.accountCode(), d).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ACCOUNT",
                    "Account " + l.accountCode() + " does not exist on " + d));
            var unit = org.unitOn(l.orgUnitId(), d).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "An office of the revaluation no longer exists on " + d));
            var line = new JournalLine(no++, account.accountId(), l.fundCode(), unit.id(), l.memo(), zero(l.debit()), zero(l.credit()),
                    l.subledgerType(), l.subledgerRef());
            if (l.currency() != null) {
                line.foreign(l.currency(), BigDecimal.ZERO, BigDecimal.ZERO, l.rate());
            }
            journalLines.add(line);
        }
        var reverseOn = settings.autoReverse(d) ? nextPeriodStart(d) : null;
        j.editDraft(d, d, false, (String) row[3], reverseOn, journalLines);
        j.markEntryKind("ADJUSTING");
        posting.validate(j);
        journals.save(j);
        posting.postJournal(j, e.actorUserId());
        posting.link(SOURCE_TYPE, ref, "REVALUATION", j.getId());
        decide(runId, "POSTED", e, j.getId(), reverseOn);
        audit.record(AuditEntry.of(JournalService.MODULE, "fx", "FX_REVALUATION_POSTED").object("Journal", j.getJournalNo())
                .transactionRef(id.toString()).after(Map.of("asOf", d.toString(), "lines", kept.size(),
                        "autoReverseOn", reverseOn == null ? "" : reverseOn.toString())).build());
    }

    private static boolean same(List<PlannedLine> a, List<PlannedLine> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            var x = a.get(i);
            var y = b.get(i);
            if (!x.accountCode().equals(y.accountCode()) || !x.fundCode().equals(y.fundCode()) || !x.orgUnitId().equals(y.orgUnitId())
                    || zero(x.debit()).compareTo(zero(y.debit())) != 0 || zero(x.credit()).compareTo(zero(y.credit())) != 0) {
                return false;
            }
        }
        return true;
    }

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private void decide(long runId, String status, WorkflowEvents.InstanceCompleted e, Long journalId, LocalDate reverseOn) {
        jdbc.sql("""
                UPDATE acct.fx_revaluation_run SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, journal_id = :j,
                       auto_reverse_on = :rev WHERE id = :id""")
                .param("s", status).param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId()))
                .param("at", ExchangeRateService.utc(clock.now()))
                .param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null : e.reason().length() > 500 ? e.reason().substring(0, 500) : e.reason()))
                .param("j", new SqlParameterValue(Types.BIGINT, journalId)).param("rev", new SqlParameterValue(Types.DATE, reverseOn))
                .param("id", runId).update();
    }

    public List<Run> runs() {
        access.require(ExchangeRateService.READ);
        return jdbc.sql(RUN_SELECT + " ORDER BY x.as_of DESC, x.id DESC OFFSET 0 ROWS FETCH NEXT 200 ROWS ONLY").query((rs, n) -> runView(rs)).list();
    }

    public Run run(UUID id) {
        access.require(ExchangeRateService.READ);
        return jdbc.sql(RUN_SELECT + " WHERE x.public_id = :id").param("id", id).query((rs, n) -> runView(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Revaluation " + id));
    }

    private static final String RUN_SELECT = """
            SELECT x.public_id, x.as_of, x.fund_code, x.description, x.status, x.net_gain, x.net_loss, x.line_count, j.public_id, j.journal_no,
                   COALESCE(x.auto_reverse_on, j.auto_reverse_on), r.journal_no, x.prepared_by, x.prepared_at, x.decided_by, x.decided_at,
                   x.decision_reason
            FROM acct.fx_revaluation_run x LEFT JOIN acct.journal j ON j.id = x.journal_id LEFT JOIN acct.journal r ON r.id = j.reversed_by_id""";

    private Run runView(java.sql.ResultSet rs) throws java.sql.SQLException {
        var preparedBy = rs.getObject(13) == null ? null : rs.getLong(13);
        var decidedBy = rs.getObject(15) == null ? null : rs.getLong(15);
        var decidedAt = rs.getObject(16, LocalDateTime.class);
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        return new Run(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getBigDecimal(6).setScale(2), rs.getBigDecimal(7).setScale(2), rs.getInt(8), rs.getObject(9, UUID.class), rs.getString(10),
                rs.getObject(11, LocalDate.class), rs.getString(12), name(preparedBy), rs.getObject(14, LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC),
                name(decidedBy), decidedAt == null ? null : decidedAt.toInstant(java.time.ZoneOffset.UTC), rs.getString(17),
                me != null && preparedBy != null && me.longValue() == preparedBy);
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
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
