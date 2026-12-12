package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import ph.gov.pcso.fas.shared.error.DomainException;

/**
 * A statement layout and its computation (pure). Lines are HEADER (a caption), ACCOUNTS (the sum of the mapped
 * accounts and everything below them in the chart) or TOTAL (the sum of earlier lines; a line number given as negative
 * is subtracted, so the net income is the income less the expenses). {@code negate} shows a
 * credit-normal line as a positive figure. Balances arrive signed debit-positive.
 *
 * <p>An ACCOUNTS line takes its amount on the statement's basis, or on its own {@code basis}: the OPENING balance (at
 * the start of the fiscal year), the year's ACTIVITY, the CLOSING balance, or the CASH_FLOW the accounts brought in
 * (direct method by counterpart). Mixing them builds statements such as the changes in equity (opening, movements,
 * closing) or the cash flow statement (flows, then opening and closing cash).
 *
 * <p>A layout may also have {@link Column columns}, as the statement of changes in net assets/equity has one per
 * component of equity (GAM Vol. I ch. 19; PPSAS 1): each line is then shown per column too. An ACCOUNTS line puts each
 * account in the column whose accounts it falls under; a line with a {@code column} puts its whole amount in that
 * column (the net income or loss for the year goes to the accumulated surplus, for one). TOTAL lines add up per column.
 */
final class StatementLayout {

    enum Kind { HEADER, ACCOUNTS, TOTAL }

    enum Basis { OPENING, ACTIVITY, CLOSING, CASH_FLOW }

    /** @param column for a layout with columns: the column (from 0) the whole line goes to, or null to split it by account */
    record Line(int lineNo, String label, Kind kind, List<String> accounts, List<Integer> totalOf, boolean negate, Basis basis, Integer column) {

        Line(int lineNo, String label, Kind kind, List<String> accounts, List<Integer> totalOf, boolean negate, Basis basis) {
            this(lineNo, label, kind, accounts, totalOf, negate, basis, null);
        }

        Line(int lineNo, String label, Kind kind, List<String> accounts, List<Integer> totalOf, boolean negate) {
            this(lineNo, label, kind, accounts, totalOf, negate, null, null);
        }
    }

    /** A column of a statement: a component of equity and the accounts (with all below them) that make it up. */
    record Column(String label, List<String> accounts) {
    }

    /** One posted account: its code, the codes of its ancestors (self first) and its amount for the statement basis. */
    record Posted(String code, List<String> selfAndAncestorCodes, BigDecimal amount) {
    }

    record Result(int lineNo, String label, Kind kind, BigDecimal amount, List<String> accounts) {
    }

    record Computed(List<Result> lines, List<String> unmappedAccounts) {
    }

    private StatementLayout() {
    }

    static List<DomainException.Violation> validate(List<Line> lines) {
        var p = new ArrayList<DomainException.Violation>();
        if (lines == null || lines.isEmpty()) {
            p.add(v("lines", "REQUIRED", "A statement needs at least one line"));
            return p;
        }
        var seen = new HashSet<Integer>();
        var last = Integer.MIN_VALUE;
        for (var l : lines) {
            var at = "line " + l.lineNo();
            if (l.lineNo() < 1) {
                p.add(v(at, "LINE_NUMBER", "Line numbers start at 1 (a total subtracts a line given as its negative number)"));
            }
            if (l.lineNo() <= last) {
                p.add(v(at, "ORDER", "Line numbers must be unique and ascending"));
            }
            last = l.lineNo();
            if (l.label() == null || l.label().isBlank() || l.label().length() > 300) {
                p.add(v(at, "LABEL", "Each line needs a label of up to 300 characters"));
            }
            if (l.kind() == null) {
                p.add(v(at, "KIND", "Kind must be HEADER, ACCOUNTS or TOTAL"));
            } else {
                switch (l.kind()) {
                    case ACCOUNTS -> {
                        if (l.accounts() == null || l.accounts().isEmpty()) {
                            p.add(v(at, "NO_ACCOUNTS", "An ACCOUNTS line maps at least one account"));
                        }
                    }
                    case TOTAL -> {
                        if (l.totalOf() == null || l.totalOf().isEmpty()) {
                            p.add(v(at, "NO_TOTAL", "A TOTAL line adds at least one earlier line"));
                        } else {
                            for (var ref : l.totalOf()) {
                                if (ref == null || !seen.contains(Math.abs(ref))) {
                                    p.add(v(at, "FORWARD_REFERENCE", "A total can only add earlier lines; " + ref + " is not one"));
                                }
                            }
                        }
                    }
                    case HEADER -> {
                    }
                }
            }
            seen.add(l.lineNo());
        }
        return p;
    }

    /** A line's accounts, less those written "!code": an account under one of those is left to another line. */
    static List<String> included(Line l) {
        return l.accounts() == null ? List.of() : l.accounts().stream().filter(a -> !a.startsWith("!")).toList();
    }

    /** Whether the line takes a posted account: under one of its accounts and not under one it leaves out. */
    static boolean takes(Line l, Posted a) {
        var codes = a.selfAndAncestorCodes();
        var in = false;
        for (var c : l.accounts()) {
            if (c.startsWith("!")) {
                if (codes.contains(c.substring(1))) {
                    return false;
                }
            } else if (codes.contains(c)) {
                in = true;
            }
        }
        return in;
    }

