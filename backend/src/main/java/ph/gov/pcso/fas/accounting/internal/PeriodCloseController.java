package ph.gov.pcso.fas.accounting.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * The year-end worksheet (TOR 5.1): the year's trial balance before adjustments (the twelve months), each adjustment
 * period's entries (year-end, COA audit and other adjustments, closing entries apart), the trial balance after
 * adjustments, the closing entries, and the post-closing balances carried into the next year.
 */
@Service
class AdjustedTrialBalance {

    record AdjustmentColumn(int periodNo, String name, String purpose, String status) {
    }

    /** Amounts are debit-positive; {@code adjustments} has one amount per adjustment column. */
    record Row(String accountCode, String accountName, String accountType, BigDecimal unadjusted, List<BigDecimal> adjustments,
            BigDecimal adjusted, BigDecimal closing, BigDecimal postClosing) {
    }

    /** {@code *Debit}/{@code *Credit}: the column totals; a column is in balance when they agree. */
    record Worksheet(int yearNo, String fundCode, List<AdjustmentColumn> columns, List<Row> rows, BigDecimal unadjustedDebit,
            BigDecimal unadjustedCredit, BigDecimal adjustedDebit, BigDecimal adjustedCredit, BigDecimal postClosingDebit,
            BigDecimal postClosingCredit, boolean balanced, boolean closingEntriesPosted) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final PeriodService periods;
    private final PeriodCloseService closing;

    AdjustedTrialBalance(JdbcClient jdbc, AccessGuard access, PeriodService periods, PeriodCloseService closing) {
        this.jdbc = jdbc;
        this.access = access;
        this.periods = periods;
        this.closing = closing;
    }

