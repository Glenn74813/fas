package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.SourceDocuments;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Management tools (TOR 7.1, 7.2, 7.5, 7.7; increment 82): the drilldown from a statement line to the accounts that
 * make it up (or, for a total, the lines it adds), each to its general ledger with the report's filters kept; from a
 * journal to its source document and every journal posted from that document; and the cumulative balance of an
 * account over any range of accounting periods, across fiscal years.
 */
@Service
class ReportDrilldown {

    static final String JOURNAL_READ = "acct:journal:read";
    /** At most this many fiscal years in one cumulative-balance query. */
    static final int MAX_YEARS = 10;

    private final StatementService statements;
    private final CoaStatements coa;
    private final LedgerApi ledger;
    private final ChartApi chart;
    private final ReportingDimensions dimensions;
    private final OrgDirectory org;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final JdbcClient jdbc;
    private final List<SourceDocuments> sources;
    private final AccessGuard access;

    ReportDrilldown(StatementService statements, CoaStatements coa, LedgerApi ledger, ChartApi chart, ReportingDimensions dimensions, OrgDirectory org,
            ConfigLookup config, ObjectMapper json, JdbcClient jdbc, List<SourceDocuments> sources, AccessGuard access) {
        this.statements = statements;
        this.coa = coa;
        this.ledger = ledger;
        this.chart = chart;
        this.dimensions = dimensions;
        this.org = org;
        this.config = config;
        this.json = json;
        this.jdbc = jdbc;
        this.sources = sources;
        this.access = access;
    }

    // --- the components of a statement line (TOR 7.7) ---

    /**
     * What a statement line was asked for: by accounting period ({@code year}, {@code period}: year to date, as the
     * Financial statements and COA financial statements pages run) or by dates ({@code from}, {@code to}: as the dated
     * reports run). The fund, office and reporting dimension are those of the report.
     */
    record LineQuery(String code, int lineNo, Integer year, Integer period, LocalDate from, LocalDate to, String fund, UUID orgUnitId,
            ReportingDimensions.By dimension, boolean eliminate) {

        LineQuery(String code, int lineNo, Integer year, Integer period, LocalDate from, LocalDate to, String fund, UUID orgUnitId,
                ReportingDimensions.By dimension) {
            this(code, lineNo, year, period, from, to, fund, orgUnitId, dimension, false);
        }
    }

    /**
     * One account in a line: its amount as the line shows it, and the dates its general ledger opens on. On a
     * consolidated statement ({@code eliminate}) a reciprocal account is followed by its elimination entry
     * ({@code elimination} true, the booked amount reversed), so the parts add up to the consolidated figure.
     */
    record AccountPart(String accountCode, String accountName, BigDecimal amount, LocalDate ledgerFrom, LocalDate ledgerTo, boolean elimination) {

        AccountPart(String accountCode, String accountName, BigDecimal amount, LocalDate ledgerFrom, LocalDate ledgerTo) {
            this(accountCode, accountName, amount, ledgerFrom, ledgerTo, false);
        }
    }

    /** One line a total adds (subtracted when the total takes it away). */
    record LinePart(int lineNo, String label, String kind, BigDecimal amount, boolean subtracted) {
    }

    /**
     * @param basisLabel what the amounts are: the balance at the end, the movement in the period, the opening balance or
     *                   the cash brought in
     * @param componentsTotal the parts added up; equal to {@code amount}
     */
    record LineComponents(String code, String name, int lineNo, String label, String kind, String basis, String basisLabel, BigDecimal amount,
            BigDecimal componentsTotal, List<String> mappedAccounts, List<AccountPart> accounts, List<LinePart> lines, LocalDate from, LocalDate to,
            String fundCode, String coverage) {
    }

