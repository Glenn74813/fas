package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import ph.gov.pcso.fas.shared.error.DomainException;

/**
 * Double-entry and line rules checked before any journal is posted (TOR 4.2-4.4; G §1 P1, §3). Pure: callers resolve
 * accounts, funds and org units as of the posting date; this decides, and explains every failure (TOR 4.4).
 */
final class JournalRules {

    /** Smallest unit of the functional currency (PHP: centavos), from ISO 4217, not a FAS assumption. */
    static final int SCALE = Currency.getInstance("PHP").getDefaultFractionDigits();

    private JournalRules() {
    }

    /** What the rules need to know about an account as of the posting date; null = no such account. */
    record AccountState(String code, boolean active, boolean postable, boolean control) {
    }

    record Line(int lineNo, String accountCode, AccountState account, String fundCode, boolean fundActive,
            boolean orgUnitValid, BigDecimal debit, BigDecimal credit, String subledgerRef) {
    }

    record Totals(BigDecimal debit, BigDecimal credit) {
    }

    static List<DomainException.Violation> check(List<Line> lines) {
        var problems = new ArrayList<DomainException.Violation>();
        if (lines == null || lines.size() < 2) {
            problems.add(v("lines", "MIN_LINES", "A journal needs at least two lines"));
            return problems;
        }
        Map<String, BigDecimal[]> perFund = new TreeMap<>();
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            var at = "lines[" + i + "]";
            var debit = l.debit() == null ? BigDecimal.ZERO : l.debit();
            var credit = l.credit() == null ? BigDecimal.ZERO : l.credit();
            if (debit.signum() < 0 || credit.signum() < 0) {
                problems.add(v(at, "NEGATIVE", "Line " + l.lineNo() + ": amounts cannot be negative; use the other side"));
            } else if ((debit.signum() > 0) == (credit.signum() > 0)) {
                problems.add(v(at, "ONE_SIDE", "Line " + l.lineNo() + ": enter either a debit or a credit"));
            }
            if (debit.stripTrailingZeros().scale() > SCALE || credit.stripTrailingZeros().scale() > SCALE) {
                problems.add(v(at, "PRECISION", "Line " + l.lineNo() + ": at most " + SCALE + " decimal places"));
            }
            if (l.account() == null) {
                problems.add(v(at + ".accountCode", "UNKNOWN_ACCOUNT", "Line " + l.lineNo() + ": account " + l.accountCode() + " does not exist on the posting date"));
            } else {
                if (!l.account().active()) {
                    problems.add(v(at + ".accountCode", "INACTIVE_ACCOUNT", "Line " + l.lineNo() + ": account " + l.accountCode() + " is inactive"));
                }
                if (!l.account().postable()) {
                    problems.add(v(at + ".accountCode", "NOT_POSTABLE", "Line " + l.lineNo() + ": " + l.accountCode() + " is a summary account; post to one of its detail accounts"));
                }
                if (l.account().control() && (l.subledgerRef() == null || l.subledgerRef().isBlank())) {
                    problems.add(v(at + ".subledgerRef", "SUBLEDGER_REQUIRED", "Line " + l.lineNo() + ": " + l.accountCode() + " is a control account; a Trans Code / Trans Party is required"));
                }
            }
            if (!l.fundActive()) {
                problems.add(v(at + ".fundCode", "UNKNOWN_FUND", "Line " + l.lineNo() + ": unknown or inactive fund " + l.fundCode()));
            }
            if (!l.orgUnitValid()) {
                problems.add(v(at + ".orgUnitId", "UNKNOWN_ORG_UNIT", "Line " + l.lineNo() + ": the org unit does not exist on the posting date"));
            }
            var f = perFund.computeIfAbsent(l.fundCode() == null ? "" : l.fundCode(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            f[0] = f[0].add(debit);
            f[1] = f[1].add(credit);
        }
        var totals = totals(lines);
        if (totals.debit().compareTo(totals.credit()) != 0) {
            problems.add(v("lines", "UNBALANCED", "Debits (" + totals.debit().toPlainString() + ") and credits ("
                    + totals.credit().toPlainString() + ") are not equal"));
        }
        // Each fund is self-balancing (G §1 P1): a journal cannot move value between funds without both sides.
        perFund.forEach((fund, t) -> {
            if (t[0].compareTo(t[1]) != 0) {
                problems.add(v("lines", "FUND_UNBALANCED", "Fund " + fund + " does not balance: debits " + t[0].toPlainString()
                        + ", credits " + t[1].toPlainString()));
            }
        });
        return problems;
    }

    static Totals totals(List<Line> lines) {
        var d = BigDecimal.ZERO;
        var c = BigDecimal.ZERO;
        for (var l : lines) {
            d = d.add(l.debit() == null ? BigDecimal.ZERO : l.debit());
            c = c.add(l.credit() == null ? BigDecimal.ZERO : l.credit());
        }
        return new Totals(d, c);
    }

    private static DomainException.Violation v(String field, String code, String message) {
        return new DomainException.Violation(field, code, message);
    }
}