    @Transactional(readOnly = true)
    public Worksheet worksheet(int yearNo, String fundCode) {
        access.require(LedgerReports.READ);
        var fy = periods.year(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase();
        var columns = new ArrayList<AdjustmentColumn>();
        var index = new HashMap<Integer, Integer>();
        for (var p : periods.periodsOf(fy)) {
            if (p.getKind() == AccountingPeriod.Kind.ADJUSTMENT) {
                index.put(p.getPeriodNo(), columns.size());
                columns.add(new AdjustmentColumn(p.getPeriodNo(), p.getName(), closing.purpose(p.getId()), p.getStatus().name()));
            }
        }
        var acc = new TreeMap<String, BigDecimal[]>(); // code -> unadjusted, adj..., closing
        var meta = new HashMap<String, String[]>();
        var prior = new BigDecimal[] {BigDecimal.ZERO};
        var width = columns.size() + 2;
        jdbc.sql("""
                SELECT a.code, a.account_type, y.year_no, p.period_no, j.entry_kind, SUM(l.debit - l.credit), a.id
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.accounting_period p ON p.id = j.period_id JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND y.year_no <= :year AND (:fund IS NULL OR l.fund_code = :fund)
                GROUP BY a.code, a.account_type, y.year_no, p.period_no, j.entry_kind, a.id
                """).param("year", yearNo).param("fund", new SqlParameterValue(Types.NVARCHAR, fund)).query(rs -> {
                    var code = rs.getString(1);
                    var type = rs.getString(2);
                    var amount = rs.getBigDecimal(6);
                    var balanceSheet = type.equals("ASSET") || type.equals("LIABILITY") || type.equals("EQUITY");
                    if (rs.getInt(3) < yearNo && !balanceSheet) {
                        prior[0] = prior[0].add(amount); // results of earlier years not closed
                        return;
                    }
                    var a = acc.computeIfAbsent(code, k -> zeros(width));
                    meta.putIfAbsent(code, new String[] {type, Long.toString(rs.getLong(7))});
                    if (rs.getInt(3) < yearNo || rs.getInt(4) <= 12) {
                        a[0] = a[0].add(amount);
                    } else if ("CLOSING".equals(rs.getString(5))) {
                        a[width - 1] = a[width - 1].add(amount);
                    } else {
                        var i = index.get(rs.getInt(4));
                        a[1 + (i == null ? 0 : i)] = a[1 + (i == null ? 0 : i)].add(amount);
                    }
                });
        var names = new HashMap<String, String>();
        if (!meta.isEmpty()) {
            jdbc.sql("""
                    SELECT a.code, v.name FROM acct.account a
                    OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :asOf
                                 ORDER BY av.valid_from DESC) v
                    WHERE a.code IN (:codes)
                    """).param("asOf", fy.getEndDate()).param("codes", List.copyOf(meta.keySet()))
                    .query(rs -> {
                        names.put(rs.getString(1), rs.getString(2));
                    });
        }
        var rows = new ArrayList<Row>();
        if (prior[0].signum() != 0) {
            rows.add(new Row(null, "Unclosed results of prior years", "EQUITY", prior[0], zeroList(columns.size()), prior[0], BigDecimal.ZERO, prior[0]));
        }
        for (var e : acc.entrySet()) {
            var a = e.getValue();
            var adj = new ArrayList<BigDecimal>();
            var adjusted = a[0];
            for (int i = 0; i < columns.size(); i++) {
                adj.add(a[1 + i]);
                adjusted = adjusted.add(a[1 + i]);
            }
            var post = adjusted.add(a[width - 1]);
            if (a[0].signum() == 0 && adjusted.signum() == 0 && post.signum() == 0 && adj.stream().allMatch(x -> x.signum() == 0)) {
                continue;
            }
            rows.add(new Row(e.getKey(), names.get(e.getKey()), meta.get(e.getKey())[0], a[0], adj, adjusted, a[width - 1], post));
        }
        var ud = side(rows, Row::unadjusted, true);
        var uc = side(rows, Row::unadjusted, false);
        var ad = side(rows, Row::adjusted, true);
        var ac = side(rows, Row::adjusted, false);
        var pd = side(rows, Row::postClosing, true);
        var pc = side(rows, Row::postClosing, false);
        return new Worksheet(yearNo, fund, columns, rows, ud, uc, ad, ac, pd, pc,
                ud.compareTo(uc) == 0 && ad.compareTo(ac) == 0 && pd.compareTo(pc) == 0, fy.isClosed());
    }

    private static BigDecimal side(List<Row> rows, java.util.function.Function<Row, BigDecimal> f, boolean debit) {
        return rows.stream().map(f).filter(v -> debit ? v.signum() > 0 : v.signum() < 0).map(BigDecimal::abs).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal[] zeros(int n) {
        var a = new BigDecimal[n];
        java.util.Arrays.fill(a, BigDecimal.ZERO);
        return a;
    }

    private static List<BigDecimal> zeroList(int n) {
        return java.util.Collections.nCopies(n, BigDecimal.ZERO);
    }
}

@RestController
@RequestMapping("/api/v1/accounting")
class PeriodCloseController {

    private final PeriodService periods;
    private final PeriodCloseService closing;
    private final AdjustedTrialBalance worksheet;

    PeriodCloseController(PeriodService periods, PeriodCloseService closing, AdjustedTrialBalance worksheet) {
        this.periods = periods;
        this.closing = closing;
        this.worksheet = worksheet;
    }

    record CloseBody(@NotNull AccountingPeriod.Status status, @NotBlank @Size(max = 1000) String reason, Map<String, String> overrides) {
    }

    record ReasonBody(@NotBlank @Size(max = 1000) String reason) {
    }

    record PurposeBody(@Size(max = 200) String purpose, @NotBlank @Size(max = 1000) String reason) {
    }

    record ModuleCloseBody(@NotBlank String module, @NotBlank @Size(max = 1000) String reason) {
    }

    /** The closing checklist of a period for a soft or hard close (TOR 5.2). */
    @GetMapping("/periods/{id}/checklist")
    public PeriodCloseService.Checklist checklist(@PathVariable UUID id, @RequestParam(defaultValue = "SOFT_CLOSED") AccountingPeriod.Status status) {
        return closing.checklist(id, status);
    }

    /** Opens or closes a period; a close runs the checklist, failed items closed anyway need an override reason each. */
    @PostMapping("/periods/{id}/close")
    public PeriodService.PeriodView close(@PathVariable UUID id, @Valid @RequestBody CloseBody b) {
        return periods.transition(id, b.status(), b.reason(), b.overrides() == null ? Map.of() : b.overrides());
    }

    @PutMapping("/periods/{id}/purpose")
    public PeriodService.PeriodView purpose(@PathVariable UUID id, @Valid @RequestBody PurposeBody b) {
        closing.changePurpose(id, b.purpose(), b.reason());
        return periods.periodView(periods.byPublicId(id).orElseThrow());
    }

    @GetMapping("/closing/modules")
    public List<PeriodCloseService.ModuleOption> modules() {
        return closing.modules();
    }

    @PostMapping("/periods/{id}/module-closes")
    public PeriodService.PeriodView closeModule(@PathVariable UUID id, @Valid @RequestBody ModuleCloseBody b) {
        closing.closeModule(id, b.module(), b.reason());
        return periods.periodView(periods.byPublicId(id).orElseThrow());
    }

    @PostMapping("/periods/{id}/module-closes/{module}/reopen")
    public PeriodService.PeriodView reopenModule(@PathVariable UUID id, @PathVariable String module, @Valid @RequestBody ReasonBody b) {
        closing.reopenModule(id, module, b.reason());
        return periods.periodView(periods.byPublicId(id).orElseThrow());
    }

    @PostMapping("/fiscal-years/{yearNo}/adjustment-periods")
    public PeriodService.YearView addAdjustmentPeriods(@PathVariable int yearNo, @Valid @RequestBody ReasonBody b) {
        return periods.addAdjustmentPeriods(yearNo, b.reason());
    }

    @GetMapping("/fiscal-years/{yearNo}/closing-history")
    public List<PeriodCloseService.HistoryEvent> history(@PathVariable int yearNo) {
        return closing.history(yearNo);
    }

    @GetMapping(value = "/fiscal-years/{yearNo}/closing-history.csv", produces = "text/csv")
    public ResponseEntity<byte[]> historyCsv(@PathVariable int yearNo) throws IOException {
        var out = new StringWriter();
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT.builder().setHeader("When", "Period", "Event", "By", "Reason", "Detail").get())) {
            for (var e : closing.history(yearNo)) {
                csv.printRecord(e.at(), cell(e.periodName()), cell(e.event()), cell(e.by()), cell(e.reason()), cell(e.detail()));
            }
        }
        return csv("closing-history-" + yearNo + ".csv", out);
    }