    static Computed compute(List<Line> lines, List<Posted> posted) {
        return compute(lines, Basis.CLOSING, java.util.Map.of(Basis.CLOSING, posted));
    }

    /**
     * @param basis  the statement's own basis, for lines without one; unmapped accounts are reported on it
     * @param posted the posted amounts on each basis the layout uses
     */
    static Computed compute(List<Line> lines, Basis basis, java.util.Map<Basis, List<Posted>> posted) {
        var amounts = new HashMap<Integer, BigDecimal>();
        var mappedCodes = new HashSet<String>();
        lines.stream().filter(l -> l.kind() == Kind.ACCOUNTS && (l.basis() == null || l.basis() == basis)).forEach(l -> mappedCodes.addAll(included(l)));
        var out = new ArrayList<Result>();
        for (var l : lines) {
            var amount = switch (l.kind()) {
                case HEADER -> null;
                case ACCOUNTS -> {
                    var sum = posted.getOrDefault(l.basis() == null ? basis : l.basis(), List.of()).stream().filter(a -> takes(l, a))
                            .map(Posted::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                    yield l.negate() ? sum.negate() : sum;
                }
                case TOTAL -> l.totalOf().stream().map(n -> n < 0 ? amounts.getOrDefault(-n, BigDecimal.ZERO).negate() : amounts.getOrDefault(n, BigDecimal.ZERO))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            };
            if (amount != null) {
                amounts.put(l.lineNo(), amount);
            }
            out.add(new Result(l.lineNo(), l.label(), l.kind(), amount, l.accounts() == null ? List.of() : l.accounts()));
        }
        var unmapped = new ArrayList<String>();
        for (var a : posted.getOrDefault(basis, List.of())) {
            if (a.amount().signum() != 0 && a.selfAndAncestorCodes().stream().noneMatch(mappedCodes::contains)) {
                unmapped.add(a.code());
            }
        }
        return new Computed(out, unmapped);
    }

    static List<DomainException.Violation> validateColumns(List<Column> columns, List<Line> lines) {
        var p = new ArrayList<DomainException.Violation>();
        if (columns == null || columns.isEmpty()) {
            for (var l : lines) {
                if (l.column() != null) {
                    p.add(v("line " + l.lineNo(), "NO_COLUMNS", "Line " + l.lineNo() + " names a column, but the layout has none"));
                }
            }
            return p;
        }
        if (columns.size() > 8) {
            p.add(v("columns", "TOO_MANY", "A statement has at most 8 columns"));
        }
        for (int i = 0; i < columns.size(); i++) {
            var c = columns.get(i);
            if (c.label() == null || c.label().isBlank() || c.label().length() > 100) {
                p.add(v("column " + (i + 1), "LABEL", "Each column needs a label of up to 100 characters"));
            }
            if (c.accounts() == null || c.accounts().isEmpty()) {
                p.add(v("column " + (i + 1), "NO_ACCOUNTS", "Each column names the accounts it is made of"));
            }
        }
        for (var l : lines) {
            if (l.column() != null && (l.column() < 0 || l.column() >= columns.size())) {
                p.add(v("line " + l.lineNo(), "NO_SUCH_COLUMN", "Line " + l.lineNo() + " names column " + (l.column() + 1) + ", which the layout does not have"));
            }
        }
        return p;
    }

    /**
     * Each line's amount per column (aligned with {@code lines}; null for headers): an ACCOUNTS line split by the column
     * each account falls under (or wholly in its own column), a TOTAL the sum of its lines' columns.
     */
    static List<List<BigDecimal>> byColumn(List<Line> lines, List<Column> columns, Basis basis, java.util.Map<Basis, List<Posted>> posted) {
        var n = columns.size();
        var amounts = new HashMap<Integer, List<BigDecimal>>();
        var out = new ArrayList<List<BigDecimal>>();
        for (var l : lines) {
            List<BigDecimal> row = switch (l.kind()) {
                case HEADER -> null;
                case ACCOUNTS -> {
                    var cells = new ArrayList<BigDecimal>(java.util.Collections.nCopies(n, BigDecimal.ZERO));
                    for (var a : posted.getOrDefault(l.basis() == null ? basis : l.basis(), List.of())) {
                        if (!takes(l, a)) {
                            continue;
                        }
                        var col = l.column() != null ? l.column().intValue() : columnOf(a, columns);
                        if (col >= 0) {
                            cells.set(col, cells.get(col).add(l.negate() ? a.amount().negate() : a.amount()));
                        }
                    }
                    yield cells;
                }
                case TOTAL -> {
                    var cells = new ArrayList<BigDecimal>(java.util.Collections.nCopies(n, BigDecimal.ZERO));
                    for (var ref : l.totalOf()) {
                        var r = amounts.get(Math.abs(ref));
                        for (int i = 0; r != null && i < n; i++) {
                            cells.set(i, ref < 0 ? cells.get(i).subtract(r.get(i)) : cells.get(i).add(r.get(i)));
                        }
                    }
                    yield cells;
                }
            };
            if (row != null) {
                amounts.put(l.lineNo(), row);
            }
            out.add(row);
        }
        return out;
    }

    private static int columnOf(Posted a, List<Column> columns) {
        for (int i = 0; i < columns.size(); i++) {
            var accounts = columns.get(i).accounts();
            if (a.selfAndAncestorCodes().stream().anyMatch(accounts::contains)) {
                return i;
            }
        }
        return -1;
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }
}
