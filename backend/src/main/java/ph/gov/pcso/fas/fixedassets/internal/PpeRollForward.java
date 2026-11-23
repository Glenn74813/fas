package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;

/**
 * Property, plant and equipment rolled forward from the start of the fiscal year to a date, per asset account (GAM
 * Vol. I ch. 10; PPSAS 17 ¶88): cost, accumulated depreciation and accumulated impairment at the start, what was added
 * and deducted in the year, at the end, and the carrying amount. It is read from the ledger (the accounts the posting
 * rules give each property class), so it agrees with the statement of financial position by construction.
 */
@Component
class PpeRollForward implements NoteSchedule {

    private static final String[] ROLES = {"ASSET", "ACCUMULATED_DEPRECIATION", "ACCUMULATED_IMPAIRMENT"};

    private final JdbcClient jdbc;
    private final AccountDetermination rules;
    private final LedgerApi ledger;
    private final ChartApi chart;

    PpeRollForward(JdbcClient jdbc, AccountDetermination rules, LedgerApi ledger, ChartApi chart) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.ledger = ledger;
        this.chart = chart;
    }

    /** One account's movement in the year: debit-positive at the start, debits and credits, at the end. */
    record Movement(String accountCode, String accountName, BigDecimal opening, BigDecimal debits, BigDecimal credits, BigDecimal closing) {
    }

    /** One asset account and the classes posted to it, with its cost, depreciation and impairment accounts' movements. */
    record Row(String accountCode, String accountName, List<String> classes, Movement cost, Movement depreciation, Movement impairment) {

        BigDecimal carryingOpening() {
            return cost.opening().add(depreciation.opening()).add(impairment.opening());
        }

        BigDecimal carryingClosing() {
            return cost.closing().add(depreciation.closing()).add(impairment.closing());
        }
    }

    @Transactional(readOnly = true)
    public List<Row> report(LocalDate asOf) {
        var yearStart = asOf.withDayOfYear(1);
        // the accounts of each PPE class, for each fund holding property of the class
        var byAsset = new TreeMap<String, String[]>();
        var classes = new TreeMap<String, List<String>>();
        var funds = new TreeMap<String, List<String>>();
        jdbc.sql("""
                SELECT DISTINCT c.code, c.name, a.fund_code FROM fa.asset_class c JOIN fa.asset a ON a.class_id = c.id
                WHERE c.kind IN ('PPE', 'INTANGIBLE') ORDER BY c.code""").query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).list()
                .forEach(r -> {
                    var codes = new String[3];
                    for (int i = 0; i < ROLES.length; i++) {
                        try {
                            codes[i] = rules.account(Fa.EVENT, ROLES[i], r[2], r[0], asOf);
                        } catch (RuntimeException e) {
                            codes[i] = null; // no rule for the role (e.g. land is not depreciated)
                        }
                    }
                    if (codes[0] == null) {
                        return;
                    }
                    var prev = byAsset.putIfAbsent(codes[0], codes);
                    if (prev != null) {
                        for (int i = 1; i < 3; i++) {
                            prev[i] = prev[i] == null ? codes[i] : prev[i];
                        }
                    }
                    var cl = classes.computeIfAbsent(codes[0], k -> new ArrayList<>());
                    if (!cl.contains(r[1])) {
                        cl.add(r[1]);
                    }
                    var fl = funds.computeIfAbsent(codes[0], k -> new ArrayList<>());
                    if (!fl.contains(r[2])) {
                        fl.add(r[2]);
                    }
                });
        var activity = new java.util.HashMap<String, BigDecimal[]>();
        for (var a : ledger.activity(asOf.getYear(), 1, asOf.getMonthValue(), null, "ASSET")) {
            var k = a.accountCode() + "|" + a.fundCode();
            var t = activity.computeIfAbsent(k, x -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            t[0] = t[0].add(a.debit());
            t[1] = t[1].add(a.credit());
        }
        var names = new java.util.HashMap<String, String>();
        chart.chartOn(asOf).forEach(a -> names.put(a.code(), a.name()));
        var out = new ArrayList<Row>();
        byAsset.forEach((asset, codes) -> {
            var fundList = funds.get(asset);
            out.add(new Row(asset, names.getOrDefault(asset, asset), classes.get(asset), movement(codes[0], fundList, yearStart, activity, names),
                    movement(codes[1], fundList, yearStart, activity, names), movement(codes[2], fundList, yearStart, activity, names)));
        });
        return out;
    }

    private Movement movement(String code, List<String> funds, LocalDate yearStart, Map<String, BigDecimal[]> activity, Map<String, String> names) {
        if (code == null) {
            return new Movement(null, "", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        var opening = BigDecimal.ZERO;
        var debits = BigDecimal.ZERO;
        var credits = BigDecimal.ZERO;
        for (var f : funds) {
            opening = opening.add(ledger.bookBalanceAsOf(code, f, yearStart.minusDays(1)));
            var t = activity.get(code + "|" + f);
            if (t != null) {
                debits = debits.add(t[0]);
                credits = credits.add(t[1]);
            }
        }
        return new Movement(code, names.getOrDefault(code, code), opening, debits, credits, opening.add(debits).subtract(credits));
    }

    // --- as a schedule to the notes ---

    @Override
    public String code() {
        return "PPE_ROLL_FORWARD";
    }

    @Override
    public String title() {
        return "Property, plant and equipment and intangible assets: movements for the year";
    }

    @Override
    public String permission() {
        return Fa.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Account", "Cost, start of year", "Additions", "Deductions", "Cost, end", "Accumulated depreciation and impairment, start",
                "Depreciation and impairment for the year", "Deductions", "Accumulated, end", "Carrying amount, end");
    }

    @Override
    public List<List<String>> rows(LocalDate asOf) {
        var out = new ArrayList<List<String>>();
        var totals = new LinkedHashMap<Integer, BigDecimal>();
        for (var r : report(asOf)) {
            var accOpen = r.depreciation().opening().add(r.impairment().opening()).negate();
            var accAdd = r.depreciation().credits().add(r.impairment().credits());
            var accDed = r.depreciation().debits().add(r.impairment().debits());
            var accClose = r.depreciation().closing().add(r.impairment().closing()).negate();
            var cells = new BigDecimal[] {r.cost().opening(), r.cost().debits(), r.cost().credits(), r.cost().closing(), accOpen, accAdd, accDed, accClose,
                r.carryingClosing()};
            var row = new ArrayList<String>();
            row.add(r.accountCode() + " " + r.accountName());
            for (int i = 0; i < cells.length; i++) {
                row.add(DocumentFormat.amount(cells[i]));
                totals.merge(i, cells[i], BigDecimal::add);
            }
            out.add(row);
        }
        var total = new ArrayList<String>();
        total.add("Total");
        for (int i = 0; i < 9; i++) {
            total.add(DocumentFormat.amount(totals.getOrDefault(i, BigDecimal.ZERO)));
        }
        out.add(total);
        return out;
    }
}
