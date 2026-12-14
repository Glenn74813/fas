package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Financial statements built from approved, effective-dated layouts (TOR 6.1-6.4). A statement for a period uses the
 * layout in force on the period's last day and shows which accounts with balances no line maps, so a layout gap is
 * visible instead of silently dropping money. Layouts are PCSO/COA formats (CL-010); none is seeded. Lines can take
 * opening balances, the year's activity, closing balances or cash flows, and statements can be compared with up to four
 * earlier years (MP-5.6-06, 5.6-09, 5.6-15).
 */
@Service
class StatementService {

    static final String READ = "acct:report:read";
    static final String MANAGE = "rpt:statement:manage";
    static final String WORKFLOW = "RPT_STATEMENT";
    static final String CASH_ACCOUNTS_KEY = "fr.cash-accounts";
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_\\-]{1,29}");

    private final StatementRepository statements;
    private final StatementVersionRepository versions;
    private final ChartApi chart;
    private final LedgerApi ledger;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final ConfigLookup config;
    private final ReportingDimensions dimensions;

    StatementService(StatementRepository statements, StatementVersionRepository versions, ChartApi chart, LedgerApi ledger,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, ConfigLookup config, ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.config = config;
        this.statements = statements;
        this.versions = versions;
        this.chart = chart;
        this.ledger = ledger;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
    }

    /** @param columns the statement's columns (the components of equity of the changes in equity), or none */
    record LayoutInput(String code, String name, String basis, LocalDate effectiveFrom, List<StatementLayout.Line> lines,
            String reason, List<StatementLayout.Column> columns) {

        LayoutInput(String code, String name, String basis, LocalDate effectiveFrom, List<StatementLayout.Line> lines, String reason) {
            this(code, name, basis, effectiveFrom, lines, reason, null);
        }
    }

    record VersionView(UUID id, LocalDate effectiveFrom, String status, String reason, List<StatementLayout.Line> lines, List<StatementLayout.Column> columns) {
    }

    record StatementView(String code, String name, String basis, List<VersionView> versions) {
    }

    record Report(String code, String name, String basis, String periodName, LocalDate asOf, String fundCode,
            LocalDate layoutEffectiveFrom, List<StatementLayout.Result> lines, List<String> unmappedAccounts, List<Comparative> comparatives,
            List<String> columns, List<List<BigDecimal>> columnAmounts, String coverage) {
    }

    @Transactional(readOnly = true)
    public List<StatementView> list() {
        access.require(READ);
        return statements.findAllByOrderByCodeAsc().stream().map(s -> new StatementView(s.getCode(), s.getName(),
                s.getBasis().name(), versions.findByStatementIdOrderByEffectiveFromDesc(s.getId()).stream()
                        .map(v -> new VersionView(v.getPublicId(), v.getEffectiveFrom(), v.getStatus().name(), v.getReason(),
                                lines(v.getLinesJson()), columns(v.getLinesJson()))).toList())).toList();
    }

    @Transactional
    public VersionView propose(LayoutInput in) {
        access.require(MANAGE);
        var code = in.code() == null ? "" : in.code().trim().toUpperCase();
        if (!CODE.matcher(code).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", "Statement codes are 2-30 characters: A-Z, 0-9, '_' and '-'");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the authority for the layout (e.g. the COA prescribed format)");
        }
        var problems = StatementLayout.validate(in.lines());
        if (problems.isEmpty()) {
            problems = StatementLayout.validateColumns(in.columns(), in.lines());
        }
        if (problems.isEmpty()) {
            problems = accountProblems(in.lines(), in.effectiveFrom() == null ? clock.today() : in.effectiveFrom());
            problems.addAll(columnProblems(in.columns(), in.effectiveFrom() == null ? clock.today() : in.effectiveFrom()));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_LAYOUT", "The layout is not valid", problems);
        }
        var statement = statements.findByCode(code).orElseGet(() -> {
            Statement.Basis basis;
            try {
                basis = Statement.Basis.valueOf(in.basis());
            } catch (RuntimeException e) {
                throw new Errors.RuleViolation("INVALID_BASIS", "Basis must be BALANCE (as-of balances), ACTIVITY (year-to-date movement) "
                        + "or CASH_FLOW (cash brought in by each counterpart account)");
            }
            if (in.name() == null || in.name().isBlank()) {
                throw new Errors.RuleViolation("REQUIRED", "A statement name is required");
            }
            return statements.save(new Statement(code, in.name().trim(), basis, clock.now()));
        });
        if (versions.existsByStatementIdAndStatus(statement.getId(), StatementVersion.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("LAYOUT_PENDING", "A layout for " + code + " is already awaiting approval");
        }
        var from = in.effectiveFrom() == null ? clock.today() : in.effectiveFrom();
        var v = versions.save(new StatementVersion(statement.getId(), from, toJson(in.lines(), in.columns()), in.reason().trim(),
                currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("financialreporting", "statement", "STATEMENT_LAYOUT_PROPOSED").object("Statement", code)
                .reason(in.reason()).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, v.getPublicId().toString(), "Statement layout " + code + " from " + from,
                null, null, null, null, Set.of()));
        return new VersionView(v.getPublicId(), from, v.getStatus().name(), v.getReason(), in.lines(), in.columns() == null ? List.of() : in.columns());
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var v = versions.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                if (versions.approvedOn(v.getStatementId(), v.getEffectiveFrom()).stream()
                        .anyMatch(x -> x.getEffectiveFrom().equals(v.getEffectiveFrom()))) {
                    throw new Errors.Conflict("LAYOUT_EXISTS", "An approved layout already starts on " + v.getEffectiveFrom());
                }
                v.decide(StatementVersion.Status.APPROVED, e.actorUserId(), clock.now());
            }
            case REJECTED, RETURNED -> v.decide(StatementVersion.Status.REJECTED, e.actorUserId(), clock.now());
            case CANCELLED -> v.decide(StatementVersion.Status.WITHDRAWN, null, clock.now());
        }
        audit.record(AuditEntry.of("financialreporting", "statement", "STATEMENT_LAYOUT_" + v.getStatus().name())
                .object("StatementVersion", v.getPublicId()).reason(e.reason()).build());
    }

    /** The same statement for an earlier year, with the layout of the statement it is compared with (MP-5.6-15). */
    record Comparative(int yearNo, String periodName, LocalDate asOf, List<BigDecimal> amounts) {
    }

    @Transactional(readOnly = true)
    public Report run(String code, int yearNo, int periodNo, String fundCode) {
        return run(code, yearNo, periodNo, fundCode, 0);
    }

    /**
     * The statement for a period, with up to four earlier years for comparison: each earlier year is computed for the
     * same period number with the current layout, so the columns are comparable.
     */
    @Transactional(readOnly = true)
    public Report run(String code, int yearNo, int periodNo, String fundCode, int compareYears) {
        return run(code, yearNo, periodNo, fundCode, compareYears, ReportingDimensions.By.ALL);
    }

    /**
     * The statement of the offices under a unit of a reporting dimension (TOR 1.2): what was posted to those offices,
     * grouped as the structure stood at the end of the period or as it stands now (TOR 1.4). The comparative years take
     * the same offices.
     */
    @Transactional(readOnly = true)
    public Report run(String code, int yearNo, int periodNo, String fundCode, int compareYears, ReportingDimensions.By dimension) {
        access.requireAny(READ);
        if (compareYears < 0 || compareYears > 4) {
            throw new Errors.RuleViolation("INVALID_COMPARISON", "Compare with up to four earlier years (five years in all)");
        }
        var s = statements.findByCode(code).orElseThrow(() -> new Errors.NotFound("Statement " + code));
        var period = chart.period(yearNo, periodNo).orElseThrow(() -> new Errors.NotFound("Period " + periodNo + " of " + yearNo));
        var layout = versions.approvedOn(s.getId(), period.endDate()).stream().findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("NO_LAYOUT", "No approved layout of " + code + " is in force on "
                        + period.endDate()));
        var lines = lines(layout.getLinesJson());
        var columns = columns(layout.getLinesJson());
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase();
        return runLines(s.getCode(), s.getName(), s.getBasis(), lines, columns, layout.getEffectiveFrom(), yearNo, periodNo, fund, compareYears, null,
                dimensions.filter(dimension, period.endDate()));
    }

    /**
     * A statement from lines held in code rather than an approved layout (the COA statements page), computed the same way.
     * {@code cash} names the cash and cash-equivalent accounts; null takes them from {@value #CASH_ACCOUNTS_KEY}.
     */
    @Transactional(readOnly = true)
    public Report runFixed(String code, String name, Statement.Basis basis, List<StatementLayout.Line> lines, List<StatementLayout.Column> columns,
            LocalDate since, int yearNo, int periodNo, String fundCode, int compareYears, Set<String> cash) {
        return runFixed(code, name, basis, lines, columns, since, yearNo, periodNo, fundCode, compareYears, cash, ReportingDimensions.By.ALL);
    }

    /** As above for the offices under a unit of a reporting dimension (TOR 1.2, 1.4). */
    @Transactional(readOnly = true)
    public Report runFixed(String code, String name, Statement.Basis basis, List<StatementLayout.Line> lines, List<StatementLayout.Column> columns,
            LocalDate since, int yearNo, int periodNo, String fundCode, int compareYears, Set<String> cash, ReportingDimensions.By dimension) {
        access.requireAny(READ);
        if (compareYears < 0 || compareYears > 4) {
            throw new Errors.RuleViolation("INVALID_COMPARISON", "Compare with up to four earlier years (five years in all)");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase();
        var period = chart.period(yearNo, periodNo).orElseThrow(() -> new Errors.NotFound("Period " + periodNo + " of " + yearNo));
        return runLines(code, name, basis, lines, columns, since, yearNo, periodNo, fund, compareYears, cash, dimensions.filter(dimension, period.endDate()));
    }

    void requireRead() {
        access.requireAny(READ);
    }

    /** A report's offices and fund narrowed to the offices the user may report on (Inc 163; head office: unchanged). */
    ph.gov.pcso.fas.shared.security.DataScope.Narrowed narrow(Set<Long> units, String fund) {
        return access.scopeOf(READ).narrow(units, fund);
    }

    /**
     * The posted amounts behind a statement's lines for a period, on each basis the layout uses (TOR 7.7 drilldown,
     * increment 82): computed exactly as the statement is, so the components of a line add up to the line.
     */
    java.util.Map<StatementLayout.Basis, List<StatementLayout.Posted>> postedFor(Statement.Basis basis, Set<String> cash, List<StatementLayout.Line> lines,
            int yearNo, int periodNo, String fund, LocalDate asOf, Set<Long> units) {
        return posted(basis, cash, lines, yearNo, periodNo, fund, asOf, units).posted();
    }


    private Report runLines(String code, String name, Statement.Basis basis, List<StatementLayout.Line> lines, List<StatementLayout.Column> columns,
            LocalDate since, int yearNo, int periodNo, String fund, int compareYears, Set<String> cash, ReportingDimensions.Filter by) {
        var period = chart.period(yearNo, periodNo).orElseThrow(() -> new Errors.NotFound("Period " + periodNo + " of " + yearNo));
        var narrowed = narrow(by.all() ? null : by.unitIds(), fund);
        var units = narrowed.orgUnitIds();
        fund = narrowed.fundCode();
        var computed = compute(basis, cash, lines, yearNo, periodNo, fund, period.endDate(), units);
        var byColumn = columns.isEmpty() ? List.<List<BigDecimal>>of() : computeColumns(basis, cash, lines, columns, yearNo, periodNo, fund, period.endDate(), units);
        var comparatives = new ArrayList<Comparative>();
        for (int k = 1; k <= compareYears; k++) {
            var earlier = chart.period(yearNo - k, periodNo);
            if (earlier.isEmpty()) {
                continue; // no such year in the system
            }
            var c = compute(basis, cash, lines, yearNo - k, periodNo, fund, earlier.get().endDate(), units);
            comparatives.add(new Comparative(yearNo - k, earlier.get().name(), earlier.get().endDate(),
                    c.lines().stream().map(StatementLayout.Result::amount).toList()));
        }
        return new Report(code, name, basis.name(), period.name(), period.endDate(), fund, since,
                computed.lines(), computed.unmappedAccounts(), comparatives, columns.stream().map(StatementLayout.Column::label).toList(), byColumn, by.label());
    }

    private List<List<BigDecimal>> computeColumns(Statement.Basis statementBasis, Set<String> cash, List<StatementLayout.Line> lines, List<StatementLayout.Column> columns, int yearNo, int periodNo,
            String fund, LocalDate asOf, Set<Long> units) {
        var p = posted(statementBasis, cash, lines, yearNo, periodNo, fund, asOf, units);
        return StatementLayout.byColumn(lines, columns, p.basis(), p.posted());
    }

    private record PostedSet(StatementLayout.Basis basis, java.util.Map<StatementLayout.Basis, List<StatementLayout.Posted>> posted) {
    }

    private StatementLayout.Computed compute(Statement.Basis statementBasis, Set<String> cash, List<StatementLayout.Line> lines, int yearNo, int periodNo, String fund,
            LocalDate asOf, Set<Long> units) {
        var p = posted(statementBasis, cash, lines, yearNo, periodNo, fund, asOf, units);
        return StatementLayout.compute(lines, p.basis(), p.posted());
    }

    /** {@code units}: the offices whose postings count (null for all; TOR 1.2). */
    private PostedSet posted(Statement.Basis statementBasis, Set<String> cashCodes, List<StatementLayout.Line> lines, int yearNo, int periodNo, String fund, LocalDate asOf,
            Set<Long> units) {
        var codes = new HashMap<Long, String>();
        var ancestry = new HashMap<Long, List<Long>>();
        for (var a : chart.chartOn(asOf)) {
            codes.put(a.id(), a.code());
            ancestry.put(a.id(), a.selfAndAncestorIds());
        }
        java.util.function.Function<LedgerApi.AccountBalance, List<String>> up = b -> ancestry.getOrDefault(b.accountId(), List.of(b.accountId())).stream()
                .map(id -> codes.getOrDefault(id, b.code())).toList();
        var basis = switch (statementBasis) {
            case BALANCE -> StatementLayout.Basis.CLOSING;
            case ACTIVITY -> StatementLayout.Basis.ACTIVITY;
            case CASH_FLOW -> StatementLayout.Basis.CASH_FLOW;
        };
        var posted = new java.util.EnumMap<StatementLayout.Basis, List<StatementLayout.Posted>>(StatementLayout.Basis.class);
        var balances = ledger.balances(yearNo, periodNo, fund, units);
        posted.put(StatementLayout.Basis.CLOSING, balances.stream().map(b -> new StatementLayout.Posted(b.code(), up.apply(b), b.closingBalance())).toList());
        posted.put(StatementLayout.Basis.ACTIVITY, balances.stream().map(b -> new StatementLayout.Posted(b.code(), up.apply(b), b.ytdActivity())).toList());
        posted.put(StatementLayout.Basis.OPENING, balances.stream()
                .map(b -> new StatementLayout.Posted(b.code(), up.apply(b), b.closingBalance().subtract(b.ytdActivity()))).toList());
        // corrections of prior-period errors (PPSAS 3): those posted this year belong to the opening balances, not the year's
        // activity; those posted later restate this year's closing balances
        java.util.function.Function<LedgerApi.Restatement, List<String>> upR = r -> ancestry.getOrDefault(r.accountId(), List.of(r.accountId())).stream()
                .map(id -> codes.getOrDefault(id, r.code())).toList();
        var corrections = ledger.restatements(yearNo, null, fund, units);
        if (!corrections.isEmpty()) {
            var opening = new ArrayList<>(posted.get(StatementLayout.Basis.OPENING));
            var activity = new ArrayList<>(posted.get(StatementLayout.Basis.ACTIVITY));
            for (var r : corrections) {
                opening.add(new StatementLayout.Posted(r.code(), upR.apply(r), r.amount()));
                activity.add(new StatementLayout.Posted(r.code(), upR.apply(r), r.amount().negate()));
            }
            posted.put(StatementLayout.Basis.OPENING, opening);
            posted.put(StatementLayout.Basis.ACTIVITY, activity);
        }
        var restating = ledger.restatements(null, yearNo, fund, units);
        if (!restating.isEmpty()) {
            var closing = new ArrayList<>(posted.get(StatementLayout.Basis.CLOSING));
            restating.forEach(r -> closing.add(new StatementLayout.Posted(r.code(), upR.apply(r), r.amount())));
            posted.put(StatementLayout.Basis.CLOSING, closing);
        }
        var needsCash = basis == StatementLayout.Basis.CASH_FLOW || lines.stream().anyMatch(l -> l.basis() == StatementLayout.Basis.CASH_FLOW);
        if (needsCash) {
            var cash = cashCodes != null ? cashCodes : cashAccounts(asOf);
            var cashIds = new java.util.HashSet<Long>();
            ancestry.forEach((id, chain) -> {
                if (chain.stream().map(codes::get).anyMatch(cash::contains)) {
                    cashIds.add(id);
                }
            });
            posted.put(StatementLayout.Basis.CASH_FLOW, ledger.cashFlows(yearNo, periodNo, fund, cashIds, units).stream()
                    .map(b -> new StatementLayout.Posted(b.code(), up.apply(b), b.ytdActivity())).toList());
        }
        return new PostedSet(basis, posted);
    }

    /** A statement's lines from wherever they are kept: an approved layout, the COA set in code, or a fund utilization format. */
    record LayoutDef(String code, String name, Statement.Basis basis, List<StatementLayout.Line> lines, LocalDate effectiveFrom, String source) {
    }

    /** The approved layout of {@code code} in force on {@code date}, if any (no permission check: the caller checks). */
    java.util.Optional<LayoutDef> approvedLayout(String code, LocalDate date) {
        return statements.findByCode(code.trim().toUpperCase()).flatMap(s -> versions.approvedOn(s.getId(), date).stream().findFirst()
                .map(v -> new LayoutDef(s.getCode(), s.getName(), s.getBasis(), lines(v.getLinesJson()), v.getEffectiveFrom(), "APPROVED_LAYOUT")));
    }

    /** The component columns of the approved layout in force on {@code date} (none when it has none). */
    List<StatementLayout.Column> approvedColumns(String code, LocalDate date) {
        return statements.findByCode(code.trim().toUpperCase()).flatMap(s -> versions.approvedOn(s.getId(), date).stream().findFirst())
                .map(v -> columns(v.getLinesJson())).orElse(List.of());
    }

    /** PCSO's cash and cash-equivalent accounts for the cash flow statement ({@value #CASH_ACCOUNTS_KEY}); none is assumed. */
    Set<String> cashAccounts(LocalDate date) {
        var v = config.effective(CASH_ACCOUNTS_KEY, date).orElseThrow(() -> new Errors.RuleViolation("CASH_ACCOUNTS_NOT_SET",
                "No approved " + CASH_ACCOUNTS_KEY + " is in force on " + date + "; ask Accounting to name the cash and cash-equivalent accounts"));
        return Set.copyOf(CashAccountsValidator.parse(v.value(), json));
    }

    /** A layout without columns is kept as its list of lines; one with columns as {"columns": [...], "lines": [...]}. */
    private String toJson(List<StatementLayout.Line> lines, List<StatementLayout.Column> columns) {
        try {
            return columns == null || columns.isEmpty() ? json.writeValueAsString(lines) : json.writeValueAsString(Map.of("columns", columns, "lines", lines));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<StatementLayout.Column> columns(String s) {
        if (!s.trim().startsWith("{")) {
            return List.of();
        }
        try {
            return json.convertValue(json.readTree(s).get("columns"), new TypeReference<List<StatementLayout.Column>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<StatementLayout.Line> lines(String s) {
        try {
            if (s.trim().startsWith("{")) {
                return json.convertValue(json.readTree(s).get("lines"), new TypeReference<List<StatementLayout.Line>>() {
                });
            }
            return json.readValue(s, new TypeReference<List<StatementLayout.Line>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The accounts of the columns must exist, and none may make up two columns. */
    private List<ph.gov.pcso.fas.shared.error.DomainException.Violation> columnProblems(List<StatementLayout.Column> columns, LocalDate date) {
        var problems = new java.util.ArrayList<ph.gov.pcso.fas.shared.error.DomainException.Violation>();
        if (columns == null || columns.isEmpty()) {
            return problems;
        }
        var known = new java.util.HashSet<String>();
        chart.chartOn(date).forEach(a -> known.add(a.code()));
        var seen = new java.util.HashMap<String, String>();
        for (var c : columns) {
            for (var code : c.accounts()) {
                if (!known.contains(code)) {
                    problems.add(new ph.gov.pcso.fas.shared.error.DomainException.Violation("columns", "UNKNOWN_ACCOUNT",
                            "Column \u201c" + c.label() + "\u201d names " + code + ", which is not in the chart on " + date));
                } else if (seen.putIfAbsent(code, c.label()) != null) {
                    problems.add(new ph.gov.pcso.fas.shared.error.DomainException.Violation("columns", "COUNTED_TWICE",
                            "Account " + code + " is in columns \u201c" + seen.get(code) + "\u201d and \u201c" + c.label() + "\u201d"));
                }
            }
        }
        return problems;
    }

    /**
     * The accounts a layout maps must exist, and no account may be counted twice on the same basis: neither mapped on
     * two lines nor mapped under one line through a parent mapped on another.
     */
    private List<ph.gov.pcso.fas.shared.error.DomainException.Violation> accountProblems(List<StatementLayout.Line> lines, LocalDate date) {
        var problems = new java.util.ArrayList<ph.gov.pcso.fas.shared.error.DomainException.Violation>();
        var chartOn = chart.chartOn(date);
        var byCode = new java.util.HashMap<String, ph.gov.pcso.fas.accounting.ChartApi.AccountRef>();
        var codeById = new java.util.HashMap<Long, String>();
        chartOn.forEach(a -> {
            byCode.put(a.code(), a);
            codeById.put(a.id(), a.code());
        });
        // basis key → code → the line that maps it
        var mapped = new java.util.HashMap<String, java.util.Map<String, Integer>>();
        // basis key → line → the codes it leaves out
        var excluded = new java.util.HashMap<String, java.util.Map<Integer, java.util.Set<String>>>();
        for (var l : lines) {
            if (l.kind() != StatementLayout.Kind.ACCOUNTS) {
                continue;
            }
            var basis = l.basis() == null ? "STATEMENT" : l.basis().name();
            // "!code" leaves an account under the line's own to another line: it must exist, and is not mapped here
            for (var code : l.accounts()) {
                if (code.startsWith("!") && !byCode.containsKey(code.substring(1))) {
                    problems.add(new ph.gov.pcso.fas.shared.error.DomainException.Violation("line " + l.lineNo(), "UNKNOWN_ACCOUNT",
                            "Line " + l.lineNo() + " leaves out " + code.substring(1) + ", which is not in the chart on " + date));
                }
            }
            excluded.computeIfAbsent(basis, k -> new java.util.HashMap<>()).put(l.lineNo(),
                    l.accounts().stream().filter(c -> c.startsWith("!")).map(c -> c.substring(1)).collect(java.util.stream.Collectors.toSet()));
            for (var code : StatementLayout.included(l)) {
                if (!byCode.containsKey(code)) {
                    problems.add(new ph.gov.pcso.fas.shared.error.DomainException.Violation("line " + l.lineNo(), "UNKNOWN_ACCOUNT",
                            "Line " + l.lineNo() + " maps " + code + ", which is not in the chart on " + date));
                    continue;
                }
                var seen = mapped.computeIfAbsent(basis, k -> new java.util.HashMap<>());
                var other = seen.putIfAbsent(code, l.lineNo());
                if (other != null && other != l.lineNo()) {
                    problems.add(new ph.gov.pcso.fas.shared.error.DomainException.Violation("line " + l.lineNo(), "COUNTED_TWICE",
                            "Account " + code + " is on lines " + other + " and " + l.lineNo() + "; it would be counted twice"));
                }
            }
        }
        for (var e : mapped.entrySet()) {
            for (var m : e.getValue().entrySet()) {
                var ids = byCode.get(m.getKey()).selfAndAncestorIds();
                var chain = ids.stream().map(codeById::get).toList(); // the account, then its ancestors
                for (var id : ids.subList(1, ids.size())) {
                    var ancestor = codeById.get(id);
                    var line = ancestor == null ? null : e.getValue().get(ancestor);
                    // not counted twice when the ancestor's line leaves out the account or an account between them
                    var out = line == null ? java.util.Set.<String>of() : excluded.getOrDefault(e.getKey(), java.util.Map.of()).getOrDefault(line, java.util.Set.of());
                    var leftOut = chain.subList(0, chain.indexOf(ancestor)).stream().anyMatch(out::contains);
                    if (line != null && !line.equals(m.getValue()) && !leftOut) {
                        problems.add(new ph.gov.pcso.fas.shared.error.DomainException.Violation("line " + m.getValue(), "COUNTED_TWICE",
                                "Account " + m.getKey() + " on line " + m.getValue() + " is already counted under " + ancestor + " on line " + line));
                    }
                }
            }
        }
        return problems;
    }
}