    @Transactional(readOnly = true)
    public LineComponents line(LineQuery q) {
        statements.requireRead();
        var code = q.code() == null ? "" : q.code().trim().toUpperCase(Locale.ROOT);
        var dated = q.from() != null || q.to() != null;
        LocalDate from;
        LocalDate to;
        if (dated) {
            if (q.from() == null || q.to() == null || q.to().isBefore(q.from())) {
                throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
            }
            from = q.from();
            to = q.to();
        } else {
            if (q.year() == null || q.period() == null) {
                throw new Errors.RuleViolation("REQUIRED", "Give the fiscal year and period, or the from and to dates");
            }
            var period = chart.period(q.year(), q.period()).orElseThrow(() -> new Errors.NotFound("Period " + q.period() + " of " + q.year()));
            from = chart.fiscalYear(q.year()).map(ChartApi.FiscalYearRef::startDate).orElse(period.startDate());
            to = period.endDate();
        }
        var def = definition(code, to);
        String fund = q.fund() == null || q.fund().isBlank() ? (def.fund() == null ? null : def.fund()) : q.fund().trim().toUpperCase(Locale.ROOT);
        var by = dimensions.filter(q.dimension() == null ? ReportingDimensions.By.ALL : q.dimension(), to);
        var narrowed = statements.narrow(units(q.orgUnitId(), by, to), fund);
        var units = narrowed.orgUnitIds();
        fund = narrowed.fundCode();
        var basis = switch (def.layout().basis()) {
            case BALANCE -> StatementLayout.Basis.CLOSING;
            case ACTIVITY -> StatementLayout.Basis.ACTIVITY;
            case CASH_FLOW -> StatementLayout.Basis.CASH_FLOW;
        };
        var lines = def.layout().lines();
        var chartOn = chart.chartOn(to);
        Map<StatementLayout.Basis, List<StatementLayout.Posted>> posted;
        if (dated) {
            posted = postedBetween(def, lines, basis, from, to, fund, units, chartOn);
        } else {
            posted = statements.postedFor(def.layout().basis(), def.cash(), lines, q.year(), q.period(), fund, to, units);
        }
        // consolidated (TOR 6.9, as the dated statements with eliminate): the reciprocal accounts are offset, so the line is
        // computed without them and each one taken by the line is shown as booked with its elimination entry beside it
        var reciprocal = q.eliminate() && units == null ? DatedReports.reciprocalAccounts(config, json, to) : List.<String>of();
        var consolidated = posted;
        if (!reciprocal.isEmpty()) {
            consolidated = new EnumMap<>(StatementLayout.Basis.class);
            for (var e : posted.entrySet()) {
                consolidated.put(e.getKey(), e.getValue().stream().filter(p -> !reciprocal.contains(p.code())).toList());
            }
        }
        var computed = StatementLayout.compute(lines, basis, consolidated);
        var at = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).lineNo() == q.lineNo()) {
                at = i;
            }
        }
        if (at < 0) {
            throw new Errors.NotFound("Line " + q.lineNo() + " of " + code);
        }
        var line = lines.get(at);
        var result = computed.lines().get(at);
        var names = new HashMap<String, String>();
        chartOn.forEach(a -> names.put(a.code(), a.name()));
        var accounts = new ArrayList<AccountPart>();
        var parts = new ArrayList<LinePart>();
        var total = BigDecimal.ZERO;
        var lineBasis = line.basis() == null ? basis : line.basis();
        switch (line.kind()) {
            case HEADER -> throw new Errors.RuleViolation("NO_AMOUNT", "“" + line.label() + "” is a heading; it has no amount to break down");
            case ACCOUNTS -> {
                var byCode = new TreeMap<String, BigDecimal>();
                for (var p : posted.getOrDefault(lineBasis, List.of())) {
                    if (StatementLayout.takes(line, p)) {
                        byCode.merge(p.code(), p.amount(), BigDecimal::add);
                    }
                }
                var ledgerFrom = from;
                var ledgerTo = lineBasis == StatementLayout.Basis.OPENING ? from : to;
                for (var e : byCode.entrySet()) {
                    var amount = line.negate() ? e.getValue().negate() : e.getValue();
                    if (amount.signum() == 0) {
                        continue;
                    }
                    accounts.add(new AccountPart(e.getKey(), names.getOrDefault(e.getKey(), e.getKey()), money(amount), ledgerFrom, ledgerTo));
                    total = total.add(amount);
                    if (reciprocal.contains(e.getKey())) {
                        accounts.add(new AccountPart(e.getKey(), "Elimination of reciprocal account " + names.getOrDefault(e.getKey(), e.getKey()),
                                money(amount.negate()), ledgerFrom, ledgerTo, true));
                        total = total.subtract(amount);
                    }
                }
            }
            case TOTAL -> {
                var index = new HashMap<Integer, Integer>();
                for (int i = 0; i < lines.size(); i++) {
                    index.put(lines.get(i).lineNo(), i);
                }
                for (var ref : line.totalOf()) {
                    var i = index.get(Math.abs(ref));
                    if (i == null) {
                        continue;
                    }
                    var r = computed.lines().get(i);
                    var amount = r.amount() == null ? BigDecimal.ZERO : r.amount();
                    parts.add(new LinePart(r.lineNo(), r.label(), r.kind().name(), money(amount), ref < 0));
                    total = ref < 0 ? total.subtract(amount) : total.add(amount);
                }
            }
        }
        return new LineComponents(def.layout().code(), def.layout().name(), line.lineNo(), line.label(), line.kind().name(), lineBasis.name(),
                basisLabel(lineBasis), result.amount() == null ? null : money(result.amount()), money(total), StatementLayout.included(line),
                accounts, parts, from, to, fund, by.label());
    }

    private static String basisLabel(StatementLayout.Basis b) {
        return switch (b) {
            case OPENING -> "Balance at the start of the period";
            case ACTIVITY -> "Movement in the period";
            case CLOSING -> "Balance at the end of the period";
            case CASH_FLOW -> "Cash brought in (received less paid) through each counterpart account";
        };
    }

    /** A statement's lines, the cash accounts its cash flow lines use (null: PCSO's setting) and the fund it is fixed to. */
    private record Resolved(StatementService.LayoutDef layout, Set<String> cash, String fund) {
    }

    private Resolved definition(String code, LocalDate date) {
        if (code.startsWith(FundUtilization.PREFIX)) {
            var fund = code.substring(FundUtilization.PREFIX.length());
            if (!List.of("PRIZE", "CHARITY", "OPERATING").contains(fund)) {
                throw new Errors.NotFound("Fund utilization report for " + fund);
            }
            var settings = config.effective(FundUtilization.KEY, date).map(v -> FundUtilization.parse(v.value(), json)).orElse(FundUtilization.DEFAULT);
            var rule = settings.funds().stream().filter(f -> f.fund().equals(fund)).findFirst()
                    .orElse(FundUtilization.DEFAULT.funds().stream().filter(f -> f.fund().equals(fund)).findFirst().orElseThrow());
            var def = statements.approvedLayout(code, date).orElseGet(() -> new StatementService.LayoutDef(code, FundUtilization.name(fund),
                    Statement.Basis.ACTIVITY, FundUtilization.defaultLines(fund, rule.legalShare()), null, "DEFAULT_FORMAT"));
            return new Resolved(def, null, fund);
        }
        var c = coa.definition(code);
        if (c.isPresent()) {
            return new Resolved(c.get(), CoaStatements.COA_CASH, null);
        }
        return new Resolved(statements.approvedLayout(code, date)
                .orElseThrow(() -> new Errors.NotFound("No approved layout of statement " + code + " is in force on " + date)), null, null);
    }

    /** As the dated reports compute a column: from the posting dates of the journals. */
    private Map<StatementLayout.Basis, List<StatementLayout.Posted>> postedBetween(Resolved def, List<StatementLayout.Line> lines, StatementLayout.Basis basis,
            LocalDate from, LocalDate to, String fund, Set<Long> units, List<ChartApi.AccountRef> chartOn) {
        var codes = new HashMap<Long, String>();
        chartOn.forEach(a -> codes.put(a.id(), a.code()));
        var ancestry = new HashMap<Long, List<String>>();
        chartOn.forEach(a -> ancestry.put(a.id(), a.selfAndAncestorIds().stream().map(id -> codes.getOrDefault(id, "")).toList()));
        var opening = new ArrayList<StatementLayout.Posted>();
        var activity = new ArrayList<StatementLayout.Posted>();
        var closing = new ArrayList<StatementLayout.Posted>();
        for (var b : ledger.balancesBetween(from, to, fund, units, false)) {
            var up = ancestry.getOrDefault(b.accountId(), List.of(b.code()));
            var move = b.debit().subtract(b.credit());
            opening.add(new StatementLayout.Posted(b.code(), up, b.before()));
            activity.add(new StatementLayout.Posted(b.code(), up, move));
            closing.add(new StatementLayout.Posted(b.code(), up, b.before().add(move)));
        }
        var posted = new EnumMap<StatementLayout.Basis, List<StatementLayout.Posted>>(StatementLayout.Basis.class);
        posted.put(StatementLayout.Basis.OPENING, opening);
        posted.put(StatementLayout.Basis.ACTIVITY, activity);
        posted.put(StatementLayout.Basis.CLOSING, closing);
        if (basis == StatementLayout.Basis.CASH_FLOW || lines.stream().anyMatch(l -> l.basis() == StatementLayout.Basis.CASH_FLOW)) {
            var cash = def.cash() != null ? def.cash() : statements.cashAccounts(to);
            var ids = new HashSet<Long>();
            ancestry.forEach((id, chain) -> {
                if (chain.stream().anyMatch(cash::contains)) {
                    ids.add(id);
                }
            });
            posted.put(StatementLayout.Basis.CASH_FLOW, ledger.cashFlowsBetween(from, to, fund, ids, units).stream()
                    .map(b -> new StatementLayout.Posted(b.code(), ancestry.getOrDefault(b.accountId(), List.of(b.code())), b.ytdActivity())).toList());
        }
        return posted;
    }

    /** One office (when given) within the offices of the reporting dimension; null for all. */
    private Set<Long> units(UUID orgUnitId, ReportingDimensions.Filter by, LocalDate date) {
        Set<Long> units = null;
        if (orgUnitId != null) {
            units = new HashSet<>();
            units.add(org.unitOn(orgUnitId, date).map(OrgDirectory.UnitRef::id).orElseThrow(() -> new Errors.NotFound("Office")));
        }
        if (!by.all()) {
            if (units == null) {
                units = new HashSet<>(by.unitIds());
            } else {
                units.retainAll(by.unitIds());
            }
        }
        return units;
    }

    // --- the source document of a journal (TOR 7.2) ---

    /** A journal posted from a source document, with the event that posted it (approved, paid, cancelled …). */
    record JournalRef(UUID id, String journalNo, LocalDate postingDate, String status, BigDecimal amount, String event, String description) {
    }

    /** The import batch a journal came in (TOR 7.6 batch number). */
    record ImportBatch(UUID id, String fileName, String type, String status, String uploadedBy, java.time.LocalDateTime uploadedAt, Integer rows) {
    }

    /**
     * A source document as the drilldown shows it: what its module says of it ({@code document}; null when no module
     * names this type), the journals posted from it, and the import batch when it was uploaded.
     */
    record SourceDocumentView(String sourceType, String sourceRef, String module, SourceDocuments.Header document, List<JournalRef> journals,
            ImportBatch importBatch) {
    }

    /** The source documents of a journal: one per document it was posted from (usually one). */
    @Transactional(readOnly = true)
    public List<SourceDocumentView> sourcesOfJournal(UUID journalId) {
        requireJournalRead();
        var j = jdbc.sql("SELECT id, source_module, source_ref, idempotency_key, journal_type FROM acct.journal WHERE public_id = :id").param("id", journalId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Journal " + journalId));
        if (!journalVisible((Long) j[0])) {
            throw access.outOfScope(JOURNAL_READ, "Journal " + journalId);
        }
        var links = jdbc.sql("SELECT source_type, source_ref FROM acct.posting_link WHERE journal_id = :id ORDER BY id").param("id", j[0])
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        var batch = importBatch((String) j[3]);
        var out = new ArrayList<SourceDocumentView>();
        for (var l : links) {
            out.add(view(l[0], l[1], (String) j[1], batch));
        }
        if (out.isEmpty() && (j[2] != null || batch != null)) {
            // a manual or uploaded journal: its own reference, and the batch it came in
            out.add(new SourceDocumentView(null, (String) j[2], (String) j[1], null, journalsOf(null, (String) j[2], (Long) j[0]), batch));
        }
        return out;
    }

    /** A source document by its type and reference, as a journal names it. */
    @Transactional(readOnly = true)
    public SourceDocumentView source(String sourceType, String sourceRef) {
        requireJournalRead();
        if (sourceType == null || sourceType.isBlank() || sourceRef == null || sourceRef.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the source document's type and reference");
        }
        var module = jdbc.sql("""
                SELECT TOP 1 j.source_module FROM acct.posting_link l JOIN acct.journal j ON j.id = l.journal_id
                WHERE l.source_type = :t AND l.source_ref = :r""").param("t", sourceType.trim()).param("r", sourceRef.trim()).query(String.class).optional()
                .orElse(null);
        return view(sourceType.trim(), sourceRef.trim(), module, null);
    }

    private SourceDocumentView view(String type, String ref, String module, ImportBatch batch) {
        var journals = journalsOf(type, ref, null);
        if (journals.isEmpty() && !journalScope().everything()) {
            throw access.outOfScope(JOURNAL_READ, "Source document"); // another branch's document, or none posted
        }
        var header = sources.stream().filter(s -> s.sourceTypes().contains(type)).findFirst().flatMap(s -> s.find(type, ref)).orElse(null);
        return new SourceDocumentView(type, ref, module, header, journals, batch);
    }

    private List<JournalRef> journalsOf(String type, String ref, Long journalId) {
        if (type == null) {
            return jdbc.sql("""
                    SELECT j.public_id, j.journal_no, j.posting_date, j.status, j.total_debit, NULL, j.description FROM acct.journal j WHERE j.id = :id""")
                    .param("id", journalId).query(this::journalRef).list();
        }
        var params = new java.util.HashMap<String, Object>();
        var inScope = journalCondition(params);
        return jdbc.sql("""
                SELECT j.public_id, j.journal_no, j.posting_date, j.status, j.total_debit, l.event, j.description
                FROM acct.posting_link l JOIN acct.journal j ON j.id = l.journal_id
                WHERE l.source_type = :t AND l.source_ref = :r %s ORDER BY j.posting_date, j.id""".formatted(inScope)).params(params)
                .param("t", type).param("r", ref).query(this::journalRef).list();
    }

    /** The scope a user reads journals in from here: the journal permission's, else the statements' (Inc 163). */
    private ph.gov.pcso.fas.shared.security.DataScope journalScope() {
        var s = access.scopeOf(JOURNAL_READ);
        return s.isEmpty() ? access.scopeOf(StatementService.READ) : s;
    }

    /** " AND ..." keeping the journals (aliased j) with a line in the user's offices and funds; "" for head office. */
    private String journalCondition(java.util.Map<String, Object> params) {
        var s = journalScope();
        if (s.everything()) {
            return "";
        }
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(s, "djl.org_unit_id", "djl.fund_code", "dsc");
        params.putAll(f.params());
        return " AND EXISTS (SELECT 1 FROM acct.journal_line djl WHERE djl.journal_id = j.id AND " + f.sql() + ")";
    }

    private boolean journalVisible(long journalId) {
        var params = new java.util.HashMap<String, Object>();
        params.put("vj", journalId);
        return jdbc.sql("SELECT COUNT(*) FROM acct.journal j WHERE j.id = :vj" + journalCondition(params)).params(params).query(Long.class).single() > 0;
    }

    private JournalRef journalRef(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new JournalRef(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                money(rs.getBigDecimal(5)), rs.getString(6), rs.getString(7));
    }

    /** The import job behind a key written "import:{job}:{reference}" by the journal upload. */
    private ImportBatch importBatch(String idempotencyKey) {
        if (idempotencyKey == null || !idempotencyKey.startsWith("import:")) {
            return null;
        }
        var parts = idempotencyKey.split(":", 3);
        UUID id;
        try {
            id = UUID.fromString(parts[1]);
        } catch (RuntimeException e) {
            return null;
        }
        return jdbc.sql("""
                SELECT j.public_id, j.file_name, j.type_code, j.status, u.display_name, j.uploaded_at, j.committed_rows
                FROM imp.import_job j LEFT JOIN iam.v_user u ON u.id = j.uploaded_by WHERE j.public_id = :id""").param("id", id)
                .query((rs, n) -> new ImportBatch(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, java.time.LocalDateTime.class), (Integer) rs.getObject(7))).optional().orElse(null);
    }

    private void requireJournalRead() {
        if (access.scopeOf(JOURNAL_READ).isEmpty() && access.scopeOf(StatementService.READ).isEmpty()) {
            access.requireAny(JOURNAL_READ);
        }
    }

    // --- the cumulative balance of an account (TOR 7.5) ---

    /** One accounting period: the balance brought in, the debits and credits posted, and the cumulative balance at its end. */
    record CumulativeRow(int yearNo, int periodNo, String periodName, LocalDate startDate, LocalDate endDate, BigDecimal opening, BigDecimal debit,
            BigDecimal credit, BigDecimal net, BigDecimal cumulative, BigDecimal rangeMovement) {
    }

    /** Balances are signed debit-positive; {@code normalBalance} says which side the account normally carries. */
    record CumulativeBalance(String accountCode, String accountName, String accountType, String normalBalance, String fundCode, String coverage,
            LocalDate from, LocalDate to, BigDecimal opening, BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closing, List<CumulativeRow> periods) {
    }

    @Transactional(readOnly = true)
    public CumulativeBalance cumulative(String accountCode, int fromYear, int fromPeriod, int toYear, int toPeriod, String fundCode, UUID orgUnitId,
            ReportingDimensions.By dimension) {
        statements.requireRead();
        if (accountCode == null || accountCode.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the account");
        }
        if (toYear < fromYear || (toYear == fromYear && toPeriod < fromPeriod)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The first period must not come after the last");
        }
        if (toYear - fromYear >= MAX_YEARS) {
            throw new Errors.RuleViolation("RANGE_TOO_LONG", "Ask for at most " + MAX_YEARS + " fiscal years at a time");
        }
        var first = chart.period(fromYear, fromPeriod).orElseThrow(() -> new Errors.NotFound("Period " + fromPeriod + " of " + fromYear));
        var last = chart.period(toYear, toPeriod).orElseThrow(() -> new Errors.NotFound("Period " + toPeriod + " of " + toYear));
        var code = accountCode.trim();
        var account = chart.account(code, last.endDate()).or(() -> chart.account(code, first.startDate()))
                .orElseThrow(() -> new Errors.NotFound("Account " + code));
        var by = dimensions.filter(dimension == null ? ReportingDimensions.By.ALL : dimension, last.endDate());
        var narrowed = statements.narrow(units(orgUnitId, by, last.endDate()),
                fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT));
        var fund = narrowed.fundCode();
        var units = narrowed.orgUnitIds();
        // the account and every account below it (a summary account gathers its detail accounts)
        var ids = new HashSet<Long>();
        for (var a : chart.chartOn(last.endDate())) {
            if (a.selfAndAncestorIds().contains(account.id())) {
                ids.add(a.id());
            }
        }
        ids.add(account.id());
        // the balance brought in: everything posted before the first period
        var opening = ledger.balances(fromYear, fromPeriod - 1, fund, units).stream().filter(b -> ids.contains(b.accountId()))
                .map(LedgerApi.AccountBalance::closingBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        var rows = new ArrayList<CumulativeRow>();
        var running = opening;
        var totalDebit = BigDecimal.ZERO;
        var totalCredit = BigDecimal.ZERO;
        for (int y = fromYear; y <= toYear; y++) {
            int p1 = y == fromYear ? fromPeriod : 1;
            int p2 = y == toYear ? toPeriod : 99;
            var activity = new HashMap<Integer, BigDecimal[]>();
            for (var a : ledger.activity(y, p1, p2, fund, account.type())) {
                if (ids.contains(a.accountId()) && (units == null || units.contains(a.orgUnitId()))) {
                    var v = activity.computeIfAbsent(a.periodNo(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                    v[0] = v[0].add(a.debit());
                    v[1] = v[1].add(a.credit());
                }
            }
            for (int p = p1; p <= Math.min(p2, 40); p++) {
                var period = chart.period(y, p);
                if (period.isEmpty()) {
                    if (p2 == 99) {
                        break;
                    }
                    continue;
                }
                var v = activity.getOrDefault(p, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                var net = v[0].subtract(v[1]);
                var before = running;
                running = running.add(net);
                totalDebit = totalDebit.add(v[0]);
                totalCredit = totalCredit.add(v[1]);
                rows.add(new CumulativeRow(y, p, period.get().name(), period.get().startDate(), period.get().endDate(), money(before), money(v[0]),
                        money(v[1]), money(net), money(running), money(running.subtract(opening))));
            }
        }
        var normal = "ASSET".equals(account.type()) || "EXPENSE".equals(account.type()) ? "DEBIT" : "CREDIT";
        return new CumulativeBalance(account.code(), account.name(), account.type(), normal, fund, by.label(), first.startDate(), last.endDate(),
                money(opening), money(totalDebit), money(totalCredit), money(running), rows);
    }

    static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }
}

@RestController
@RequestMapping("/api/v1/reports/drilldown")
class ReportDrilldownController {

    private final ReportDrilldown drilldown;

    ReportDrilldownController(ReportDrilldown drilldown) {
        this.drilldown = drilldown;
    }

    /** The accounts (or, for a total, the lines) that make up a statement line, with the report's filters kept. */
    @GetMapping("/statement-line")
    public ReportDrilldown.LineComponents line(@RequestParam String code, @RequestParam int lineNo, @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer period, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf, @RequestParam(defaultValue = "false") boolean eliminate) {
        return drilldown.line(new ReportDrilldown.LineQuery(code, lineNo, year, period, from, to, fund, orgUnitId,
                new ReportingDimensions.By(dimensionUnitId, dimensionAsOf), eliminate));
    }

    /** The source documents a journal was posted from, with every journal posted from each and the import batch. */
    @GetMapping("/journal-sources")
    public List<ReportDrilldown.SourceDocumentView> journalSources(@RequestParam UUID journalId) {
        return drilldown.sourcesOfJournal(journalId);
    }

    @GetMapping("/source-document")
    public ReportDrilldown.SourceDocumentView source(@RequestParam String type, @RequestParam String ref) {
        return drilldown.source(type, ref);
    }

    /** The cumulative balance of an account (and the accounts below it) period by period over any range, across years. */
    @GetMapping("/cumulative-balance")
    public ReportDrilldown.CumulativeBalance cumulative(@RequestParam String account, @RequestParam int fromYear, @RequestParam int fromPeriod,
            @RequestParam int toYear, @RequestParam int toPeriod, @RequestParam(required = false) String fund, @RequestParam(required = false) UUID orgUnitId,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return drilldown.cumulative(account, fromYear, fromPeriod, toYear, toPeriod, fund, orgUnitId, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }
}