    @GetMapping("/fiscal-years/{yearNo}/adjusted-trial-balance")
    public AdjustedTrialBalance.Worksheet adjustedTrialBalance(@PathVariable int yearNo, @RequestParam(required = false) String fund) {
        return worksheet.worksheet(yearNo, fund);
    }

    @GetMapping(value = "/fiscal-years/{yearNo}/adjusted-trial-balance.csv", produces = "text/csv")
    public ResponseEntity<byte[]> adjustedTrialBalanceCsv(@PathVariable int yearNo, @RequestParam(required = false) String fund) throws IOException {
        var w = worksheet.worksheet(yearNo, fund);
        var header = new ArrayList<String>(List.of("Account", "Title", "Type", "Before adjustments"));
        w.columns().forEach(c -> header.add(c.name() + (c.purpose() == null ? "" : " (" + c.purpose() + ")")));
        header.addAll(List.of("After adjustments", "Closing entries", "After closing"));
        var out = new StringWriter();
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT.builder().setHeader(header.toArray(String[]::new)).get())) {
            for (var r : w.rows()) {
                var rec = new ArrayList<Object>(List.of(cell(r.accountCode()), cell(r.accountName()), r.accountType(), r.unadjusted().toPlainString()));
                r.adjustments().forEach(a -> rec.add(a.toPlainString()));
                rec.addAll(List.of(r.adjusted().toPlainString(), r.closing().toPlainString(), r.postClosing().toPlainString()));
                csv.printRecord(rec);
            }
        }
        return csv("adjusted-trial-balance-" + yearNo + ".csv", out);
    }

    private static ResponseEntity<byte[]> csv(String name, StringWriter out) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .body(("﻿" + out).getBytes(StandardCharsets.UTF_8));
    }

    private static String cell(String v) {
        if (v == null) {
            return "";
        }
        return !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
    }
}
